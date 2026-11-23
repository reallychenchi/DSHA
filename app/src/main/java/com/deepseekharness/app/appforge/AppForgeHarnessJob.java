package com.deepseekharness.app.appforge;

import android.content.Context;
import android.net.Uri;
import android.os.FileUtils;
import androidx.annotation.RequiresApi;
import com.deepseekharness.app.BuildConfig;
import com.deepseekharness.app.appforge.AppForgeHarnessHistory.Phase;
import com.deepseekharness.app.backup.AndroidBackupFileSystem;
import com.deepseekharness.app.backup.BackupControl;
import com.deepseekharness.app.backup.DocumentStreams;
import com.deepseekharness.app.core.AppForgeAccess;
import com.deepseekharness.app.core.AppForgeCommandConsent;
import com.deepseekharness.app.core.ConfigStore;
import com.deepseekharness.app.core.HarnessController;
import com.deepseekharness.app.core.RuntimeTasks;
import com.deepseekharness.app.util.AppForgeFixturePatch;
import com.deepseekharness.app.util.BoundedProcessRunner;
import com.deepseekharness.app.util.GuestCommandOutcome;
import com.deepseekharness.app.util.ShellQuote;
import com.deepseekharness.app.util.AppForgeText;
import java.io.ByteArrayOutputStream;
import java.io.DataInputStream;
import java.io.EOFException;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.LinkOption;
import java.nio.file.Path;
import java.nio.file.Paths;
import java.nio.file.StandardOpenOption;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import java.util.stream.Collectors;
import org.json.JSONObject;

/** Android 持有审批和签名权，Harness 只处理当前的临时 APK 工作区。 */
@RequiresApi(30)
public final class AppForgeHarnessJob {
  public static final String SOURCE = "cn.appforge.sprint1.adfixture";
  public static final long FIXTURE_VERSION = 1;
  public static final String AD_RESOURCE = "fixture_ad_enabled";
  static final String LEGACY_TARGET = "cn.appforge.sprint1.adpatched";
  static final String STANDARD_TARGET = LEGACY_TARGET + ".standard";
  public static final String LABEL_TARGET = "cn.appforge.sprint1.labelpatched";
  static final String RECIPE = "appforge-fixture-ad-v1";
  private static final String SKILL = "apk-ad-removal";
  private static final String BUILTIN_SKILL = "appforge-apk-ad-removal.SKILL.md";
  private static final String LABEL_SKILL_ASSET = "appforge-apk-label.SKILL.md";
  private static final String RUNNER = "appforge-harness.mjs";
  private static final String BUILD_ERRORS = "appforge-build-error.mjs";
  private static final String CONSENT_SDK = "appforge-command-consent.cjs";
  private static final String MARKER = "APPFORGE_HARNESS ";
  private static final String MODEL_ERROR = "APPFORGE_HARNESS_MODEL_ERROR ";
  private static final String BUILD_ERROR = "APPFORGE_HARNESS_BUILD_ERROR ";
  public static final String BUILD_AAPT2_UNAVAILABLE = "APPFORGE_HARNESS_BUILD_AAPT2_UNAVAILABLE";
  public static final String BUILD_DECODE_FAILED = "APPFORGE_HARNESS_BUILD_DECODE_FAILED";
  public static final String BUILD_PATCH_WRITE_FAILED = "APPFORGE_HARNESS_BUILD_PATCH_WRITE_FAILED";
  public static final String BUILD_REBUILD_FAILED = "APPFORGE_HARNESS_BUILD_REBUILD_FAILED";
  public static final String BUILD_OUTPUT_CHECK_FAILED = "APPFORGE_HARNESS_BUILD_OUTPUT_CHECK_FAILED";
  public static final String BUILD_STORAGE_INSUFFICIENT = "APPFORGE_HARNESS_BUILD_STORAGE_INSUFFICIENT";
  private static final String MODEL_KEY = "APPFORGE_PATCH_MODEL_KEY";
  private static final String MODEL_REQUEST = "APPFORGE_PATCH_MODEL_REQUEST";
  private static final String MODEL_REPLANS = "APPFORGE_PATCH_MODEL_REPLANS";
  private static final String REPLAN_OF = "APPFORGE_REPLAN_OF";
  public static final int MAX_MODEL_REPLANS = 2;
  private static final String RESOURCE_MISMATCH = "APPFORGE_HARNESS_RECIPE_MISMATCH ";
  public static final String ANALYZE_RESOURCE_MISMATCH = "APPFORGE_HARNESS_ANALYZE_RECIPE_MISMATCH";
  public static final String BUILD_RESOURCE_MISMATCH = "APPFORGE_HARNESS_BUILD_RECIPE_MISMATCH";
  private static final String JOBS = ".appforge-jobs";
  static final String DECISION = "harness-decision";
  static final String APPROVED_PLAN = "approved-plan.json";
  static final String OUTPUT_DIR = "harness-output";
  static final int MAX_APK_BYTES = 8 * 1024 * 1024;
  private static boolean running;
  // 与任务历史共用类锁。审批只在生成该计划的进程内有效。
  private static final Set<UUID> pendingReviews = new HashSet<>();
  private final Context context;

  public enum Change {
    AD(RECIPE, SKILL, AD_RESOURCE, true, false),
    LABEL("appforge-fixture-label-v1", "apk-label", "android:label",
        "AppForge Ad Fixture", "AppForge Renamed Fixture");

    public final String recipe, skill, resource;
    public final Object before, after;

    Change(String recipe, String skill, String resource, Object before, Object after) {
      this.recipe = recipe;
      this.skill = skill;
      this.resource = resource;
      this.before = before;
      this.after = after;
    }

    public String target() {
      return this == LABEL ? LABEL_TARGET : targetPackage();
    }

    boolean matches(String recipe, Object target, Object resource, Object before, Object after) {
      return this.recipe.equals(recipe) && this.resource.equals(resource)
          && this.before.equals(before) && this.after.equals(after)
          && (this == LABEL ? LABEL_TARGET.equals(target) : supportedAdTarget(target));
    }
  }

