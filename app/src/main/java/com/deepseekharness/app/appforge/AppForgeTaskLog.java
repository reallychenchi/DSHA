package com.deepseekharness.app.appforge;

import android.content.Context;
import androidx.annotation.RequiresApi;
import com.deepseekharness.app.backup.BackupJson;
import com.deepseekharness.app.util.AppForgeFixturePatch;
import java.io.IOException;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.TreeMap;
import java.util.UUID;

/** 按字段重建分享报告，原始诊断、工具输出和私有路径不进入导出。 */
@RequiresApi(30)
public final class AppForgeTaskLog {
  private static final int LIMIT = 1024 * 1024;
  private final AppForgeHarnessJob job;
  private final AppForgeHarnessInstall install;
  private final Path tasks;

  public AppForgeTaskLog(Context context) {
    job = new AppForgeHarnessJob(context);
    install = new AppForgeHarnessInstall(context);
    tasks = AppForgeApkStore.taskDirectory(context);
  }

  public record Report(byte[] bytes, String sha, String phase, int stages, int attempts) {}

  public Report read(UUID task) throws IOException {
    var history = job.readHistory(task);
    var attempts = history.latest().phase() == AppForgeHarnessHistory.Phase.READY_TO_INSTALL
        ? install.list(task) : List.<AppForgeHarnessInstall.Receipt>of();
    var source = AppForgeApkStore.boundMetadata(tasks.resolve(task.toString()), task, history.inputSha());
    return encode(history, attempts, source);
  }

  static Report encode(AppForgeHarnessHistory.Task task,
      List<AppForgeHarnessInstall.Receipt> attempts, Map<String, ?> source) throws IOException {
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
    report.put("input", input(source));
    byte[] bytes = BackupJson.write(report, LIMIT);
    return new Report(bytes, AppForgeFixturePatch.digest(bytes), phase, stages.size(), installs.size());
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
    return fields;
  }

  private static Map<String, ?> ordered(Map<String, ?> fields) {
    // 预览和系统文件选择器可能跨进程，序列化顺序必须稳定。
    return new TreeMap<>(fields);
  }
}
