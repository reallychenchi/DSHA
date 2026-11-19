package com.deepseekharness.app.appforge;

import android.content.Context;
import androidx.annotation.RequiresApi;
import com.deepseekharness.app.backup.BackupJson;
import com.deepseekharness.app.core.AppForgeCommandConsent;
import com.deepseekharness.app.core.ConfigStore;
import com.deepseekharness.app.core.HarnessController;
import com.deepseekharness.app.core.RuntimeTasks;
import com.deepseekharness.app.util.AppForgeApkIntegrity;
import com.deepseekharness.app.util.AppForgeBuildReplan;
import com.deepseekharness.app.util.AppForgeFixturePatch;
import com.deepseekharness.app.util.AppForgePackageIdentity;
import com.deepseekharness.app.util.AppForgeStructuredPlan;
import com.deepseekharness.app.util.AppForgeText;
import com.deepseekharness.app.util.GuestCommandOutcome;
import com.deepseekharness.app.util.ShellQuote;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.LinkOption;
import java.nio.file.Path;
import java.nio.file.StandardOpenOption;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import org.json.JSONObject;
import static com.deepseekharness.app.appforge.AppForgeHarnessHistory.Phase;

/** 通用任务的独立协作者，复用宿主单任务权限/取消和既有历史、签名、安装链。 */
@RequiresApi(30)
public final class AppForgeGeneralJob {
  static final String STATE = "general-task.json";
  static final String REPLAN_LINK = "general-replan-parent.json";
  private static final String RUNNER = "appforge-general-harness.mjs";
  private static final String MODEL_KEY = "APPFORGE_PATCH_MODEL_KEY";
  private static final String SKILL_ASSET = "appforge-apk-structured.SKILL.md";
  private static final int PAYLOAD_LIMIT = 88 * 1024;
  private static final String REPLAN_CLAIM = "general-replan-claim.json";
  private static final List<String> ASSETS = List.of(RUNNER, "appforge-general-tools.mjs", "appforge-general-planner.mjs",
      "appforge-general-recipe.mjs", "appforge-general-repair.mjs", "appforge-build-error.mjs", "appforge-model-turn.mjs", "appforge-managed-tools.mjs", "appforge-tool-profile.mjs",
      "appforge-tool-receipts.mjs", "appforge-tool-identities.json", "appforge-command-consent.cjs",
      "appforge_apk_analysis.py", "appforge_dex_analysis.py", "appforge_apk_patch.py", "appforge_apk_coexist.py");
  public record Analysis(UUID task, UUID run, String inputSha, String payloadSha, int maxReplans,
      AppForgeRecipeDiscovery.Reference recipe, boolean buildReplanAllowed, AppForgeBuildReplan.Context repair) {
    public Analysis(UUID task, UUID run, String inputSha, String payloadSha, int maxReplans) {
      this(task, run, inputSha, payloadSha, maxReplans, null, false, null);
    }
    public Analysis(UUID task, UUID run, String inputSha, String payloadSha, int maxReplans,
        AppForgeRecipeDiscovery.Reference recipe) {
      this(task, run, inputSha, payloadSha, maxReplans, recipe, false, null);
    }
  }
  public record Plan(Analysis analysis, AppForgeStructuredPlan details) {}
  public record BuildResult(AppForgeHarnessJob.Artifact artifact, Plan replan) {}
  @FunctionalInterface
  private interface InputCopy { AppForgeApkStore.Receipt copy() throws Exception; }
  private final Context context;
  private final AppForgeHarnessJob base;

  public AppForgeGeneralJob(Context context) {
    this(context, new AppForgeHarnessJob(context));
  }

  AppForgeGeneralJob(Context context, AppForgeHarnessJob base) {
    this.context = context.getApplicationContext();
    this.base = base;
  }

  public Analysis analyze(AppForgeAppInventory inventory, AppForgeAppInventory.Entry selected,
      String request, int replans, AppForgeHarnessJob.Cancellation cancellation) throws Exception {
    return analyze(inventory, selected, request, replans, false, cancellation);
  }
  public Analysis analyze(AppForgeAppInventory inventory, AppForgeAppInventory.Entry selected,
      String request, int replans, boolean allowBuildReplan, AppForgeHarnessJob.Cancellation cancellation) throws Exception {
    return analyze(installedInput(inventory, selected), request, replans, allowBuildReplan, null, null, cancellation);
  }

  public Analysis analyzeDocument(android.net.Uri uri, String request, int replans,
      AppForgeHarnessJob.Cancellation cancellation) throws Exception {
    return analyzeDocument(uri, request, replans, false, cancellation);
  }
  public Analysis analyzeDocument(android.net.Uri uri, String request, int replans, boolean allowBuildReplan,
      AppForgeHarnessJob.Cancellation cancellation) throws Exception {
    return analyze(() -> new AppForgeApkStore(context).importDocument(context, uri,
        AppForgeApkIntegrity.MAX_APK_BYTES, cancellation), request, replans, allowBuildReplan, null, null, cancellation);
  }

