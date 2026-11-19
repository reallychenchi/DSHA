package com.deepseekharness.app.appforge;

import android.app.Activity;
import android.content.Context;
import android.content.Intent;
import androidx.annotation.RequiresApi;
import com.deepseekharness.app.backup.AndroidBackupFileSystem;
import com.deepseekharness.app.backup.BackupFileSystem;
import com.deepseekharness.app.backup.BackupJson;
import java.io.File;
import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Comparator;
import java.util.List;
import java.util.Map;
import java.util.TreeSet;
import java.util.UUID;
import java.util.regex.Pattern;

/** 每次系统安装请求独立保存，回执与实际 APK 摘要绑定。 */
@RequiresApi(30)
public final class AppForgeHarnessInstall {
  private static final int LIMIT = 4096;
  private static final String PREFIX = "harness-install-";
  private static final Pattern NAME = Pattern.compile(PREFIX
      + "([a-f0-9]{8}(?:-[a-f0-9]{4}){3}-[a-f0-9]{12})\\.json(?:\\.previous)?");
  private static final Object LOCK = new Object();
  private static UUID liveAttempt;
  private final AppForgeHarnessJob job;
  private final Context context;

  public enum Outcome { PENDING, INSTALLED, CANCELLED, FAILED, UNCONFIRMED }
  public enum RuntimeResult { START_FAILED, STARTED, EFFECT_PASSED, EFFECT_FAILED }
  public record RuntimeCheck(RuntimeResult result, long recordedAt) {}
  public record Receipt(UUID task, UUID attempt, String cache, String expected, String before,
      String observed, Outcome outcome, long started, long finished, String systemResult,
      long beforeUpdated, long observedUpdated, String targetPackage, RuntimeCheck runtimeCheck,
      Integer installerStatus) {
    public Receipt(UUID task, UUID attempt, String cache, String expected, String before,
        String observed, Outcome outcome, long started, long finished, String systemResult,
        long beforeUpdated, long observedUpdated, String targetPackage) {
      this(task, attempt, cache, expected, before, observed, outcome, started, finished,
          systemResult, beforeUpdated, observedUpdated, targetPackage, null, null);
    }

    public Receipt(UUID task, UUID attempt, String cache, String expected, String before,
        String observed, Outcome outcome, long started, long finished, String systemResult,
        long beforeUpdated, long observedUpdated, String targetPackage, RuntimeCheck runtimeCheck) {
      this(task, attempt, cache, expected, before, observed, outcome, started, finished,
          systemResult, beforeUpdated, observedUpdated, targetPackage, runtimeCheck, null);
    }
  }

  public AppForgeHarnessInstall(Context context) {
    this.context = context.getApplicationContext();
    job = new AppForgeHarnessJob(this.context);
  }

  public Receipt prepare(UUID task) throws Exception {
    synchronized (LOCK) {
      if (liveAttempt != null) throw new IOException("APPFORGE_INSTALL_PENDING");
      var store = store(task);
      for (Receipt prior : store.list(task)) {
        if (prior.outcome() == Outcome.PENDING) throw new IOException("APPFORGE_INSTALL_PENDING");
      }
      var artifact = job.signedArtifact(task);
      var before = job.installedArtifact(artifact.targetPackage());
      Path staged = job.stageInstall(artifact);
      var receipt = new Receipt(task, UUID.randomUUID(), staged.getFileName().toString(),
          artifact.sha(), before.sha(), "", Outcome.PENDING, System.currentTimeMillis(), 0, "",
          before.updatedAt(), 0, artifact.targetPackage());
      try {
        store.write(receipt);
      } catch (Exception failure) {
        try {
          Files.deleteIfExists(staged);
        } catch (IOException cleanup) {
          failure.addSuppressed(cleanup);
        }
        throw failure;
      }
      liveAttempt = receipt.attempt();
      return receipt;
    }
  }

  public void checkInstall(UUID task) throws Exception {
    synchronized (LOCK) {
      if (liveAttempt != null) throw new IOException("APPFORGE_INSTALL_PENDING");
      job.checkInstall(task);
    }
  }

