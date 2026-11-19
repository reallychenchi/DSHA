package com.deepseekharness.app.appforge;

import android.content.Context;
import androidx.annotation.RequiresApi;
import com.deepseekharness.app.appforge.AppForgeHarnessHistory.Phase;
import com.deepseekharness.app.backup.AndroidBackupFileSystem;
import com.deepseekharness.app.backup.BackupFileSystem;
import com.deepseekharness.app.backup.BackupJson;
import com.deepseekharness.app.util.AppForgeFixturePatch;
import java.io.ByteArrayOutputStream;
import java.io.File;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.TreeMap;
import java.util.UUID;
import java.util.zip.ZipEntry;
import java.util.zip.ZipOutputStream;

/** 按字段重建分享报告，原始诊断、工具输出和私有路径不进入导出。 */
@RequiresApi(30)
public final class AppForgeTaskLog {
  private static final int LIMIT = 3 * 1024 * 1024;
  private static final int PLAN_LIMIT = 4096;
  private static final String MODEL_PLANNER = "deepseek";
  private final AppForgeHarnessJob job;
  private final AppForgeHarnessInstall install;
  private final File noBackup;

  public AppForgeTaskLog(Context context) {
    job = new AppForgeHarnessJob(context);
    install = new AppForgeHarnessInstall(context);
    noBackup = context.getNoBackupFilesDir();
  }

  public record Report(byte[] bytes, String sha, String phase, int stages, int attempts,
      String inputSha, boolean canExportRecovery, String toolsStatus, int toolCalls, int toolIssues, String nativeSigningState) {}
  public record Recovery(byte[] bytes, String sha, String inputSha) {}

  public Report read(UUID task) throws IOException {
    var history = job.readHistory(task);
    var attempts = history.latest().phase() == Phase.READY_TO_INSTALL
        ? install.list(task) : List.<AppForgeHarnessInstall.Receipt>of();
    var fs = new AndroidBackupFileSystem();
    var directory = fs.child(noBackup.getCanonicalFile(), "appforge/tasks/" + task);
    var source = AppForgeApkStore.boundMetadata(directory.toPath(), task, history.inputSha());
    var plan = approvedPlan(fs, directory, history);
    Map<String, Object> tools;
    try { tools = new AppForgeToolReceipts(fs).read(directory, task, history.inputSha()); }
    catch (IOException invalid) { tools = Map.of("status", "unverified", "errorCode", "APPFORGE_TOOL_RECEIPT_INVALID", "phases", List.of()); }
    Map<String, Object> nativeSigning;
    try { nativeSigning = new AppForgeSigningEvidence(fs).read(directory, history, source, plan); }
    catch (IOException invalid) { nativeSigning = Map.of("status", "unverified", "errorCode", "APPFORGE_NATIVE_SIGNING_RECEIPT_INVALID"); }
    return encode(history, attempts, source, plan, tools, nativeSigning, repairLink(fs, directory, history));
  }

  public Recovery recovery(UUID task) throws IOException {
    var report = read(task);
    if (!report.canExportRecovery()) throw new IOException("APPFORGE_RECOVERY_UNAVAILABLE");
    var fs = new AndroidBackupFileSystem();
    var directory = fs.child(noBackup.getCanonicalFile(), "appforge/tasks/" + task);
    byte[] input = fs.small(fs.child(directory, "input/base.apk"), AppForgeHarnessJob.MAX_APK_BYTES);
    return recovery(report, input);
  }

  static Recovery recovery(Report report, byte[] input) throws IOException {
    if (!report.canExportRecovery()) throw new IOException("APPFORGE_RECOVERY_UNAVAILABLE");
    if (!report.inputSha().equals(AppForgeFixturePatch.digest(input)))
      throw new IOException("APPFORGE_RECOVERY_INPUT_CHANGED");
    var bytes = new ByteArrayOutputStream();
    try (var zip = new ZipOutputStream(bytes)) {
      addRecoveryEntry(zip, "original.apk", input);
      addRecoveryEntry(zip, "task-log.json", report.bytes());
    }
    byte[] archive = bytes.toByteArray();
    return new Recovery(archive, AppForgeFixturePatch.digest(archive), report.inputSha());
  }

  private static void addRecoveryEntry(ZipOutputStream zip, String name, byte[] bytes) throws IOException {
    var entry = new ZipEntry(name);
    entry.setTime(0);
    zip.putNextEntry(entry);
    zip.write(bytes);
    zip.closeEntry();
  }