  private Analysis analyze(InputCopy input, String request, int replans,
      boolean allowBuildReplan, AppForgeBuildReplan.Context repair, byte[] priorPlan,
      AppForgeHarnessJob.Cancellation cancellation) throws Exception {
    base.begin(cancellation);
    try { return analyzeActive(input, request, replans, allowBuildReplan, repair, priorPlan, cancellation); }
    finally { AppForgeHarnessJob.finish(cancellation); }
  }

  private Analysis analyzeActive(InputCopy input, String request, int replans,
      boolean allowBuildReplan, AppForgeBuildReplan.Context repair, byte[] priorPlan,
      AppForgeHarnessJob.Cancellation cancellation) throws Exception {
    if (request == null || AppForgeText.isBlank(request) || request.indexOf(0) >= 0
        || request.getBytes(StandardCharsets.UTF_8).length > 1024 || replans < 0 || replans > 2)
      throw new IOException("APPFORGE_MODEL_PLAN_INPUT");
    Analysis analysis = null;
    try (RuntimeTasks ignored = RuntimeTasks.begin("分析 APK")) {
      base.requireToolEnvironment();
      if (repair != null) claimRepair(repair, priorPlan, request, replans, allowBuildReplan);
      analysis = scan(input, request, replans, null, allowBuildReplan, repair, priorPlan, cancellation);
      if (repair == null) cancellation.seal(); else cancellation.check();
      base.record(analysis.task(), Phase.ANALYSIS_READY, "", analysis.payloadSha());
      return analysis;
    } catch (Exception failure) {
      if (analysis != null) base.recordFailure(analysis.task(), failure);
      throw failure;
    }
  }

  void claimRepair(AppForgeBuildReplan.Context repair, byte[] priorPlan, String request, int remaining, boolean allowed)
      throws Exception {
    var previous = state(repair.previousTask());
    var history = base.readHistory(previous.task());
    var approved = approved(previous.task());
    if (!allowed || remaining < 0 || remaining > AppForgeBuildReplan.MAXIMUM || priorPlan == null || !repair.previousPlanSha().equals(approved.digest())
        || !repair.previousPlanSha().equals(AppForgeFixturePatch.digest(priorPlan))
        || history.latest().phase() != Phase.FAILED || !AppForgeBuildReplan.FAILURE.equals(history.latest().code())
        || remaining != AppForgeBuildReplan.nextBudget(previous.buildReplanAllowed(), previous.recipe() != null,
            previous.maxReplans(), approved.replansUsed(), history.latest().code())
        || !request.equals(new String(small(base.work(previous.run()).resolve("request.txt"), 1024), StandardCharsets.UTF_8)))
      throw new IOException(AppForgeBuildReplan.INVALID);
    verifyInput(previous);
    // 独占创建即消耗本次修复机会。中断后不重发，也不允许双击把预算分叉。
    try {
      Files.write(base.task(previous.task()).resolve(REPLAN_CLAIM), BackupJson.write(repair.fields(), 4096), StandardOpenOption.CREATE_NEW);
    } catch (java.nio.file.FileAlreadyExistsException claimed) { throw new IOException("APPFORGE_GENERAL_REPLAN_ALREADY_STARTED", claimed); }
  }

  public Plan analyzeRecipe(AppForgeAppInventory inventory, AppForgeAppInventory.Entry selected,
      AppForgeRecipeDiscovery.Choice choice, AppForgeHarnessJob.Cancellation cancellation) throws Exception {
    if (choice.recipe().structured() == null || choice.status() != AppForgeRecipe.Match.EXACT)
      throw new IOException("APPFORGE_RECIPE_INPUT_CHANGED");
    base.begin(cancellation);
    Analysis analysis = null;
    try (RuntimeTasks ignored = RuntimeTasks.begin("分析 APK 配方")) {
      base.requireToolEnvironment();
      analysis = scan(installedInput(inventory, selected), choice.recipe().title(), 0, choice, false, null, null, cancellation);
      cancellation.step(AppForgeHarnessJob.Step.VERIFY_PLAN);
      var receipt = invoke("plan", analysis.task(), analysis.run(), analysis.inputSha(), analysis.payloadSha(), null, cancellation);
      byte[] bytes = small(base.work(analysis.run()).resolve("plan.json"), AppForgeStructuredPlan.LIMIT);
      var plan = AppForgeStructuredPlan.read(bytes, metadata(analysis.task(), analysis.inputSha()));
      requirePlanSource(analysis, plan);
      if (!plan.digest().equals(receipt.getString("digest")) || !analysis.payloadSha().equals(plan.payloadSha()))
        throw new IOException("APPFORGE_HARNESS_APPROVAL_MISMATCH");
      requireLiveRecipe(analysis);
      verifyInput(analysis);
      cancellation.seal();
      base.generalPlanReady(analysis.task(), plan.digest());
      return new Plan(analysis, plan);
    } catch (Exception failure) {
      if (analysis != null) base.recordFailure(analysis.task(), failure);
      throw failure;
    } finally { AppForgeHarnessJob.finish(cancellation); }
  }

  private InputCopy installedInput(AppForgeAppInventory inventory, AppForgeAppInventory.Entry selected) {
    return () -> new AppForgeApkStore(context).extract(() -> {
      var source = inventory.source(selected);
      if (Files.size(source.apk().toPath()) > AppForgeApkIntegrity.MAX_APK_BYTES)
        throw new IOException("APPFORGE_GENERAL_APK_LIMIT");
      return source;
    });
  }