  public record Plan(UUID taskId, UUID runId, String inputSha, String digest,
      AppForgeRecipeDiscovery.Choice choice, Change change, ModelPlan model) {
    public String skillName() {
      return choice == null ? change.skill : choice.version().name();
    }

    public boolean modelPlanned() { return model != null; }
    public int remainingReplans() { return model == null ? 0 : model.remaining; }
    public UUID replannedFrom() { return model == null ? null : model.previous; }
  }
  public record Artifact(UUID taskId, String inputSha, String sha, String targetPackage) {}
  public record BuildResult(Artifact artifact, Plan replan) {}

  // 用户请求只在当前计划链的内存中保留。
  private static final class ModelPlan {
    final AppForgeAppInventory.Entry selected;
    final String request;
    final int remaining;
    final UUID previous;
    final String previousInput;

    ModelPlan(AppForgeAppInventory.Entry selected, String request, int remaining, UUID previous, String previousInput) {
      this.selected = selected;
      this.request = request;
      this.remaining = remaining;
      this.previous = previous;
      this.previousInput = previousInput;
    }
  }

  public static String targetPackage() {
    return "appforge".equals(BuildConfig.BUILD_TYPE) ? STANDARD_TARGET : LEGACY_TARGET;
  }

  static boolean supportedTarget(Object target) {
    return supportedAdTarget(target) || LABEL_TARGET.equals(target);
  }

  static boolean supportedAdTarget(Object target) {
    return LEGACY_TARGET.equals(target) || STANDARD_TARGET.equals(target);
  }
  public static final class Cancelled extends IOException {
    private Cancelled() { super("APPFORGE_HARNESS_CANCELLED"); }
  }

  public enum Step {
    READ_INPUT, ANALYZE, PLAN_WITH_MODEL, VERIFY_PLAN, VERIFY_APPROVAL, REBUILD, SIGN_AND_VERIFY
  }

  /** 只中断本次任务的 guest 等待。进入结果提交后，取消不再改变结果。 */
  public static final class Cancellation {
    private final Runnable revoke = this::request;
    private boolean requested, sealed;
    private Thread guestWaiter;
    private volatile Step step;

    public Step step() {
      return step;
    }
    void step(Step value) { step = value; }

    public synchronized boolean request() {
      if (sealed || requested) return false;
      requested = true;
      if (guestWaiter != null) guestWaiter.interrupt();
      return true;
    }

    synchronized void check() throws Cancelled {
      if (requested) throw new Cancelled();
    }

    synchronized boolean active() { return !requested && !sealed; }

    synchronized void seal() throws Cancelled {
      check();
      sealed = true;
    }

    synchronized void enterGuest() throws Cancelled {
      check();
      guestWaiter = Thread.currentThread();
    }

    synchronized void leaveGuest() {
      guestWaiter = null;
      if (requested) Thread.interrupted();
    }
  }

  public record TaskStatus(UUID taskId, String skill, String skillVersion, String inputSha, String phase,
      String error, String outputSha, long updatedAt, List<String> timeline, boolean buildStarted) {}

  public AppForgeHarnessJob(Context context) {
    this(context, new AndroidBackupFileSystem());
  }

  private final com.deepseekharness.app.backup.BackupFileSystem historyFileSystem;

  AppForgeHarnessJob(Context context, com.deepseekharness.app.backup.BackupFileSystem historyFileSystem) {
    this.context = context.getApplicationContext();
    this.historyFileSystem = historyFileSystem;
  }

  AppForgeHarnessHistory history() throws IOException {
    var fs = historyFileSystem;
    return new AppForgeHarnessHistory(fs,
        fs.child(context.getNoBackupFilesDir().getCanonicalFile(), "appforge/tasks"));
  }

  public static synchronized boolean exitIfIdle(Context context) {
    if (running) return false;
    AppForgeAccess.restrict(context);
    pendingReviews.clear();
    return true;
  }

  void begin(Cancellation cancellation) throws IOException {
    synchronized (AppForgeHarnessJob.class) {
      cancellation.check();
      if (running) throw new IOException("APPFORGE_HARNESS_BUSY");
      AppForgeAccess.registerManagedApkTask(context, cancellation.revoke);
      running = true;
    }
  }

  static synchronized void finish(Cancellation cancellation) {
    AppForgeAccess.unregisterManagedApkTask(cancellation.revoke);
    running = false;
  }

  public Plan analyze(AppForgeAppInventory inventory, AppForgeAppInventory.Entry selected,
      AppForgeRecipeDiscovery.Choice choice, Cancellation cancellation) throws Exception {
    Change change = choice == null ? Change.AD : choice.recipe().change();
    if (change == null) throw new IOException("APPFORGE_RECIPE_INPUT_CHANGED");
    return analyzeInstalled(inventory, selected, choice, null, change, cancellation);
  }

  public Plan analyzeLabel(AppForgeAppInventory inventory, AppForgeAppInventory.Entry selected,
      Cancellation cancellation) throws Exception {
    return analyzeInstalled(inventory, selected, null, null, Change.LABEL, cancellation);
  }

  public Plan analyzeWithModel(AppForgeAppInventory inventory, AppForgeAppInventory.Entry selected,
      String request, int replans, Cancellation cancellation) throws Exception {
    if (request == null || AppForgeText.isBlank(request) || request.indexOf(0) >= 0
        || request.getBytes(StandardCharsets.UTF_8).length > 1024
        || replans < 0 || replans > MAX_MODEL_REPLANS)
      throw new IOException("APPFORGE_MODEL_PLAN_INPUT");
    return analyzeInstalled(inventory, selected, null, new ModelPlan(selected, request, replans, null, ""),
        Change.AD, cancellation);
  }

  private Plan analyzeInstalled(AppForgeAppInventory inventory, AppForgeAppInventory.Entry selected,
      AppForgeRecipeDiscovery.Choice choice, ModelPlan model, Change change, Cancellation cancellation)
      throws Exception {
    return analyze(() -> {
      if (!SOURCE.equals(selected.packageName()))
        throw new IOException("APPFORGE_HARNESS_FIXTURE_UNSUPPORTED");
      return new AppForgeApkStore(context).extract(inventory, selected);
    }, choice, receipt -> {
      var discovery = new AppForgeRecipeDiscovery(context);
      discovery.requireMatch(inventory, selected, choice, receipt.sha256());
      return discovery.verifySkill(choice);
    }, model, change, cancellation);
  }