  static Report encode(AppForgeHarnessHistory.Task task,
      List<AppForgeHarnessInstall.Receipt> attempts, Map<String, ?> source,
      Map<String, ?> approvedPlan) throws IOException {
    return encode(task, attempts, source, approvedPlan, Map.of());
  }

  static Report encode(AppForgeHarnessHistory.Task task,
      List<AppForgeHarnessInstall.Receipt> attempts, Map<String, ?> source,
      Map<String, ?> approvedPlan, Map<String, ?> tools) throws IOException {
    return encode(task, attempts, source, approvedPlan, tools, Map.of());
  }

  static Report encode(AppForgeHarnessHistory.Task task,
      List<AppForgeHarnessInstall.Receipt> attempts, Map<String, ?> source,
      Map<String, ?> approvedPlan, Map<String, ?> tools, Map<String, ?> nativeSigning) throws IOException {
    return encode(task, attempts, source, approvedPlan, tools, nativeSigning, Map.of());
  }

  static Report encode(AppForgeHarnessHistory.Task task,
      List<AppForgeHarnessInstall.Receipt> attempts, Map<String, ?> source,
      Map<String, ?> approvedPlan, Map<String, ?> tools, Map<String, ?> nativeSigning, Map<String, ?> repair) throws IOException {
    var stages = new ArrayList<Map<String, Object>>();
    var events = task.events();
    for (int i = 0; i < events.size(); i++) {
      var event = events.get(i);
      var fields = new TreeMap<String, Object>(Map.of(
          "phase", event.phase().name(), "timeMs", event.time(),
          "errorCode", event.code(), "sha256", event.sha()));
      if (i + 1 < events.size()) {
        var next = events.get(i + 1);
        // 中断时间未知；跨阶段时间戳倒退时同样不推算间隔。
        if (next.phase() != AppForgeHarnessHistory.Phase.INTERRUPTED
            && event.time() > 0 && next.time() >= event.time())
          fields.put("durationToNextMs", next.time() - event.time());
      }
      stages.add(fields);
    }
    var installs = new ArrayList<Map<String, ?>>();
    for (var attempt : attempts) {
      if (!task.id().equals(attempt.task()) || !task.latest().sha().equals(attempt.expected()))
        throw new IOException("APPFORGE_LOG_RECEIPT_MISMATCH");
      var fields = new TreeMap<String, Object>(Map.ofEntries(
          Map.entry("attempt", attempt.attempt().toString()),
          Map.entry("outcome", attempt.outcome().name()),
          Map.entry("startedMs", attempt.started()), Map.entry("finishedMs", attempt.finished()),
          Map.entry("systemResult", attempt.systemResult()),
          Map.entry("expectedSha256", attempt.expected()), Map.entry("beforeSha256", attempt.before()),
          Map.entry("observedSha256", attempt.observed()),
          Map.entry("beforeUpdatedMs", attempt.beforeUpdated()),
          Map.entry("observedUpdatedMs", attempt.observedUpdated())));
      if (attempt.runtimeCheck() != null) {
        var check = attempt.runtimeCheck();
        fields.put("manualRuntimeCheck", ordered(Map.of(
            "result", check.result().name(), "timeMs", check.recordedAt())));
      }
      if (attempt.installerStatus() != null) fields.put("installerStatus", attempt.installerStatus());
      installs.add(fields);
    }
    String phase = task.latest().phase().name();
    var report = new TreeMap<String, Object>(Map.of(
        "schemaVersion", 1, "task", task.id().toString(), "skill", task.skill(),
        "inputSha256", task.inputSha(), "phase", phase, "stages", stages,
        "installationAttempts", installs));
    if (!task.skillVersion().isEmpty())
      report.put(AppForgeHarnessHistory.SKILL_VERSION, task.skillVersion());
    if (task.output() != null) {
      var artifact = new TreeMap<>(task.output().fields());
      artifact.put("sha256", task.latest().sha());
      report.put(AppForgeHarnessHistory.OUTPUT, artifact);
    }
    if (!approvedPlan.isEmpty()) report.put("approvedPlan", approvedPlan);
    report.put("input", input(source));
    if (!tools.isEmpty()) report.put("externalTools", tools);
    if (!nativeSigning.isEmpty()) report.put("nativeSigning", nativeSigning);
    if (!repair.isEmpty()) report.put("replanning", repair);
    byte[] bytes = BackupJson.write(report, LIMIT);
    boolean recovery = (task.latest().phase() == Phase.FAILED || task.latest().phase() == Phase.INTERRUPTED)
        && AppForgeHarnessJob.SOURCE.equals(source.get("packageName")) && approvedPlan.containsKey("sha256");
    int calls = 0, issues = 0;
    if (tools.get("phases") instanceof List<?> phases) for (Object value : phases) {
      var toolPhase = com.deepseekharness.app.util.AppForgeToolReceipt.object(value);
      if (!"captured".equals(toolPhase.get("status"))) issues++;
      if (toolPhase.get("executions") instanceof List<?> rows) for (Object item : rows) {
        var execution = com.deepseekharness.app.util.AppForgeToolReceipt.object(item);
        calls++;
        if (!"SUCCEEDED".equals(execution.get("outcome")) || execution.containsKey("warningCode")) issues++;
      }
    }
    String nativeState = nativeSigning.get("operation") instanceof Map<?, ?> operation && operation.get("state") instanceof String value
        ? value : nativeSigning.get("status") instanceof String value ? value : "unavailable";
    return new Report(bytes, AppForgeFixturePatch.digest(bytes), phase, stages.size(), installs.size(),
        task.inputSha(), recovery, tools.get("status") instanceof String status ? status : "unavailable", calls, issues, nativeState);
  }