  public Receipt read(UUID task, UUID attempt) throws IOException {
    synchronized (LOCK) {
      return store(task).read(task, attempt);
    }
  }

  public String targetPackage(UUID task) throws IOException {
    return job.signedArtifact(task).targetPackage();
  }

  public List<Receipt> list(UUID task) throws IOException {
    synchronized (LOCK) {
      return store(task).list(task);
    }
  }

  public Receipt currentForRuntime(UUID task) throws IOException {
    synchronized (LOCK) {
      if (liveAttempt != null) return null;
      var receipts = store(task).list(task);
      if (receipts.stream().anyMatch(receipt -> receipt.outcome() == Outcome.PENDING)) return null;
      for (int i = receipts.size() - 1; i >= 0; i--) {
        var receipt = receipts.get(i);
        if (receipt.outcome() != Outcome.INSTALLED) continue;
        var installed = job.installedArtifact(receipt.targetPackage());
        return matchesInstallation(receipt, installed.sha(), installed.updatedAt()) ? receipt : null;
      }
      return null;
    }
  }

  static boolean matchesInstallation(Receipt receipt, String sha, long updatedAt) {
    return receipt.outcome() == Outcome.INSTALLED && receipt.observedUpdated() > 0
        && receipt.expected().equals(sha) && receipt.observedUpdated() == updatedAt;
  }

  public Intent runtimeLaunchIntent(UUID task, UUID attempt) throws IOException {
    var receipt = requireCurrentForRuntime(task, attempt);
    Intent intent = context.getPackageManager().getLaunchIntentForPackage(receipt.targetPackage());
    if (intent == null) throw new IOException("APPFORGE_RUNTIME_LAUNCH_UNAVAILABLE");
    return intent;
  }

  public void recordRuntimeCheck(UUID task, UUID attempt, RuntimeResult result) throws IOException {
    synchronized (LOCK) {
      var receipt = requireCurrentForRuntime(task, attempt);
      var check = new RuntimeCheck(result, System.currentTimeMillis());
      store(task).write(new Receipt(task, attempt, receipt.cache(), receipt.expected(), receipt.before(),
          receipt.observed(), receipt.outcome(), receipt.started(), receipt.finished(), receipt.systemResult(),
          receipt.beforeUpdated(), receipt.observedUpdated(), receipt.targetPackage(), check));
    }
  }

  private Receipt requireCurrentForRuntime(UUID task, UUID attempt) throws IOException {
    var receipt = currentForRuntime(task);
    if (receipt == null || !receipt.attempt().equals(attempt))
      throw new IOException("APPFORGE_RUNTIME_INSTALL_CHANGED");
    return receipt;
  }

  public Receipt finish(UUID task, UUID attempt, Integer result, Integer installerStatus) throws IOException {
    synchronized (LOCK) {
      try {
        return complete(task, attempt, result, installerStatus, false);
      } finally {
        if (attempt.equals(liveAttempt)) liveAttempt = null;
      }
    }
  }

  /** 调用者已确认系统安装页关闭。只读取当前安装状态，避免重放请求。 */
  public Receipt reconcile(UUID task, UUID attempt) throws IOException {
    synchronized (LOCK) {
      if (liveAttempt != null) throw new IOException("APPFORGE_INSTALL_PENDING");
      return complete(task, attempt, null, null, true);
    }
  }

  private Receipt complete(UUID task, UUID attempt, Integer result, Integer installerStatus,
      boolean reconcile) throws IOException {
    var store = store(task);
    var pending = store.read(task, attempt);
    if (pending == null) throw new IOException("APPFORGE_INSTALL_RECEIPT_MISSING");
    if (pending.outcome() != Outcome.PENDING) return pending;
    var observed = job.installedArtifact(pending.targetPackage());
    var receipt = resolve(pending, observed.sha(), observed.updatedAt(), result, installerStatus,
        reconcile, System.currentTimeMillis());
    store.write(receipt);
    return receipt;
  }