  public Plan analyzeDocument(Uri uri, Cancellation cancellation) throws Exception {
    return analyze(() -> new AppForgeApkStore(context).importDocument(context, uri, MAX_APK_BYTES, cancellation),
        null, null, null, Change.AD, cancellation);
  }

  private interface SkillLoader {
    byte[] load(AppForgeApkStore.Receipt receipt) throws Exception;
  }

  private Plan analyze(java.util.concurrent.Callable<AppForgeApkStore.Receipt> snapshot,
      AppForgeRecipeDiscovery.Choice choice, SkillLoader loader, ModelPlan model,
      Change change, Cancellation cancellation)
      throws Exception {
    begin(cancellation);
    UUID tracked = null;
    try (RuntimeTasks ignored = RuntimeTasks.begin("分析 APK")) {
      requireToolEnvironment();
      cancellation.check();
      cancellation.step = Step.READ_INPUT;
      byte[] builtin = choice == null ? builtinSkill(change) : null;
      String name = choice == null ? change.skill : choice.version().name();
      String version = choice == null ? AppForgeHarnessHistory.documentVersion(AppForgeFixturePatch.digest(builtin))
          : AppForgeHarnessHistory.archiveVersion(choice.version().sha());
      var receipt = snapshot.call();
      synchronized (AppForgeHarnessJob.class) {
        var source = AppForgeApkStore.boundMetadata(task(receipt.taskId()), receipt.taskId(), receipt.sha256());
        history().beginDetailed(receipt.taskId(), receipt.sha256(), name, version,
            com.deepseekharness.app.backup.BackupJson.number(source, AppForgeApkStore.CREATED_AT));
      }
      tracked = receipt.taskId();
      cancellation.check();
      if (!SOURCE.equals(receipt.packageName())) throw new IOException("APPFORGE_HARNESS_FIXTURE_UNSUPPORTED");
      if (model != null && model.previous != null && !model.previousInput.equals(receipt.sha256()))
        throw new IOException("APPFORGE_HARNESS_INPUT_CHANGED");
      byte[] skill = choice == null ? builtin : loader.load(receipt);
      UUID run = UUID.randomUUID();
      Path work = work(run);
      Files.createDirectories(work.getParent());
      Files.createDirectory(work);
      Files.copy(task(receipt.taskId()).resolve("input/base.apk"), work.resolve("input.apk"));
      copyAsset(RUNNER, work.resolve(RUNNER));
      copyAsset(BUILD_ERRORS, work.resolve(BUILD_ERRORS));
      copyAsset("appforge-managed-tools.mjs", work.resolve("appforge-managed-tools.mjs"));
      copyAsset("appforge-tool-profile.mjs", work.resolve("appforge-tool-profile.mjs"));
      copyAsset("appforge-tool-receipts.mjs", work.resolve("appforge-tool-receipts.mjs"));
      if ("appforge".equals(BuildConfig.BUILD_TYPE))
        copyAsset(AppForgeToolReceipts.IDENTITIES, work.resolve(AppForgeToolReceipts.IDENTITIES));
      copyAsset(CONSENT_SDK, work.resolve(CONSENT_SDK));
      if (change == Change.LABEL) copyAsset("appforge-label-change.mjs", work.resolve("appforge-label-change.mjs"));
      Path document = skillDocument(work, name);
      Files.createDirectories(document.getParent());
      Files.write(document, skill, StandardOpenOption.CREATE_NEW);
      JSONObject result;
      ModelPlan continuation = null;
      if (model == null) {
        cancellation.step = Step.ANALYZE;
        result = invoke("analyze", run, receipt.sha256(), null, choice, null, null, change, cancellation, tracked);
      } else {
        cancellation.step = Step.PLAN_WITH_MODEL;
        var key = new ConfigStore(context).readApiKey();
        if (!key.usable()) throw new IOException("APPFORGE_MODEL_KEY_UNAVAILABLE");
        if (key.requireValue().isEmpty()) throw new IOException("APPFORGE_MODEL_KEY_REQUIRED");
        copyAsset("appforge-model-turn.mjs", work.resolve("appforge-model-turn.mjs"));
        copyAsset("appforge-patch-planner.mjs", work.resolve("appforge-patch-planner.mjs"));
        result = invoke("analyze", run, receipt.sha256(), null, choice,
            new ModelInput(model.request, key.requireValue(), model.remaining), model.previous, change, cancellation, tracked);
        int remaining = remainingReplans(model.remaining, result.opt("replansUsed"));
        continuation = new ModelPlan(model.selected, model.request, remaining, model.previous, model.previousInput);
      }
      String digest = result.getString("digest");
      var plan = new Plan(receipt.taskId(), run, receipt.sha256(), digest, choice, change, continuation);
      cancellation.step = Step.VERIFY_PLAN;
      verifyPlan(plan);
      cancellation.seal();
      synchronized (AppForgeHarnessJob.class) {
        record(tracked, Phase.PLAN_READY, "", digest);
        pendingReviews.add(tracked);
      }
      return plan;
    } catch (Exception failure) {
      recordFailure(tracked, failure);
      throw failure;
    } finally {
      finish(cancellation);
    }
  }

  public void cancel(Plan plan) throws IOException {
    synchronized (AppForgeHarnessJob.class) {
      if (running) throw new IOException("APPFORGE_HARNESS_BUSY");
      requireReview(plan);
      try {
        decide(plan, "CANCELLED");
        record(plan.taskId(), Phase.CANCELLED, "", "");
      } finally {
        pendingReviews.remove(plan.taskId());
      }
    }
  }