  /** 扫描/模型阶段失败的子任务也保留父任务关系，不要求先生成或批准新计划。 */
  static Map<String, ?> repairLink(BackupFileSystem fs, File directory, AppForgeHarnessHistory.Task task) throws IOException {
    File file = fs.child(directory, AppForgeGeneralJob.REPLAN_LINK);
    if (fs.stat(file).type.equals("MISSING")) return Map.of();
    try {
      var fields = BackupJson.read(fs.small(file, 4096), 4096);
      if (!fields.keySet().equals(java.util.Set.of("task", "inputSha256", "repair"))
          || !task.id().toString().equals(fields.get("task")) || !task.inputSha().equals(fields.get("inputSha256"))
          || !(fields.get("repair") instanceof Map<?, ?> raw)) throw new IOException("APPFORGE_LOG_PLAN_MISMATCH");
      @SuppressWarnings("unchecked") var map = (Map<String, ?>) raw;
      var repair = com.deepseekharness.app.util.AppForgeBuildReplan.Context.read(map);
      verifyRepairParent(fs, directory, task, repair);
      return Map.of("status", "verified", "context", repair.fields());
    } catch (IOException invalid) { return Map.of("status", "unverified", "errorCode", "APPFORGE_LOG_REPLAN_UNVERIFIED"); }
  }

  private static void verifyRepairParent(BackupFileSystem fs, File directory, AppForgeHarnessHistory.Task task,
      com.deepseekharness.app.util.AppForgeBuildReplan.Context repair) throws IOException {
    if (task.id().equals(repair.previousTask())) throw new IOException("APPFORGE_LOG_PLAN_MISMATCH");
    var earlier = new AppForgeHarnessHistory(fs, directory.getParentFile()).read(repair.previousTask());
    File parent = fs.child(directory.getParentFile(), repair.previousTask().toString());
    byte[] parentPlan = fs.small(fs.child(parent, AppForgeHarnessJob.OUTPUT_DIR + "/" + AppForgeHarnessJob.APPROVED_PLAN),
        com.deepseekharness.app.util.AppForgeStructuredPlan.LIMIT);
    if (earlier == null || earlier.latest().phase() != Phase.FAILED || !task.inputSha().equals(earlier.inputSha())
        || !com.deepseekharness.app.util.AppForgeBuildReplan.FAILURE.equals(earlier.latest().code())
        || !repair.previousPlanSha().equals(AppForgeFixturePatch.digest(parentPlan))
        || !new String(fs.small(fs.child(parent, AppForgeHarnessJob.DECISION), 128), StandardCharsets.UTF_8).equals("APPROVED\n" + repair.previousPlanSha())
        || earlier.events().stream().noneMatch(event -> event.phase() == Phase.PLAN_READY && event.sha().equals(repair.previousPlanSha()))
        || earlier.events().stream().noneMatch(event -> event.phase() == Phase.APPROVED)) throw new IOException("APPFORGE_LOG_PLAN_MISMATCH");
  }