  private Analysis scan(InputCopy input, String request, int replans,
      AppForgeRecipeDiscovery.Choice choice, boolean allowBuildReplan, AppForgeBuildReplan.Context repair, byte[] priorPlan,
      AppForgeHarnessJob.Cancellation cancellation) throws Exception {
    UUID tracked = null;
    try {
      var discovery = choice == null ? null : new AppForgeRecipeDiscovery(context);
      byte[] skill = choice == null ? asset(SKILL_ASSET) : discovery.verifySkill(choice);
      String skillName = choice == null ? AppForgeStructuredPlan.SKILL : choice.version().name();
      String skillSha = AppForgeFixturePatch.digest(skill);
      var reference = choice == null ? null : AppForgeRecipeDiscovery.Reference.read(AppForgeRecipeDiscovery.Reference.of(choice).fields());
      cancellation.step(AppForgeHarnessJob.Step.READ_INPUT);
      cancellation.check();
      var receipt = input.copy();
      tracked = receipt.taskId();
      var source = metadata(tracked, receipt.sha256());
      base.history().beginDetailed(tracked, receipt.sha256(), skillName, choice == null
          ? AppForgeHarnessHistory.documentVersion(skillSha) : AppForgeHarnessHistory.archiveVersion(choice.version().sha()),
          BackupJson.number(source, AppForgeApkStore.CREATED_AT));
      if (repair != null) Files.write(base.task(tracked).resolve(REPLAN_LINK), BackupJson.write(Map.of(
          "task", tracked.toString(), "inputSha256", receipt.sha256(), "repair", repair.fields()), 4096), StandardOpenOption.CREATE_NEW);
      // 匹配已完整复制并核验的输入身份；安装来源仍在扫描结束及构建前检查当前安装件。
      if (choice != null) requireRecipeInput(choice, source, receipt.sha256());
      String pkg = BackupJson.string(source, "packageName"), target = AppForgePackageIdentity.coexist(pkg);
      long version = BackupJson.number(source, "versionCode");
      if (version < 0 || version > 9_007_199_254_740_991L) throw new IOException("APPFORGE_COEXIST_VERSION_UNSUPPORTED");
      UUID run = UUID.randomUUID();
      Path work = base.work(run);
      Files.createDirectories(work.getParent());
      Files.createDirectory(work);
      Files.copy(base.task(tracked).resolve("input/base.apk"), work.resolve("input.apk"));
      for (String name : ASSETS) Files.write(work.resolve(name), asset(name), StandardOpenOption.CREATE_NEW);
      Files.write(work.resolve("toolchain.index"), asset("appforge-toolchain.index"), StandardOpenOption.CREATE_NEW);
      Path doc = work.resolve("skill-home/skills").resolve(skillName).resolve("SKILL.md");
      Files.createDirectories(doc.getParent());
      Files.write(doc, skill, StandardOpenOption.CREATE_NEW);
      var workMetadata = new java.util.TreeMap<String, Object>(Map.of("sourcePackage", pkg, "targetPackage", target,
          "inputSha", receipt.sha256(), "versionCode", version, "skillSha", skillSha, "skillName", skillName, "maxReplans", replans));
      workMetadata.put("toolIdentitiesSha", AppForgeFixturePatch.digest(asset("appforge-tool-identities.json")));
      workMetadata.put("buildReplanAllowed", allowBuildReplan);
      if (repair != null) {
        if (!allowBuildReplan || choice != null || priorPlan == null || !repair.previousPlanSha().equals(AppForgeFixturePatch.digest(priorPlan)))
          throw new IOException(AppForgeBuildReplan.INVALID);
        workMetadata.put("repair", repair.fields());
        Files.write(work.resolve("previous-plan.json"), priorPlan, StandardOpenOption.CREATE_NEW);
      }
      if (reference != null) {
        byte[] recipeBytes = discovery.review(choice).recipe().getBytes(StandardCharsets.UTF_8);
        if (!AppForgeFixturePatch.digest(recipeBytes).equals(reference.recipeSha())) throw new IOException("APPFORGE_RECIPE_SKILL_CHANGED");
        Files.write(work.resolve("recipe.json"), recipeBytes, StandardOpenOption.CREATE_NEW);
        workMetadata.put("archiveSha", reference.archiveSha()); workMetadata.put("recipeSha", reference.recipeSha());
        workMetadata.put("originalSignerSha", choice.recipe().signer());
      }
      Files.write(work.resolve("metadata.json"), BackupJson.write(workMetadata, 4096), StandardOpenOption.CREATE_NEW);
      Files.write(work.resolve("request.txt"), request.getBytes(StandardCharsets.UTF_8), StandardOpenOption.CREATE_NEW);
      cancellation.step(AppForgeHarnessJob.Step.ANALYZE);
      var result = invoke("scan", tracked, run, receipt.sha256(), null, null, cancellation);
      String payloadSha = result.getString("payloadSha");
      var analysis = new Analysis(tracked, run, receipt.sha256(), payloadSha, replans, reference, allowBuildReplan, repair);
      verifyInput(analysis);
      if (!payloadSha.matches("[a-f0-9]{64}") || !payloadSha.equals(hash(work.resolve("payload.json"))))
        throw new IOException("APPFORGE_HARNESS_RECEIPT_MISMATCH");
      small(work.resolve("payload.json"), PAYLOAD_LIMIT);
      var state = new java.util.TreeMap<String, Object>(Map.of("task", tracked.toString(), "run", run.toString(),
          "inputSha", receipt.sha256(), "payloadSha", payloadSha, "maxReplans", replans));
      if (reference != null) state.put("recipe", reference.fields());
      state.put("buildReplanAllowed", allowBuildReplan);
      if (repair != null) state.put("repair", repair.fields());
      Files.write(base.task(tracked).resolve(STATE), BackupJson.write(state, 4096), StandardOpenOption.CREATE_NEW);
      return analysis;
    } catch (Exception failure) {
      base.recordFailure(tracked, failure);
      throw failure;
    }
  }