  public BuildResult approveOrReplan(Plan plan, Cancellation cancellation) throws Exception {
    try {
      return new BuildResult(approveAndBuild(plan, cancellation), null);
    } catch (IOException failure) {
      if (!canReplanBuild(plan.remainingReplans(), failure.getMessage())) throw failure;
      cancellation.check();
      var previous = readHistory(plan.taskId());
      if (previous.latest().phase() != Phase.FAILED || !BUILD_REBUILD_FAILED.equals(previous.latest().code()))
        throw failure;
      var model = new ModelPlan(plan.model().selected, plan.model().request, plan.remainingReplans() - 1,
          plan.taskId(), plan.inputSha());
      Plan next = analyzeInstalled(new AppForgeAppInventory(context), model.selected, null, model, Change.AD, cancellation);
      return new BuildResult(null, next);
    }
  }

  static boolean canReplanBuild(int remaining, String code) {
    return remaining > 0 && remaining <= MAX_MODEL_REPLANS && BUILD_REBUILD_FAILED.equals(code);
  }

  static int remainingReplans(int budget, Object used) throws IOException {
    if (budget < 0 || budget > MAX_MODEL_REPLANS || !(used instanceof Integer count) || count < 0 || count > budget)
      throw new IOException("APPFORGE_MODEL_PLAN_INVALID");
    return budget - count;
  }

  private Artifact approveAndBuild(Plan plan, Cancellation cancellation) throws Exception {
    begin(cancellation);
    UUID tracked = null;
    try (RuntimeTasks ignored = RuntimeTasks.begin("按已批准计划重建 APK")) {
      AppForgeHarnessHistory.Task current;
      synchronized (AppForgeHarnessJob.class) {
        current = requireReview(plan);
        pendingReviews.remove(plan.taskId());
      }
      tracked = plan.taskId();
      cancellation.check();
      cancellation.step = Step.VERIFY_APPROVAL;
      byte[] approvedPlan = verifyPlan(plan);
      requireToolEnvironment();
      verifySource(plan.taskId(), plan.inputSha());
      verifySkillVersion(plan, current.skillVersion());
      Path dir = Files.createDirectory(task(plan.taskId()).resolve(OUTPUT_DIR));
      Files.write(dir.resolve(APPROVED_PLAN), approvedPlan, StandardOpenOption.CREATE_NEW);
      decide(plan, "APPROVED");
      record(tracked, Phase.APPROVED, "", "");
      cancellation.step = Step.REBUILD;
      JSONObject result = invoke("build", plan.runId(), plan.inputSha(), plan.digest(), plan.choice(), null,
          plan.replannedFrom(), plan.change(), cancellation, tracked);
      if (history().read(tracked).latest().phase() != Phase.BUILDING)
        throw new IOException("APPFORGE_HARNESS_PROGRESS_MISSING");
      Path unsigned = work(plan.runId()).resolve("rebuilt.apk");
      if (!plan.digest().equals(result.getString("approval"))
          || !hash(unsigned).equals(result.getString("unsignedSha")))
        throw new IOException("APPFORGE_HARNESS_ARTIFACT_MISMATCH");
      cancellation.seal();
      cancellation.step = Step.SIGN_AND_VERIFY;
      record(tracked, Phase.SIGNING, "", "");
      Path staged = dir.resolve("unsigned.apk");
      Files.copy(unsigned, staged);
      if (!hash(staged).equals(result.getString("unsignedSha")))
        throw new IOException("APPFORGE_HARNESS_ARTIFACT_MISMATCH");
      Path signed = dir.resolve("signed.apk");
      String target = plan.change().target();
      var signature = new AppForgeSigningEvidence(new com.deepseekharness.app.backup.AndroidBackupFileSystem()).execute(
          task(tracked).toFile(), tracked, plan.inputSha(), plan.digest(), target, FIXTURE_VERSION, false,
          () -> new AppForgeSigning(context).signHarnessVariant(staged, signed, target));
      String sha = signature.apkSha256();
      verifySource(plan.taskId(), plan.inputSha());
      record(tracked, Phase.VERIFIED, "", "");
      Files.write(dir.resolve("signed.sha256"), sha.getBytes(StandardCharsets.UTF_8),
          StandardOpenOption.CREATE_NEW, StandardOpenOption.WRITE);
      synchronized (AppForgeHarnessJob.class) {
        history().signed(tracked, sha, new AppForgeHarnessHistory.Output(target, signature.signerSha256()));
      }
      return new Artifact(plan.taskId(), plan.inputSha(), sha, target);
    } catch (Exception failure) {
      recordFailure(tracked, failure);
      throw failure;
    } finally {
      finish(cancellation);
    }
  }

  void recordFailure(UUID task, Exception failure) throws IOException {
    if (task == null) return;
    String detail = failure.getMessage();
    String code = detail != null && detail.matches("APPFORGE_[A-Z0-9_]{1,80}")
        ? detail : "APPFORGE_HARNESS_FAILED";
    try {
      if (failure instanceof Cancelled) record(task, Phase.CANCELLED, "", "");
      else record(task, Phase.FAILED, code, "");
    } catch (IOException historyFailure) {
      if (failure instanceof Cancelled) {
        historyFailure.addSuppressed(failure);
        throw historyFailure;
      }
      failure.addSuppressed(historyFailure);
    }
  }

  void record(UUID task, Phase phase, String error, String sha) throws IOException {
    synchronized (AppForgeHarnessJob.class) {
      history().advance(task, phase, error, sha);
    }
  }

  private AppForgeHarnessHistory.Task requireReview(Plan plan) throws IOException {
    var current = history().read(plan.taskId());
    if (!pendingReviews.contains(plan.taskId()) || current == null || !current.latest().phase().review()
        || !current.latest().sha().equals(plan.digest()) || !current.inputSha().equals(plan.inputSha())
        || !current.skill().equals(plan.skillName()))
      throw new IOException("APPFORGE_HARNESS_APPROVAL_MISMATCH");
    return current;
  }

  void generalPlanReady(UUID task, String digest) throws IOException {
    synchronized (AppForgeHarnessJob.class) {
      record(task, Phase.PLAN_READY, "", digest);
      pendingReviews.add(task);
    }
  }