  static Map<String, ?> approvedPlan(BackupFileSystem fs, File taskDir,
      AppForgeHarnessHistory.Task task) {
    if (task.events().stream().noneMatch(event -> event.phase() == Phase.BUILDING || event.phase() == Phase.APPROVED)) return Map.of();
    try {
      File output = fs.child(taskDir, AppForgeHarnessJob.OUTPUT_DIR);
      if (fs.stat(output).type.equals("MISSING")) return Map.of();
      File planFile = fs.child(output, AppForgeHarnessJob.APPROVED_PLAN);
      if (fs.stat(planFile).type.equals("MISSING")) return Map.of();
      File decisionFile = fs.child(taskDir, AppForgeHarnessJob.DECISION);
      // 计划先落盘。构建在审批回执写入前中断时，不投影为已批准。
      if (task.latest().phase() != Phase.READY_TO_INSTALL && fs.stat(decisionFile).type.equals("MISSING"))
        return Map.of();
      boolean general = !fs.stat(fs.child(taskDir, AppForgeGeneralJob.STATE)).type.equals("MISSING");
      byte[] bytes = fs.small(planFile, general ? com.deepseekharness.app.util.AppForgeStructuredPlan.LIMIT : PLAN_LIMIT);
      String digest = AppForgeFixturePatch.digest(bytes);
      String decision = new String(fs.small(decisionFile, 128), StandardCharsets.UTF_8);
      if (general) return generalPlan(fs, taskDir, task, bytes, decision);
      var plan = BackupJson.read(bytes, PLAN_LIMIT);
      String target = BackupJson.string(plan, "targetPackage");
      String recipe = BackupJson.string(plan, "recipe");
      var change = AppForgeHarnessJob.Change.LABEL.recipe.equals(recipe)
          ? AppForgeHarnessJob.Change.LABEL : AppForgeHarnessJob.Change.AD;
      if (!("APPROVED\n" + digest).equals(decision)
          || task.events().stream().noneMatch(event -> event.phase().review()
              && digest.equals(event.sha()))
          || !task.inputSha().equals(plan.get("inputSha")) || !task.skill().equals(plan.get("skill"))
          || !AppForgeHarnessJob.SOURCE.equals(plan.get("sourcePackage"))
          || (task.output() != null && !task.output().packageName().equals(target))
          || (change == AppForgeHarnessJob.Change.LABEL && !change.skill.equals(task.skill()))
          || !change.matches(recipe, target, plan.get("resource"), plan.get("before"), plan.get("after")))
        throw new IOException("APPFORGE_LOG_PLAN_MISMATCH");
      var fields = new TreeMap<String, Object>(Map.of(
          "sha256", digest, "recipe", change.recipe,
          "sourcePackage", AppForgeHarnessJob.SOURCE, "targetPackage", target,
          "resource", change.resource, "before", change.before, "after", change.after));
      if (plan.containsKey("planner")) {
        // 只导出与审批摘要绑定的已知来源；不透传任意模型字段或原始回复。
        if (change != AppForgeHarnessJob.Change.AD || !MODEL_PLANNER.equals(plan.get("planner")))
          throw new IOException("APPFORGE_LOG_PLAN_MISMATCH");
        fields.put("planner", MODEL_PLANNER);
      }
      if (plan.containsKey("replanOf") || plan.containsKey("previousFailure")) {
        String previous = BackupJson.string(plan, "replanOf");
        if (change != AppForgeHarnessJob.Change.AD || !MODEL_PLANNER.equals(plan.get("planner"))
            || !previous.matches("[a-f0-9]{8}(?:-[a-f0-9]{4}){3}-[a-f0-9]{12}")
            || previous.equals(task.id().toString())
            || !AppForgeHarnessJob.BUILD_REBUILD_FAILED.equals(plan.get("previousFailure")))
          throw new IOException("APPFORGE_LOG_PLAN_MISMATCH");
        var earlier = new AppForgeHarnessHistory(fs, taskDir.getParentFile()).read(UUID.fromString(previous));
        if (earlier == null || !task.inputSha().equals(earlier.inputSha())
            || earlier.latest().phase() != Phase.FAILED
            || !AppForgeHarnessJob.BUILD_REBUILD_FAILED.equals(earlier.latest().code()))
          throw new IOException("APPFORGE_LOG_PLAN_MISMATCH");
        fields.put("replanOf", previous);
        fields.put("previousFailure", AppForgeHarnessJob.BUILD_REBUILD_FAILED);
      }
      return fields;
    } catch (IOException invalid) {
      // 计划证据不可读或失配时，仍可导出任务和安装回执。
      return Map.of("errorCode", "APPFORGE_LOG_PLAN_UNVERIFIED");
    }
  }