  public Analysis readAnalysis(UUID task) throws Exception {
    var result = state(task);
    verifyInput(result);
    if (base.readHistory(task).latest().phase() != Phase.ANALYSIS_READY
        || !base.readHistory(task).latest().sha().equals(result.payloadSha())
        || !result.payloadSha().equals(hash(base.work(result.run()).resolve("payload.json"))))
      throw new IOException("APPFORGE_HARNESS_APPROVAL_MISMATCH");
    return result;
  }

  private Analysis state(UUID task) throws IOException {
    var fields = BackupJson.read(small(base.task(task).resolve(STATE), 4096), 4096);
    if (!task.toString().equals(fields.get("task"))) throw new IOException("APPFORGE_TASK_METADATA");
    long maximum = BackupJson.number(fields, "maxReplans");
    if (maximum < 0 || maximum > 2) throw new IOException("APPFORGE_TASK_METADATA");
    AppForgeRecipeDiscovery.Reference recipe = null;
    if (fields.containsKey("recipe")) {
      if (!(fields.get("recipe") instanceof Map<?, ?> raw)) throw new IOException("APPFORGE_TASK_METADATA");
      @SuppressWarnings("unchecked") var reference = (Map<String, Object>) raw;
      recipe = AppForgeRecipeDiscovery.Reference.read(reference);
      if (maximum != 0) throw new IOException("APPFORGE_TASK_METADATA");
    }
    boolean allowed = false;
    if (fields.containsKey("buildReplanAllowed")) {
      if (!(fields.get("buildReplanAllowed") instanceof Boolean value)) throw new IOException("APPFORGE_TASK_METADATA");
      allowed = value;
    }
    AppForgeBuildReplan.Context repair = null;
    if (fields.containsKey("repair")) {
      if (!allowed || !(fields.get("repair") instanceof Map<?, ?> raw)) throw new IOException(AppForgeBuildReplan.INVALID);
      @SuppressWarnings("unchecked") var map = (Map<String, ?>) raw;
      repair = AppForgeBuildReplan.Context.read(map);
      if (repair.previousTask().equals(task)) throw new IOException(AppForgeBuildReplan.INVALID);
    }
    if (recipe != null && allowed) throw new IOException(AppForgeBuildReplan.INVALID);
    var result = new Analysis(task, UUID.fromString(BackupJson.string(fields, "run")),
        BackupJson.string(fields, "inputSha"), BackupJson.string(fields, "payloadSha"), (int) maximum, recipe, allowed, repair);
    return result;
  }

  public String payload(Analysis analysis) throws Exception {
    var actual = readAnalysis(analysis.task());
    if (!actual.equals(analysis)) throw new IOException("APPFORGE_HARNESS_APPROVAL_MISMATCH");
    byte[] bytes = small(base.work(actual.run()).resolve("payload.json"), PAYLOAD_LIMIT);
    if (!actual.payloadSha().equals(AppForgeFixturePatch.digest(bytes))) throw new IOException("APPFORGE_HARNESS_APPROVAL_MISMATCH");
    return new String(bytes, StandardCharsets.UTF_8);
  }

  public Plan plan(Analysis requested, AppForgeHarnessJob.Cancellation cancellation) throws Exception {
    base.begin(cancellation);
    try { return planActive(requested, cancellation); }
    finally { AppForgeHarnessJob.finish(cancellation); }
  }