  void consumeGeneralReview(UUID task, String digest) throws IOException {
    synchronized (AppForgeHarnessJob.class) {
      var current = history().read(task);
      if (current == null || current.latest().phase() != Phase.PLAN_READY
          || !current.latest().sha().equals(digest) || !pendingReviews.remove(task))
        throw new IOException("APPFORGE_HARNESS_APPROVAL_MISMATCH");
    }
  }

  public List<TaskStatus> listHistory() throws IOException {
    synchronized (AppForgeHarnessJob.class) {
      Path tasks = AppForgeApkStore.taskDirectory(context);
      if (!Files.isDirectory(tasks, LinkOption.NOFOLLOW_LINKS)) return List.of();
      var history = history();
      var result = new ArrayList<TaskStatus>();
      try (var paths = Files.newDirectoryStream(tasks)) {
        for (Path path : paths) {
          String name = path.getFileName().toString();
          if (!name.matches("[a-f0-9]{8}(?:-[a-f0-9]{4}){3}-[a-f0-9]{12}")
              || !Files.isDirectory(path, LinkOption.NOFOLLOW_LINKS)) continue;
          UUID id = UUID.fromString(name);
          var task = history.read(id);
          if (task == null) continue;
          var last = task.latest();
          Phase recovered = running ? null : recoverPhase(path, last, pendingReviews.contains(id));
          if (recovered != null) {
            record(id, recovered, "", "");
            task = history.read(id);
            last = task.latest();
          }
          var timeline = List.copyOf(task.events().stream().map(e -> e.phase().name()
              + " · " + java.time.Instant.ofEpochMilli(e.time())).collect(Collectors.toList()));
          result.add(new TaskStatus(id, task.skill(), task.skillVersion(), task.inputSha(), last.phase().name(), last.code(),
              last.phase() == Phase.READY_TO_INSTALL ? last.sha() : "", last.time(), timeline,
              task.events().stream().anyMatch(event -> event.phase() == Phase.BUILDING || event.phase() == Phase.APPROVED)));
        }
      }
      result.sort(java.util.Comparator.comparingLong(TaskStatus::updatedAt).reversed());
      return List.copyOf(result);
    }
  }

  AppForgeHarnessHistory.Task readHistory(UUID id) throws IOException {
    synchronized (AppForgeHarnessJob.class) {
      var task = history().read(id);
      if (task == null) throw new IOException("APPFORGE_HARNESS_HISTORY");
      return task;
    }
  }

  static Phase recoverPhase(Path path, AppForgeHarnessHistory.Event last, boolean liveReview) throws IOException {
    if (!last.phase().active()) return null;
    if (!last.phase().review()) return Phase.INTERRUPTED;
    Path decision = path.resolve(DECISION);
    if (Files.isRegularFile(decision, LinkOption.NOFOLLOW_LINKS)
        && Files.size(decision) <= 128 && ("CANCELLED\n" + last.sha()).equals(Files.readString(decision)))
      return Phase.CANCELLED;
    return liveReview ? null : Phase.INTERRUPTED;
  }

  private void decide(Plan plan, String decision) throws IOException {
    Files.write(task(plan.taskId()).resolve(DECISION),
        (decision + "\n" + plan.digest()).getBytes(StandardCharsets.UTF_8),
        StandardOpenOption.CREATE_NEW, StandardOpenOption.WRITE);
  }

  void requireToolEnvironment() throws IOException {
    var proot = HarnessController.get(context).proot();
    if (!proot.isEnvironmentReady()) throw new IOException("APPFORGE_HARNESS_ENVIRONMENT_REQUIRED");
    proot.requireUserRuntime();
  }

  public Path stageInstall(Artifact artifact) throws Exception {
    var cancellation = new Cancellation();
    begin(cancellation);
    try {
      Path apk = verifiedInstallSource(artifact);
      cancellation.check();
      Path cache = context.getCacheDir().toPath().resolve("appforge-install");
      Files.createDirectories(cache);
      Path copy = Files.createTempFile(cache, "harness-", ".apk");
      try {
        Files.copy(apk, copy, java.nio.file.StandardCopyOption.REPLACE_EXISTING);
        String copied = AppForgeGeneralJob.isGeneral(task(artifact.taskId())) ? AppForgeGeneralJob.hash(copy) : hash(copy);
        if (!copied.equals(artifact.sha())) throw new IOException("APPFORGE_HARNESS_SIGNED_MISMATCH");
        cancellation.seal();
        return copy;
      } catch (Exception error) {
        Files.deleteIfExists(copy);
        throw error;
      }
    } finally {
      finish(cancellation);
    }
  }

  void checkInstall(UUID taskId) throws Exception {
    var cancellation = new Cancellation();
    begin(cancellation);
    try {
      verifiedInstallSource(signedArtifact(taskId));
      cancellation.seal();
    } finally {
      finish(cancellation);
    }
  }

  private Path verifiedInstallSource(Artifact artifact) throws Exception {
    if (AppForgeGeneralJob.isGeneral(task(artifact.taskId()))) return new AppForgeGeneralJob(context).verifyInstall(artifact);
    verifySource(artifact.taskId(), artifact.inputSha());
    Path apk = task(artifact.taskId()).resolve("harness-output/signed.apk");
    if (!hash(apk).equals(artifact.sha())) throw new IOException("APPFORGE_HARNESS_SIGNED_MISMATCH");
    new AppForgeSigning(context).verifyHarnessInstall(apk, artifact.targetPackage());
    return apk;
  }

  public Artifact signedArtifact(UUID taskId) throws IOException {
    synchronized (AppForgeHarnessJob.class) {
      if (AppForgeGeneralJob.isGeneral(task(taskId))) return new AppForgeGeneralJob(context).signedArtifact(taskId);
      var saved = history().read(taskId);
      if (saved == null || saved.latest().phase() != Phase.READY_TO_INSTALL)
        throw new IOException("APPFORGE_HARNESS_NOT_SIGNED");
      String sha = saved.latest().sha();
      Path apk = task(taskId).resolve("harness-output/signed.apk");
      if (!sha.equals(hash(apk))) throw new IOException("APPFORGE_HARNESS_SIGNED_MISMATCH");
      return new Artifact(taskId, saved.inputSha(), sha, AppForgeSigning.harnessTarget(apk));
    }
  }