  private static Map<String, ?> generalPlan(BackupFileSystem fs, File directory,
      AppForgeHarnessHistory.Task task, byte[] bytes, String decision) throws IOException {
    var source = BackupJson.read(fs.small(fs.child(directory, "task.json"), 16 * 1024), 16 * 1024);
    var plan = com.deepseekharness.app.util.AppForgeStructuredPlan.read(bytes, source);
    if (!task.id().toString().equals(source.get("taskId")) || !task.inputSha().equals(plan.inputSha())
        || !("APPROVED\n" + plan.digest()).equals(decision)
        || !task.skill().equals(plan.provenance().skillName())
        || !task.skillVersion().equals(plan.provenance().fromRecipe()
            ? AppForgeHarnessHistory.archiveVersion(plan.provenance().archiveSha()) : AppForgeHarnessHistory.documentVersion(plan.skillSha()))
        || task.events().stream().noneMatch(event -> event.phase() == Phase.PLAN_READY && event.sha().equals(plan.digest()))
        || task.output() != null && !task.output().packageName().equals(plan.targetPackage()))
      throw new IOException("APPFORGE_LOG_PLAN_MISMATCH");
    var changes = new ArrayList<Map<String, Object>>();
    for (var change : plan.changes()) {
      Object before = sharedValue(change.before()), after = sharedValue(change.after()), subject = sharedValue(change.subject());
      var row = new TreeMap<String, Object>(Map.of("candidateId", change.candidateId(), "kind", change.kind(),
          "subject", subject, "before", before, "after", after));
      if (!before.equals(change.before()) || !after.equals(change.after()) || !subject.equals(change.subject())) row.put("valuesRedacted", true);
      changes.add(row);
    }
    var fields = new TreeMap<String, Object>(Map.of("sha256", plan.digest(), "recipe", com.deepseekharness.app.util.AppForgeStructuredPlan.RECIPE,
        "sourcePackage", plan.sourcePackage(), "targetPackage", plan.targetPackage(), "versionCode", plan.versionCode(),
        "planner", plan.provenance().planner(), "payloadSha256", plan.payloadSha(), "analysisSha256", plan.analysisSha(), "changes", changes,
        "replansUsed", plan.replansUsed()));
    if (plan.provenance().fromRecipe()) {
      fields.put("archiveSha256", plan.provenance().archiveSha()); fields.put("recipeSha256", plan.provenance().recipeSha());
    }
    if (plan.repair() != null) {
      var repair = plan.repair();
      verifyRepairParent(fs, directory, task, repair);
      fields.put("repair", repair.fields());
    }
    return fields;
  }

  private static Object sharedValue(Object value) {
    if (!(value instanceof String text)) return value;
    String result = com.deepseekharness.app.util.SensitiveData.redact(text);
    if (result.matches("(?s).*(?:https?://|file://|/(?:data|root|sdcard|storage|Users|home)/).*")) return "[redacted]";
    return result;
  }

  private static Map<String, ?> input(Map<String, ?> source) throws IOException {
    String packageName = BackupJson.string(source, "packageName");
    long version = BackupJson.number(source, "versionCode");
    if (!packageName.matches("[A-Za-z0-9_]+(?:\\.[A-Za-z0-9_]+)+") || version < 0
        || !(source.get("signerSha256") instanceof List<?> signers) || signers.isEmpty())
      throw new IOException("APPFORGE_TASK_METADATA");
    for (Object signer : signers)
      if (!(signer instanceof String sha) || !sha.matches("[a-f0-9]{64}"))
        throw new IOException("APPFORGE_TASK_METADATA");
    var fields = new TreeMap<String, Object>(Map.of(
        "packageName", packageName, "versionCode", version, "signerSha256", signers));
    Object origin = source.get("origin");
    if (AppForgeApkStore.INSTALLED.equals(origin) || AppForgeApkStore.IMPORTED.equals(origin))
      fields.put("origin", origin);
    else if (origin != null) throw new IOException("APPFORGE_TASK_METADATA");
    if (source.containsKey(AppForgeApkStore.NATIVE_LIBRARY_ABIS)) {
      if (!(source.get(AppForgeApkStore.NATIVE_LIBRARY_ABIS) instanceof List<?> abis))
        throw new IOException("APPFORGE_TASK_METADATA");
      for (Object value : abis)
        if (!(value instanceof String abi) || !AppForgeApkStore.validAbiName(abi))
          throw new IOException("APPFORGE_TASK_METADATA");
      fields.put(AppForgeApkStore.NATIVE_LIBRARY_ABIS, List.copyOf(abis));
    }
    return fields;
  }

  private static Map<String, ?> ordered(Map<String, ?> fields) {
    // 预览和系统文件选择器可能跨进程，序列化顺序必须稳定。
    return new TreeMap<>(fields);
  }
}