  private Plan planActive(Analysis requested, AppForgeHarnessJob.Cancellation cancellation) throws Exception {
    boolean started = false;
    try (RuntimeTasks ignored = RuntimeTasks.begin("规划 APK")) {
      base.requireToolEnvironment();
      var analysis = readAnalysis(requested.task());
      if (!analysis.equals(requested) || analysis.recipe() != null) throw new IOException("APPFORGE_HARNESS_APPROVAL_MISMATCH");
      var workMetadata = BackupJson.read(small(base.work(analysis.run()).resolve("metadata.json"), 4096), 4096);
      if (BackupJson.number(workMetadata, "maxReplans") != analysis.maxReplans()
          || !java.util.Objects.equals(workMetadata.getOrDefault("buildReplanAllowed", false), analysis.buildReplanAllowed())
          || !java.util.Objects.equals(workMetadata.get("repair"), analysis.repair() == null ? null : analysis.repair().fields()))
        throw new IOException("APPFORGE_HARNESS_APPROVAL_MISMATCH");
      var key = new ConfigStore(context).readApiKey();
      if (!key.usable()) throw new IOException("APPFORGE_MODEL_KEY_UNAVAILABLE");
      if (key.requireValue().isEmpty()) throw new IOException("APPFORGE_MODEL_KEY_REQUIRED");
      base.record(analysis.task(), Phase.PLANNING, "", "");
      started = true;
      cancellation.step(AppForgeHarnessJob.Step.PLAN_WITH_MODEL);
      var receipt = invoke("plan", analysis.task(), analysis.run(), analysis.inputSha(), analysis.payloadSha(), key.requireValue(), cancellation);
      byte[] bytes = small(base.work(analysis.run()).resolve("plan.json"), AppForgeStructuredPlan.LIMIT);
      var plan = AppForgeStructuredPlan.read(bytes, metadata(analysis.task(), analysis.inputSha()));
      requirePlanSource(analysis, plan);
      if (!plan.digest().equals(receipt.getString("digest")) || !plan.payloadSha().equals(analysis.payloadSha())
          || plan.replansUsed() > analysis.maxReplans()
          || !base.readHistory(analysis.task()).skillVersion().equals(AppForgeHarnessHistory.documentVersion(plan.skillSha())))
        throw new IOException("APPFORGE_HARNESS_APPROVAL_MISMATCH");
      verifyInput(analysis);
      cancellation.seal();
      base.generalPlanReady(analysis.task(), plan.digest());
      return new Plan(analysis, plan);
    } catch (Exception failure) {
      if (started) base.recordFailure(requested.task(), failure);
      throw failure;
    }
  }

  public void cancelAnalysis(Analysis analysis) throws Exception {
    var cancellation = new AppForgeHarnessJob.Cancellation();
    base.begin(cancellation);
    try {
      var saved = base.readHistory(analysis.task());
      if (!state(analysis.task()).equals(analysis) || !saved.inputSha().equals(analysis.inputSha())
          || saved.latest().phase() != Phase.ANALYSIS_READY || !saved.latest().sha().equals(analysis.payloadSha()))
        throw new IOException("APPFORGE_HARNESS_APPROVAL_MISMATCH");
      base.record(analysis.task(), Phase.CANCELLED, "", "");
    } finally { AppForgeHarnessJob.finish(cancellation); }
  }

  public void cancel(Plan plan) throws Exception {
    var cancellation = new AppForgeHarnessJob.Cancellation();
    base.begin(cancellation);
    try {
      base.consumeGeneralReview(plan.analysis().task(), plan.details().digest());
      decision(plan, "CANCELLED");
      base.record(plan.analysis().task(), Phase.CANCELLED, "", "");
    } finally { AppForgeHarnessJob.finish(cancellation); }
  }

  public AppForgeHarnessJob.Artifact build(Plan requested, AppForgeHarnessJob.Cancellation cancellation) throws Exception {
    base.begin(cancellation);
    try { return buildActive(requested, cancellation); }
    finally { AppForgeHarnessJob.finish(cancellation); }
  }

  private AppForgeHarnessJob.Artifact buildActive(Plan requested, AppForgeHarnessJob.Cancellation cancellation) throws Exception {
    UUID task = requested.analysis().task();
    try (RuntimeTasks ignored = RuntimeTasks.begin("改造 APK")) {
      base.requireToolEnvironment();
      cancellation.step(AppForgeHarnessJob.Step.VERIFY_APPROVAL);
      verifyInput(requested.analysis());
      requireLiveRecipe(requested.analysis());
      byte[] bytes = small(base.work(requested.analysis().run()).resolve("plan.json"), AppForgeStructuredPlan.LIMIT);
      var plan = AppForgeStructuredPlan.read(bytes, metadata(task, requested.analysis().inputSha()));
      requirePlanSource(requested.analysis(), plan);
      if (!plan.equals(requested.details())) throw new IOException("APPFORGE_HARNESS_APPROVAL_MISMATCH");
      base.consumeGeneralReview(task, plan.digest());
      Path output = base.task(task).resolve(AppForgeHarnessJob.OUTPUT_DIR);
      Files.createDirectory(output);
      Files.write(output.resolve(AppForgeHarnessJob.APPROVED_PLAN), bytes, StandardOpenOption.CREATE_NEW);
      decision(requested, "APPROVED");
      base.record(task, Phase.APPROVED, "", "");
      cancellation.step(AppForgeHarnessJob.Step.REBUILD);
      var result = invoke("build", task, requested.analysis().run(), plan.inputSha(), plan.digest(), null, cancellation);
      Path unsigned = base.work(requested.analysis().run()).resolve("rebuilt.apk");
      if (!hash(unsigned).equals(result.getString("unsignedSha"))) throw new IOException("APPFORGE_HARNESS_SIGNED_MISMATCH");
      Files.copy(unsigned, output.resolve("unsigned.apk"));
      requireLiveRecipe(requested.analysis());
      base.record(task, Phase.SIGNING, "", "");
      cancellation.step(AppForgeHarnessJob.Step.SIGN_AND_VERIFY);
      var signature = new AppForgeSigningEvidence(new com.deepseekharness.app.backup.AndroidBackupFileSystem()).execute(
          base.task(task).toFile(), task, plan.inputSha(), plan.digest(), plan.targetPackage(), plan.versionCode(), true,
          () -> new AppForgeSigning(context).signGeneralVariant(output.resolve("unsigned.apk"), output.resolve("signed.apk"),
              plan.sourcePackage(), plan.versionCode()));
      cancellation.check();
      verifyInput(requested.analysis());
      requireLiveRecipe(requested.analysis());
      cancellation.seal();
      base.record(task, Phase.VERIFIED, "", "");
      base.history().signed(task, signature.apkSha256(), new AppForgeHarnessHistory.Output(plan.targetPackage(), signature.signerSha256()));
      return new AppForgeHarnessJob.Artifact(task, plan.inputSha(), signature.apkSha256(), plan.targetPackage());
    } catch (Exception failure) {
      base.recordFailure(task, failure);
      throw failure;
    }
  }