  public String exportSignedArtifact(UUID taskId, String expected, Uri destination) throws IOException {
    if (!"content".equals(destination.getScheme())) throw new IOException("APPFORGE_APK_EXPORT_DESTINATION");
    var artifact = signedArtifact(taskId);
    if (!artifact.sha().equals(expected)) throw new IOException("APPFORGE_HARNESS_SIGNED_MISMATCH");
    if (AppForgeGeneralJob.isGeneral(task(taskId))) return exportGeneral(taskId, expected, destination);
    byte[] bytes = apkBytes(task(taskId).resolve("harness-output/signed.apk"));
    if (!expected.equals(AppForgeFixturePatch.digest(bytes)))
      throw new IOException("APPFORGE_HARNESS_SIGNED_MISMATCH");

    var resolver = context.getContentResolver();
    var control = new BackupControl(null);
    try (var output = DocumentStreams.output(resolver, destination, control)) {
      output.write(bytes);
    }
    try (var input = new DataInputStream(DocumentStreams.input(resolver, destination, control))) {
      byte[] observed = new byte[bytes.length];
      try {
        input.readFully(observed);
      } catch (EOFException truncated) {
        throw new IOException("APPFORGE_APK_EXPORT_MISMATCH", truncated);
      }
      if (input.read() != -1 || !Arrays.equals(bytes, observed))
        throw new IOException("APPFORGE_APK_EXPORT_MISMATCH");
    }
    return expected;
  }

  private String exportGeneral(UUID taskId, String expected, Uri destination) throws IOException {
    var resolver = context.getContentResolver();
    var control = new BackupControl(null);
    String observed;
    try (var input = Files.newInputStream(task(taskId).resolve("harness-output/signed.apk"), LinkOption.NOFOLLOW_LINKS);
         var output = DocumentStreams.output(resolver, destination, control)) {
      observed = com.deepseekharness.app.util.AppForgeApkIntegrity.copy(input, output,
          com.deepseekharness.app.util.AppForgeApkIntegrity.MAX_APK_BYTES);
    }
    if (!expected.equals(observed)) throw new IOException("APPFORGE_APK_EXPORT_MISMATCH");
    try (var input = DocumentStreams.input(resolver, destination, control)) {
      if (!expected.equals(com.deepseekharness.app.util.AppForgeApkIntegrity.hash(input,
          com.deepseekharness.app.util.AppForgeApkIntegrity.MAX_APK_BYTES))) throw new IOException("APPFORGE_APK_EXPORT_MISMATCH");
    }
    return expected;
  }

  record InstalledArtifact(String sha, long updatedAt) {}

  InstalledArtifact installedArtifact(String targetPackage) throws IOException {
    try {
      var pm = context.getPackageManager();
      var before = pm.getPackageInfo(targetPackage, 0);
      String apk = before.applicationInfo.sourceDir;
      String sha = supportedTarget(targetPackage) ? hash(Paths.get(apk)) : AppForgeGeneralJob.hash(Paths.get(apk));
      var after = pm.getPackageInfo(targetPackage, 0);
      if (!apk.equals(after.applicationInfo.sourceDir) || before.lastUpdateTime != after.lastUpdateTime)
        throw new IOException("APPFORGE_INSTALL_PACKAGE_CHANGED");
      return new InstalledArtifact(sha, after.lastUpdateTime);
    } catch (android.content.pm.PackageManager.NameNotFoundException absent) {
      return new InstalledArtifact("", 0);
    }
  }

  private void requireOriginal(String expected) throws Exception {
    var info = context.getPackageManager().getApplicationInfo(SOURCE, 0);
    if (!hash(Paths.get(info.sourceDir)).equals(expected))
      throw new IOException("APPFORGE_HARNESS_ORIGINAL_CHANGED");
  }

  private void verifySource(UUID id, String expected) throws Exception {
    Path root = task(id);
    if (!hash(root.resolve("input/base.apk")).equals(expected))
      throw new IOException("APPFORGE_HARNESS_INPUT_CHANGED");
    var fields = AppForgeApkStore.boundMetadata(root, id, expected);
    if (!SOURCE.equals(fields.get("packageName")))
      throw new IOException("APPFORGE_TASK_METADATA");
    Object origin = fields.get("origin");
    if (origin == null || AppForgeApkStore.INSTALLED.equals(origin)) requireOriginal(expected);
    else if (!AppForgeApkStore.IMPORTED.equals(origin)) throw new IOException("APPFORGE_TASK_METADATA");
  }

  private byte[] verifyPlan(Plan plan) throws Exception {
    Path file = work(plan.runId()).resolve("plan.json");
    byte[] bytes = Files.readAllBytes(file);
    var decoded = new JSONObject(new String(bytes, StandardCharsets.UTF_8));
    UUID previous = plan.replannedFrom();
    if (!AppForgeFixturePatch.digest(bytes).equals(plan.digest())
        || !plan.skillName().equals(decoded.optString("skill"))
        || !(plan.choice() == null ? "" : plan.choice().binding()).equals(decoded.optString("binding"))
        || !SOURCE.equals(decoded.optString("sourcePackage")) || !plan.change().target().equals(decoded.optString("targetPackage"))
        || !plan.inputSha().equals(decoded.optString("inputSha"))
        || !(plan.modelPlanned() ? "deepseek" : "").equals(decoded.optString("planner"))
        || (previous == null ? decoded.has("replanOf") || decoded.has("previousFailure")
            : !previous.toString().equals(decoded.optString("replanOf"))
                || !BUILD_REBUILD_FAILED.equals(decoded.optString("previousFailure")))
        || !plan.change().matches(decoded.optString("recipe"), decoded.opt("targetPackage"),
            decoded.opt("resource"), decoded.opt("before"), decoded.opt("after")))
      throw new IOException("APPFORGE_HARNESS_APPROVAL_MISMATCH");
    return bytes;
  }

  private record ModelInput(String request, String apiKey, int replans) {}