  static Receipt resolve(Receipt pending, String observed, long updatedAt, Integer result,
      Integer installerStatus, boolean reconcile, long finishedAt) {
    Outcome resolved = reconcile ? recoveredOutcome(pending, observed, updatedAt)
        : result == null ? Outcome.FAILED : outcome(pending, observed, updatedAt, result);
    Integer status = resolved == Outcome.FAILED && result != null && result == Activity.RESULT_FIRST_USER
        && installerStatus != null && installerStatus < 0 ? installerStatus : null;
    return new Receipt(pending.task(), pending.attempt(), pending.cache(), pending.expected(), pending.before(),
        observed, resolved, pending.started(), finishedAt, result == null ? "" : result.toString(),
        pending.beforeUpdated(), updatedAt, pending.targetPackage(), null, status);
  }

  static Outcome recoveredOutcome(Receipt pending, String observed, long updated) {
    return pending.expected().equals(observed) && updated >= pending.started()
        && installedChanged(pending, observed, updated)
        ? Outcome.INSTALLED : Outcome.UNCONFIRMED;
  }

  static Outcome outcome(Receipt pending, String observed, long updated, int result) {
    boolean changed = installedChanged(pending, observed, updated);
    if (pending.expected().equals(observed) && (result == Activity.RESULT_OK || changed))
      return Outcome.INSTALLED;
    if (result == Activity.RESULT_CANCELED && !changed) return Outcome.CANCELLED;
    return result == Activity.RESULT_FIRST_USER ? Outcome.FAILED : Outcome.UNCONFIRMED;
  }

  private static boolean installedChanged(Receipt pending, String observed, long updated) {
    return !observed.equals(pending.before()) || (pending.beforeUpdated() > 0 && updated > pending.beforeUpdated());
  }

  public Path staged(Receipt receipt) {
    return context.getCacheDir().toPath().resolve("appforge-install").resolve(receipt.cache());
  }

  private Store store(UUID task) throws IOException {
    var fs = new AndroidBackupFileSystem();
    File dir = fs.child(context.getNoBackupFilesDir().getCanonicalFile(), "appforge/tasks/" + task);
    return new Store(fs, dir);
  }

  static final class Store {
    private final BackupFileSystem fs;
    private final File dir;

    Store(BackupFileSystem fs, File dir) {
      this.fs = fs;
      this.dir = dir;
    }

    List<Receipt> list(UUID task) throws IOException {
      var ids = new TreeSet<UUID>();
      for (String name : fs.list(dir)) {
        var match = NAME.matcher(name);
        if (match.matches()) ids.add(UUID.fromString(match.group(1)));
      }
      var records = new java.util.ArrayList<Receipt>();
      for (UUID id : ids) records.add(read(task, id));
      records.sort(Comparator.comparingLong(Receipt::started));
      return List.copyOf(records);
    }

    Receipt read(UUID task, UUID id) throws IOException {
      String name = PREFIX + id + ".json";
      File file = fs.child(dir, name);
      if (fs.stat(file).type.equals("MISSING")) file = fs.child(dir, name + ".previous");
      if (fs.stat(file).type.equals("MISSING")) return null;
      var json = BackupJson.read(fs.small(file, LIMIT), LIMIT);
      try {
        var receipt = new Receipt(task, id, BackupJson.string(json, "cache"),
            BackupJson.string(json, "expected"), BackupJson.string(json, "before"),
            BackupJson.string(json, "observed"), Outcome.valueOf(BackupJson.string(json, "outcome")),
            BackupJson.number(json, "started"), BackupJson.number(json, "finished"),
            json.containsKey("systemResult") ? BackupJson.string(json, "systemResult") : "",
            json.containsKey("beforeUpdated") ? BackupJson.number(json, "beforeUpdated") : 0,
            json.containsKey("observedUpdated") ? BackupJson.number(json, "observedUpdated") : 0,
            json.containsKey("targetPackage") ? BackupJson.string(json, "targetPackage")
                : AppForgeHarnessJob.LEGACY_TARGET,
            json.containsKey("runtimeResult") || json.containsKey("runtimeTime")
                ? new RuntimeCheck(RuntimeResult.valueOf(BackupJson.string(json, "runtimeResult")),
                    BackupJson.number(json, "runtimeTime")) : null,
            json.containsKey("installerStatus") ? Math.toIntExact(BackupJson.number(json, "installerStatus")) : null);
        if (task.toString().equals(json.get("task")) && id.toString().equals(json.get("attempt"))
            && valid(receipt)) return receipt;
      } catch (IllegalArgumentException | ArithmeticException invalid) {
        throw new IOException("APPFORGE_INSTALL_RECEIPT", invalid);
      }
      throw new IOException("APPFORGE_INSTALL_RECEIPT");
    }