  public BuildResult approveOrReplan(Plan requested, AppForgeHarnessJob.Cancellation cancellation) throws Exception {
    base.begin(cancellation);
    try {
      try { return new BuildResult(buildActive(requested, cancellation), null); }
      catch (Exception failure) {
        int remaining = AppForgeBuildReplan.nextBudget(requested.analysis().buildReplanAllowed(),
            requested.analysis().recipe() != null, requested.analysis().maxReplans(), requested.details().replansUsed(), failure.getMessage());
        if (remaining < 0 || failure.getSuppressed().length != 0 || failure.getCause() != null) throw failure;
        cancellation.check();
        var old = requested.analysis();
        String request = new String(small(base.work(old.run()).resolve("request.txt"), 1024), StandardCharsets.UTF_8);
        byte[] prior = small(base.task(old.task()).resolve(AppForgeHarnessJob.OUTPUT_DIR).resolve(AppForgeHarnessJob.APPROVED_PLAN), AppForgeStructuredPlan.LIMIT);
        var repair = new AppForgeBuildReplan.Context(old.task(), requested.details().digest());
        Analysis next = analyzeActive(() -> new AppForgeApkStore(context).resnapshot(context, old.task(), old.inputSha(), cancellation),
            request, remaining, true, repair, prior, cancellation);
        return new BuildResult(null, planActive(next, cancellation));
      }
    } finally { AppForgeHarnessJob.finish(cancellation); }
  }

  private void decision(Plan plan, String value) throws IOException {
    Files.write(base.task(plan.analysis().task()).resolve(AppForgeHarnessJob.DECISION),
        (value + "\n" + plan.details().digest()).getBytes(StandardCharsets.UTF_8), StandardOpenOption.CREATE_NEW);
  }

  static boolean isGeneral(Path task) { return Files.exists(task.resolve(STATE), LinkOption.NOFOLLOW_LINKS); }

  AppForgeStructuredPlan approved(UUID task) throws IOException {
    var state = state(task);
    byte[] bytes = small(base.task(task).resolve(AppForgeHarnessJob.OUTPUT_DIR).resolve(AppForgeHarnessJob.APPROVED_PLAN), AppForgeStructuredPlan.LIMIT);
    var plan = AppForgeStructuredPlan.read(bytes, metadata(task, state.inputSha()));
    requirePlanSource(state, plan);
    String decision = new String(small(base.task(task).resolve(AppForgeHarnessJob.DECISION), 128), StandardCharsets.UTF_8);
    var history = base.readHistory(task);
    if (!("APPROVED\n" + plan.digest()).equals(decision) || !state.payloadSha().equals(plan.payloadSha())
        || plan.replansUsed() > state.maxReplans()
        || !history.skillVersion().equals(plan.provenance().fromRecipe()
            ? AppForgeHarnessHistory.archiveVersion(plan.provenance().archiveSha()) : AppForgeHarnessHistory.documentVersion(plan.skillSha()))
        || !history.inputSha().equals(plan.inputSha()) || !history.skill().equals(plan.provenance().skillName())
        || history.events().stream().noneMatch(event -> event.phase() == Phase.PLAN_READY && event.sha().equals(plan.digest()))
        || history.output() != null && !history.output().packageName().equals(plan.targetPackage()))
      throw new IOException("APPFORGE_HARNESS_APPROVAL_MISMATCH");
    return plan;
  }