  private JSONObject invoke(String phase, UUID id, String inputSha, String digest,
      AppForgeRecipeDiscovery.Choice choice, ModelInput model, UUID previous, Change change,
      Cancellation cancellation) throws Exception {
    return invoke(phase, id, inputSha, digest, choice, model, previous, change, cancellation, null);
  }

  private JSONObject invoke(String phase, UUID id, String inputSha, String digest,
      AppForgeRecipeDiscovery.Choice choice, ModelInput model, UUID previous, Change change,
      Cancellation cancellation, UUID tracked) throws Exception {
    var proot = HarnessController.get(context).proot();
    String identitySha = Files.isRegularFile(work(id).resolve(AppForgeToolReceipts.IDENTITIES), LinkOption.NOFOLLOW_LINKS)
        ? AppForgeFixturePatch.digest(AppForgeGeneralJob.small(work(id).resolve(AppForgeToolReceipts.IDENTITIES), 16 * 1024)) : null;
    String directory = "/root/" + JOBS + "/" + id;
    String command = "exec /usr/bin/env -i PATH=/usr/bin:/bin LANG=C.UTF-8 HOME="
        + ShellQuote.arg(directory + "/skill-home")
        + " DSHA_ANDROID_RUNTIME=1 NARB_DISABLE_NATIVE_CACHE=1"
        + " DSHA_DNS_MODE=\"$DSHA_DNS_MODE\" NODE_EXTRA_CA_CERTS=\"$NODE_EXTRA_CA_CERTS\""
        + " APPFORGE_CONSENT_ID=\"$APPFORGE_CONSENT_ID\""
        + " APPFORGE_CONSENT_TOKEN=\"$APPFORGE_CONSENT_TOKEN\""
        + " APPFORGE_CONSENT_PACKAGE=\"$APPFORGE_CONSENT_PACKAGE\""
        + " APPFORGE_CONSENT_PORT=\"$APPFORGE_CONSENT_PORT\" "
        + (model == null ? "" : MODEL_KEY + "=\"$" + MODEL_KEY + "\" "
            + MODEL_REQUEST + "=\"$" + MODEL_REQUEST + "\" "
            + MODEL_REPLANS + "=" + model.replans() + " ")
        + REPLAN_OF + "=" + ShellQuote.arg(previous == null ? "" : previous.toString()) + " "
        + "APPFORGE_FIXTURE_CHANGE=" + (change == Change.LABEL ? "label " : "ad ")
        + "APPFORGE_TARGET_PACKAGE=" + ShellQuote.arg(change.target())
        + ("appforge".equals(BuildConfig.BUILD_TYPE) ? " APPFORGE_TOOLCHAIN=\"$APPFORGE_TOOLCHAIN\"" : "")
        + (identitySha == null ? "" : " APPFORGE_TOOL_IDENTITIES_SHA=" + ShellQuote.arg(identitySha))
        + " /usr/local/bin/node"
        + (new java.io.File(proot.getRootfsDir(), "usr/local/share/dsha/dns-compat.cjs").isFile()
            ? " --require=/usr/local/share/dsha/dns-compat.cjs" : "") + " "
        + ShellQuote.arg(directory + "/" + RUNNER) + " " + ShellQuote.arg(phase)
        + " " + ShellQuote.arg(directory) + " " + ShellQuote.arg(inputSha)
        + (digest == null ? "" : " " + ShellQuote.arg(digest));
    if (choice != null) {
      if (digest == null) command += " -";
      command += " " + ShellQuote.arg(choice.version().name()) + " " + ShellQuote.arg(choice.binding());
    }
    var environment = new java.util.HashMap<String, String>();
    if ("appforge".equals(BuildConfig.BUILD_TYPE)) {
      String tools = AppForgeToolchain.prepare(context, proot.getRootfsDir(), cancellation);
      environment.put("APPFORGE_TOOLCHAIN", tools);
    }
    if (model != null) {
      environment.put(MODEL_KEY, model.apiKey());
      environment.put(MODEL_REQUEST, model.request());
    }
    var receipts = AppForgeToolReceipts.recording();
    var ticket = tracked != null && "appforge".equals(BuildConfig.BUILD_TYPE)
        ? receipts.begin(task(tracked).toFile(), tracked, work(id).toFile(), id, phase, inputSha, RUNNER) : null;
    BoundedProcessRunner.Result process = null;
    Exception primary = null;
    IOException persistenceFailure = null;
    cancellation.enterGuest();
    try {
      try (var consent = new AppForgeCommandConsent(context, id, cancellation::active)) {
        environment.putAll(consent.environment());
        proot.requireUserRuntime();
        process = proot.collectAppForgeCommand(command, 150_000, work(id).resolve(CONSENT_SDK).toFile(),
            environment, tracked == null || !"build".equals(phase) ? null : line -> {
              try { progress(tracked, line); }
              catch (IOException failure) { throw new java.io.UncheckedIOException(failure); }
            });
      } catch (java.io.UncheckedIOException failure) {
        throw failure.getCause();
      } catch (InterruptedException interrupted) {
        cancellation.check(); throw interrupted;
      }
    } catch (Exception failure) { primary = failure; throw failure;
    } finally {
      cancellation.leaveGuest();
      try { receipts.capture(ticket, process, primary); } catch (IOException failure) { persistenceFailure = failure; }
    }
    var collected = process;
    return AppForgeToolReceipts.complete(persistenceFailure, () -> {
      cancellation.check();
      String output = requireGuestOutput(collected, phase);
      var lines = AppForgeText.lines(output).filter(line -> line.startsWith(MARKER)).toArray(String[]::new);
      if (lines.length != 1) throw new IOException("APPFORGE_HARNESS_RECEIPT_MISSING");
      var json = new JSONObject(lines[0].substring(MARKER.length()));
      if (!phase.equals(json.optString("phase"))) throw new IOException("APPFORGE_HARNESS_RECEIPT_MISMATCH");
      return json;
    });
  }

  void progress(UUID task, String line) throws IOException {
    Phase phase = progressPhase(line);
    if (phase != null) record(task, phase, "", "");
  }