    void write(Receipt receipt) throws IOException {
      if (!valid(receipt)) throw new IOException("APPFORGE_INSTALL_RECEIPT");
      var fields = new java.util.HashMap<String, Object>(Map.ofEntries(
          Map.entry("task", receipt.task().toString()), Map.entry("attempt", receipt.attempt().toString()),
          Map.entry("cache", receipt.cache()), Map.entry("expected", receipt.expected()),
          Map.entry("before", receipt.before()), Map.entry("observed", receipt.observed()),
          Map.entry("outcome", receipt.outcome().name()), Map.entry("started", receipt.started()),
          Map.entry("finished", receipt.finished()), Map.entry("systemResult", receipt.systemResult()),
          Map.entry("beforeUpdated", receipt.beforeUpdated()), Map.entry("observedUpdated", receipt.observedUpdated()),
          Map.entry("targetPackage", receipt.targetPackage())));
      if (receipt.runtimeCheck() != null) {
        fields.put("runtimeResult", receipt.runtimeCheck().result().name());
        fields.put("runtimeTime", receipt.runtimeCheck().recordedAt());
      }
      if (receipt.installerStatus() != null) fields.put("installerStatus", receipt.installerStatus());
      fs.atomic(dir, PREFIX + receipt.attempt() + ".json", BackupJson.write(fields, LIMIT));
    }

    private boolean valid(Receipt receipt) throws IOException {
      return validTarget(receipt)
          && receipt.cache().matches("harness-[0-9]+\\.apk") && receipt.expected().matches("[a-f0-9]{64}")
          && digestOrEmpty(receipt.before()) && digestOrEmpty(receipt.observed())
          && (receipt.outcome() != Outcome.INSTALLED || receipt.expected().equals(receipt.observed()))
          && (receipt.runtimeCheck() == null || (receipt.outcome() == Outcome.INSTALLED
              && receipt.observedUpdated() > 0 && receipt.runtimeCheck().result() != null
              && receipt.runtimeCheck().recordedAt() > 0))
          && (receipt.systemResult().isEmpty() || receipt.systemResult().matches("-?[0-9]{1,10}"))
          && (receipt.installerStatus() == null || (receipt.outcome() == Outcome.FAILED
              && Integer.toString(Activity.RESULT_FIRST_USER).equals(receipt.systemResult())
              && receipt.installerStatus() < 0))
          && ((receipt.outcome() == Outcome.PENDING) == (receipt.finished() == 0));
    }

    private boolean validTarget(Receipt receipt) throws IOException {
      var state = fs.stat(fs.child(dir, AppForgeGeneralJob.STATE));
      if (state.type.equals("MISSING")) return AppForgeHarnessJob.supportedTarget(receipt.targetPackage());
      // 通用回执必须绑定本任务已完成签名的包名与字节摘要，不能只按包名后缀放行。
      if (!state.type.equals("FILE") || !dir.getName().equals(receipt.task().toString())
          || !com.deepseekharness.app.util.AppForgePackageIdentity.valid(receipt.targetPackage())
          || !receipt.targetPackage().endsWith(com.deepseekharness.app.util.AppForgePackageIdentity.SUFFIX)) return false;
      var signed = new AppForgeHarnessHistory(fs, dir.getParentFile()).read(receipt.task());
      return signed != null && signed.latest().phase() == AppForgeHarnessHistory.Phase.READY_TO_INSTALL
          && signed.output() != null && signed.output().packageName().equals(receipt.targetPackage())
          && signed.latest().sha().equals(receipt.expected());
    }

    private static boolean digestOrEmpty(String value) {
      return value.isEmpty() || value.matches("[a-f0-9]{64}");
    }
  }
}