  private void requirePlanSource(Analysis analysis, AppForgeStructuredPlan plan) throws IOException {
    if (!state(analysis.task()).equals(analysis)) throw new IOException("APPFORGE_HARNESS_APPROVAL_MISMATCH");
    var source = plan.provenance();
    var reference = analysis.recipe();
    if (!java.util.Objects.equals(analysis.repair(), plan.repair()) || (reference == null ? source.fromRecipe()
        : !source.fromRecipe() || !source.skillName().equals(reference.skill()) || !source.archiveSha().equals(reference.archiveSha())
            || !source.recipeSha().equals(reference.recipeSha()) || !plan.skillSha().equals(reference.skillSha())))
      throw new IOException("APPFORGE_HARNESS_APPROVAL_MISMATCH");
    var history = base.readHistory(analysis.task());
    String version = source.fromRecipe() ? AppForgeHarnessHistory.archiveVersion(source.archiveSha())
        : AppForgeHarnessHistory.documentVersion(plan.skillSha());
    if (!history.skill().equals(source.skillName()) || !history.skillVersion().equals(version) || !history.inputSha().equals(plan.inputSha()))
      throw new IOException("APPFORGE_HARNESS_APPROVAL_MISMATCH");
  }

  private void requireLiveRecipe(Analysis analysis) throws IOException {
    if (analysis.recipe() == null) return;
    var choice = new AppForgeRecipeDiscovery(context).resolve(analysis.recipe());
    var source = metadata(analysis.task(), analysis.inputSha());
    requireRecipeInput(choice, source, analysis.inputSha());
  }

  private static void requireRecipeInput(AppForgeRecipeDiscovery.Choice choice, Map<String, Object> source,
      String inputSha) throws IOException {
    @SuppressWarnings("unchecked") var signers = (List<String>) source.get("signerSha256");
    if (choice.recipe().structured() == null || choice.recipe().match(BackupJson.string(source, "packageName"),
        BackupJson.number(source, "versionCode"), signers, inputSha) != AppForgeRecipe.Match.EXACT)
      throw new IOException("APPFORGE_RECIPE_INPUT_CHANGED");
  }

  AppForgeHarnessJob.Artifact signedArtifact(UUID task) throws IOException {
    var saved = base.readHistory(task);
    if (saved.latest().phase() != Phase.READY_TO_INSTALL) throw new IOException("APPFORGE_HARNESS_NOT_SIGNED");
    var plan = approved(task);
    if (!saved.latest().sha().equals(hash(base.task(task).resolve("harness-output/signed.apk"))))
      throw new IOException("APPFORGE_HARNESS_SIGNED_MISMATCH");
    return new AppForgeHarnessJob.Artifact(task, plan.inputSha(), saved.latest().sha(), plan.targetPackage());
  }

  Path verifyInstall(AppForgeHarnessJob.Artifact artifact) throws Exception {
    var actual = signedArtifact(artifact.taskId());
    if (!actual.equals(artifact)) throw new IOException("APPFORGE_HARNESS_SIGNED_MISMATCH");
    verifyOriginalInput(state(artifact.taskId()));
    var plan = approved(artifact.taskId());
    Path apk = base.task(artifact.taskId()).resolve("harness-output/signed.apk");
    new AppForgeSigning(context).verifyGeneralInstall(apk, plan.sourcePackage(), plan.versionCode());
    return apk;
  }

  private void verifyInput(Analysis analysis) throws Exception {
    verifyOriginalInput(analysis);
    if (!hash(base.work(analysis.run()).resolve("input.apk")).equals(analysis.inputSha()))
      throw new IOException("APPFORGE_HARNESS_INPUT_CHANGED");
  }

  /** 已签名产物的安装与导出只依赖不可变输入，不依赖临时工具目录。 */
  void verifyOriginalInput(Analysis analysis) throws Exception {
    var source = metadata(analysis.task(), analysis.inputSha());
    if (!hash(base.task(analysis.task()).resolve("input/base.apk")).equals(analysis.inputSha()))
      throw new IOException("APPFORGE_HARNESS_INPUT_CHANGED");
    String pkg = BackupJson.string(source, "packageName");
    if (AppForgeApkStore.INSTALLED.equals(source.get("origin"))) {
      var pm = context.getPackageManager();
      var before = pm.getPackageInfo(pkg, 0);
      var info = before.applicationInfo;
      if (info == null || !hash(java.nio.file.Paths.get(info.sourceDir)).equals(analysis.inputSha()))
        throw new IOException("APPFORGE_HARNESS_ORIGINAL_CHANGED");
      var after = pm.getPackageInfo(pkg, 0);
      if (before.lastUpdateTime != after.lastUpdateTime || !info.sourceDir.equals(after.applicationInfo.sourceDir))
        throw new IOException("APPFORGE_HARNESS_ORIGINAL_CHANGED");
    } else if (!AppForgeApkStore.IMPORTED.equals(source.get("origin"))) throw new IOException("APPFORGE_TASK_METADATA");
  }

  private Map<String, Object> metadata(UUID task, String inputSha) throws IOException {
    return AppForgeApkStore.boundMetadata(base.task(task), task, inputSha);
  }
  private byte[] asset(String name) throws IOException {
    try (var input = context.getAssets().open(name); var output = new java.io.ByteArrayOutputStream()) {
      android.os.FileUtils.copy(input, output);
      return output.toByteArray();
    }
  }
  static byte[] small(Path path, int limit) throws IOException {
    if (!Files.isRegularFile(path, LinkOption.NOFOLLOW_LINKS)) throw new IOException("APPFORGE_TASK_METADATA");
    long size = Files.size(path);
    if (size > limit) throw new IOException("APPFORGE_TASK_METADATA");
    try (var input = new java.io.DataInputStream(Files.newInputStream(path, LinkOption.NOFOLLOW_LINKS))) {
      byte[] bytes = new byte[(int) size];
      input.readFully(bytes);
      if (input.read() != -1) throw new IOException("APPFORGE_TASK_METADATA");
      return bytes;
    }
  }
  static String hash(Path path) throws IOException { return AppForgeApkIntegrity.hash(path, AppForgeApkIntegrity.MAX_APK_BYTES); }