  static Phase progressPhase(String line) throws IOException {
    String marker = "APPFORGE_HARNESS_STAGE ";
    if (!line.startsWith(marker)) return null;
    return switch (line.substring(marker.length())) {
      case "PATCHING" -> Phase.PATCHING;
      case "BUILDING" -> Phase.BUILDING;
      default -> throw new IOException("APPFORGE_HARNESS_PROGRESS_INVALID");
    };
  }

  static String requireGuestOutput(BoundedProcessRunner.Result result, String phase) throws IOException {
    if (result != null && result.exitCode == 1 && !result.timedOut && !result.truncated) {
      var receipts = AppForgeText.lines(result.output).filter(line -> line.startsWith(RESOURCE_MISMATCH))
          .collect(Collectors.toList());
      if (receipts.equals(List.of(RESOURCE_MISMATCH + phase))) {
        if ("analyze".equals(phase)) throw new IOException(ANALYZE_RESOURCE_MISMATCH);
        if ("build".equals(phase)) throw new IOException(BUILD_RESOURCE_MISMATCH);
      }
      var modelErrors = AppForgeText.lines(result.output)
          .filter(line -> line.startsWith(MODEL_ERROR)).collect(Collectors.toList());
      if ("analyze".equals(phase) && modelErrors.size() == 1) {
        String code = modelErrors.get(0).substring(MODEL_ERROR.length());
        if (code.matches("APPFORGE_MODEL_[A-Z_]{1,60}")) throw new IOException(code);
      }
      if ("build".equals(phase)) {
        var buildErrors = AppForgeText.lines(result.output)
            .filter(line -> line.startsWith(BUILD_ERROR)).collect(Collectors.toList());
        if (buildErrors.size() == 1) {
          String code = switch (buildErrors.get(0).substring(BUILD_ERROR.length())) {
            case "AAPT2_UNAVAILABLE" -> BUILD_AAPT2_UNAVAILABLE;
            case "DECODE_FAILED" -> BUILD_DECODE_FAILED;
            case "PATCH_WRITE_FAILED" -> BUILD_PATCH_WRITE_FAILED;
            case "REBUILD_FAILED" -> BUILD_REBUILD_FAILED;
            case "OUTPUT_CHECK_FAILED" -> BUILD_OUTPUT_CHECK_FAILED;
            case "STORAGE_INSUFFICIENT" -> BUILD_STORAGE_INSUFFICIENT;
            default -> null;
          };
          if (code != null) throw new IOException(code);
        }
      }
    }
    return GuestCommandOutcome.requireCompleted(result, "APPFORGE_HARNESS");
  }

  private void copyAsset(String asset, Path to) throws IOException {
    try (var input = context.getAssets().open(asset)) {
      Files.copy(input, to);
    }
  }

  private byte[] builtinSkill(Change change) throws IOException {
    String asset = change == Change.LABEL ? LABEL_SKILL_ASSET : BUILTIN_SKILL;
    try (var input = context.getAssets().open(asset); var output = new ByteArrayOutputStream()) {
      FileUtils.copy(input, output);
      return output.toByteArray();
    }
  }

  private static Path skillDocument(Path work, String name) {
    return work.resolve("skill-home/skills").resolve(name).resolve("SKILL.md");
  }

  private void verifySkillVersion(Plan plan, String expected) throws IOException {
    var choice = plan.choice();
    String version;
    if (choice == null) {
      version = AppForgeHarnessHistory.documentVersion(hash(skillDocument(work(plan.runId()), plan.skillName())));
    } else {
      new AppForgeRecipeDiscovery(context).verifySkill(choice);
      version = AppForgeHarnessHistory.archiveVersion(choice.version().sha());
    }
    if (!expected.equals(version)) throw new IOException("APPFORGE_HARNESS_SKILL_MISMATCH");
  }

  Path task(UUID id) throws IOException {
    return task(new AndroidBackupFileSystem(), new java.io.File(context.getApplicationInfo().dataDir), context.getNoBackupFilesDir(), id);
  }

  static Path task(com.deepseekharness.app.backup.BackupFileSystem fs,
      java.io.File appData, java.io.File noBackup, UUID id) throws IOException {
    // 只解析 framework 提供的应用 authority；no_backup 本身及其后代仍禁止链接。
    var authority = appData.getCanonicalFile();
    if (noBackup.getParentFile() == null || !noBackup.getParentFile().getCanonicalFile().equals(authority))
      throw new IOException("APPFORGE_TASK_PRIVATE_ROOT");
    var directory = fs.child(authority, noBackup.getName());
    if (!fs.stat(directory).type.equals("DIRECTORY")) throw new IOException("APPFORGE_TASK_PRIVATE_ROOT");
    return AppForgeApkStore.taskDirectory(directory).resolve(id.toString());
  }

  Path work(UUID id) throws IOException {
    return work(new AndroidBackupFileSystem(), new java.io.File(context.getApplicationInfo().dataDir), context.getFilesDir(), id);
  }

  static Path work(com.deepseekharness.app.backup.BackupFileSystem fs,
      java.io.File appData, java.io.File files, UUID id) throws IOException {
    // Android 的 /data/user/0 别名属于 framework；不能 canonicalize guest 工作区来绕过链接检查。
    var host = com.deepseekharness.app.util.ColdInstallPackages.bindPrivateFiles(fs, appData, files);
    var directory = fs.child(host.files, com.deepseekharness.app.util.GuestPaths.ROOT_RELATIVE + "/root/" + JOBS);
    var node = fs.stat(directory);
    if (!node.type.equals("DIRECTORY") && !node.type.equals("MISSING"))
      throw new IOException("APPFORGE_HARNESS_WORKSPACE_LINK");
    host.verify(fs);
    return directory.toPath().resolve(id.toString());
  }

  private static String hash(Path file) throws IOException {
    return AppForgeFixturePatch.digest(apkBytes(file));
  }

  private static byte[] apkBytes(Path file) throws IOException {
    if (!Files.isRegularFile(file, LinkOption.NOFOLLOW_LINKS) || Files.size(file) > MAX_APK_BYTES)
      throw new IOException("APPFORGE_HARNESS_APK_INVALID");
    return Files.readAllBytes(file);
  }
}