  private JSONObject invoke(String phase, UUID task, UUID run, String expected, String approval,
      String modelKey, AppForgeHarnessJob.Cancellation cancellation) throws Exception {
    var proot = HarnessController.get(context).proot();
    String directory = "/root/.appforge-jobs/" + run;
    String command = "exec /usr/bin/env -i PATH=/usr/bin:/bin LANG=C.UTF-8 HOME=" + ShellQuote.arg(directory + "/skill-home")
        + " DSHA_ANDROID_RUNTIME=1 NARB_DISABLE_NATIVE_CACHE=1 DSHA_DNS_MODE=\"$DSHA_DNS_MODE\" NODE_EXTRA_CA_CERTS=\"$NODE_EXTRA_CA_CERTS\""
        + " APPFORGE_CONSENT_ID=\"$APPFORGE_CONSENT_ID\" APPFORGE_CONSENT_TOKEN=\"$APPFORGE_CONSENT_TOKEN\""
        + " APPFORGE_CONSENT_PACKAGE=\"$APPFORGE_CONSENT_PACKAGE\" APPFORGE_CONSENT_PORT=\"$APPFORGE_CONSENT_PORT\""
        + " APPFORGE_TOOLCHAIN=\"$APPFORGE_TOOLCHAIN\""
        + (modelKey == null ? "" : " " + MODEL_KEY + "=\"$" + MODEL_KEY + "\"")
        + " /usr/local/bin/node"
        + (new java.io.File(proot.getRootfsDir(), "usr/local/share/dsha/dns-compat.cjs").isFile()
            ? " --require=/usr/local/share/dsha/dns-compat.cjs" : "")
        + " " + ShellQuote.arg(directory + "/" + RUNNER) + " " + ShellQuote.arg(phase) + " " + ShellQuote.arg(directory)
        + " " + ShellQuote.arg(expected) + (approval == null ? "" : " " + ShellQuote.arg(approval));
    var env = new java.util.HashMap<String, String>();
    env.put("APPFORGE_TOOLCHAIN", AppForgeToolchain.prepare(context, proot.getRootfsDir(), cancellation));
    if (modelKey != null) env.put(MODEL_KEY, modelKey);
    var receipts = AppForgeToolReceipts.recording();
    var ticket = receipts.begin(base.task(task).toFile(), task, base.work(run).toFile(), run, phase, expected, RUNNER);
    cancellation.enterGuest();
    com.deepseekharness.app.util.BoundedProcessRunner.Result result = null;
    Exception primary = null;
    IOException persistenceFailure = null;
    try {
      try (var consent = new AppForgeCommandConsent(context, run, cancellation::active)) {
        env.putAll(consent.environment());
        proot.requireUserRuntime();
        result = proot.collectAppForgeCommand(command, 150_000, base.work(run).resolve("appforge-command-consent.cjs").toFile(), env,
            "build".equals(phase) ? line -> {
              try { base.progress(task, line); } catch (IOException failure) { throw new java.io.UncheckedIOException(failure); }
            } : null);
      } catch (java.io.UncheckedIOException error) { throw error.getCause(); }
      catch (InterruptedException error) { cancellation.check(); throw error; }
    } catch (Exception failure) { primary = failure; throw failure; }
    finally {
      cancellation.leaveGuest();
      try { receipts.capture(ticket, result, primary); } catch (IOException failure) { persistenceFailure = failure; }
    }
    var collected = result;
    return AppForgeToolReceipts.complete(persistenceFailure, () -> {
      cancellation.check();
      if (collected.exitCode == 1 && !collected.timedOut && !collected.truncated) {
        var errors = AppForgeText.lines(collected.output).filter(line -> line.startsWith("APPFORGE_GENERAL_ERROR ")).collect(java.util.stream.Collectors.toList());
        if (errors.size() == 1) {
          String code = errors.get(0).substring("APPFORGE_GENERAL_ERROR ".length());
          if (code.matches("APPFORGE_[A-Z0-9_]+")) throw new IOException(code);
        }
      }
      String output = GuestCommandOutcome.requireCompleted(collected, "APPFORGE_HARNESS");
      var lines = AppForgeText.lines(output).filter(line -> line.startsWith("APPFORGE_HARNESS ")).collect(java.util.stream.Collectors.toList());
      if (lines.size() != 1) throw new IOException("APPFORGE_HARNESS_RECEIPT_MISSING");
      var data = new JSONObject(lines.get(0).substring("APPFORGE_HARNESS ".length()));
      if (!phase.equals(data.optString("phase"))) throw new IOException("APPFORGE_HARNESS_RECEIPT_MISMATCH");
      return data;
    });
  }
}
