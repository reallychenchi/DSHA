package com.deepseekharness.app.appforge;

import android.app.PendingIntent;
import android.content.Context;
import android.content.Intent;
import android.content.pm.PackageInstaller;
import android.content.pm.PackageManager;
import android.net.Uri;
import android.os.Build;
import androidx.annotation.RequiresApi;
import com.deepseekharness.app.backup.AndroidBackupFileSystem;
import com.deepseekharness.app.backup.BackupJson;
import com.deepseekharness.app.core.AppForgeAccess;
import com.deepseekharness.app.core.DiagnosticLog;
import com.deepseekharness.app.util.AppForgeApkSetCompatibility;
import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.Paths;
import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.Map;
import java.util.UUID;

/** 将已选且验签的 APK 组合交给 Android 安装器。 */
@RequiresApi(30)
public final class AppForgeApkSetInstaller {
  static final String CALLBACK = "com.deepseekharness.app.APPFORGE_APKSET_CALLBACK";
  private static final String RECEIPT = "appforge-apk-set-install.json";
  private static final int LIMIT = 8192;
  private static final int WAITING = Integer.MIN_VALUE;
  private static final int ABANDONED = WAITING + 1;
  private static final int OBSERVED = WAITING + 2;
  private static final int UNKNOWN = WAITING + 3;
  private static final Object LOCK = new Object();
  private static Confirmation confirmation;
  private final Context context;
  private final PackageInstaller installer;

  public record Preview(AppForgeApkSetInspector.Identity identity, String archiveSha) {}
  public enum Outcome { WAITING, PENDING, INSTALLED, CANCELLED, FAILED, UNCONFIRMED }
  public record State(String packageName, Outcome outcome, Integer systemStatus, boolean canConfirm) {}
  record Receipt(int session, String callback, String target, List<String> members, int status) {
    boolean active() { return status == WAITING || status == PackageInstaller.STATUS_PENDING_USER_ACTION; }
  }
  private record Confirmation(String callback, Intent intent) {}

  public AppForgeApkSetInstaller(Context context) {
    this.context = context.getApplicationContext();
    installer = this.context.getPackageManager().getPackageInstaller();
  }

  public Preview preview(Uri uri) throws IOException {
    requireAccess();
    Path archive = Files.createTempFile(context.getCacheDir().toPath(), "appforge-set-", ".zip");
    try {
      var cancellation = new AppForgeHarnessJob.Cancellation();
      var copy = AppForgeApkStore.copyDocument(context, uri, archive, AppForgeHarnessJob.MAX_APK_BYTES, cancellation);
      return new Preview(inspect(archive, cancellation, (file, member) -> {}), copy.sha());
    } finally {
      Files.deleteIfExists(archive);
    }
  }

  public void submit(Uri uri, Preview preview) throws IOException {
    requireInstallAccess();
    synchronized (LOCK) {
      var prior = read();
      if (prior != null && prior.active()) throw new IOException("APPFORGE_APKSET_INSTALL_PENDING");
      String target = preview.identity().packageName();
      requireAbsent(target);
      Path archive = Files.createTempFile(context.getCacheDir().toPath(), "appforge-set-", ".zip");
      try {
        var cancellation = new AppForgeHarnessJob.Cancellation();
        var copy = AppForgeApkStore.copyDocument(context, uri, archive, AppForgeHarnessJob.MAX_APK_BYTES, cancellation);
        if (!preview.archiveSha().equals(copy.sha())) throw new IOException("APPFORGE_APKSET_CHANGED");
        submitSession(archive, preview, cancellation);
      } finally {
        Files.deleteIfExists(archive);
      }
    }
  }

  private void submitSession(Path archive, Preview preview, AppForgeHarnessJob.Cancellation cancellation)
      throws IOException {
    String target = preview.identity().packageName();
    var params = new PackageInstaller.SessionParams(PackageInstaller.SessionParams.MODE_FULL_INSTALL);
    params.setAppPackageName(target);
    if (Build.VERSION.SDK_INT >= 31)
      params.setRequireUserAction(PackageInstaller.SessionParams.USER_ACTION_REQUIRED);
    int id = installer.createSession(params);
    boolean submitted = false;
    Receipt receipt = null;
    try (var session = installer.openSession(id)) {
      var digests = new ArrayList<String>();
      var identity = inspect(archive, cancellation, (file, member) -> {
        String name = member.split().isEmpty() ? "base.apk" : "split-" + digests.size() + ".apk";
        try (var output = session.openWrite(name, 0, Files.size(file))) {
          Files.copy(file, output);
          session.fsync(output);
        }
        digests.add(AppForgeApkStore.hash(file));
      });
      if (!preview.identity().equals(identity)) throw new IOException("APPFORGE_APKSET_CHANGED");
      requireInstallAccess();
      requireAbsent(target);
      Collections.sort(digests);
      String callback = "appforge-set://install/" + UUID.randomUUID();
      Intent result = new Intent(context, AppForgeApkSetInstallReceiver.class).setAction(CALLBACK)
          .setData(Uri.parse(callback));
      int flags = Build.VERSION.SDK_INT >= 31 ? PendingIntent.FLAG_MUTABLE : 0;
      var pending = PendingIntent.getBroadcast(context, id, result, flags);
      receipt = new Receipt(id, callback, target, List.copyOf(digests), WAITING);
      write(receipt);
      session.commit(pending.getIntentSender());
      submitted = true;
      audit("APPFORGE_APKSET_SUBMITTED");
    } catch (IOException | RuntimeException failure) {
      if (!submitted) {
        try {
          if (installer.getSessionInfo(id) != null) installer.abandonSession(id);
          if (receipt != null) recordStatus(receipt, UNKNOWN);
        } catch (IOException | RuntimeException cleanup) {
          failure.addSuppressed(cleanup);
        }
      }
      throw failure;
    }
  }

  private static AppForgeApkSetInspector.Identity inspect(Path archive,
      AppForgeHarnessJob.Cancellation cancellation, AppForgeApkSetInspector.MemberVisitor visitor) throws IOException {
    var set = AppForgeApkStore.inspectDocumentArchive(archive);
    if (set == null) throw new IOException("APPFORGE_APKSET_EXPECTED");
    var result = AppForgeApkSetInspector.inspect(archive, set, Build.VERSION.SDK_INT, cancellation, visitor);
    if (result.identity() == null) throw new IOException(result.errorCode());
    return result.identity();
  }

  void receive(Intent intent) throws IOException {
    if (!CALLBACK.equals(intent.getAction())) return;
    synchronized (LOCK) {
      var receipt = read();
      if (receipt == null || !receipt.active() || !receipt.callback().equals(intent.getDataString())
          || receipt.session() != intent.getIntExtra(PackageInstaller.EXTRA_SESSION_ID, -1)) return;
      int status = intent.getIntExtra(PackageInstaller.EXTRA_STATUS, WAITING);
      if (status < PackageInstaller.STATUS_PENDING_USER_ACTION) return;
      if (status == PackageInstaller.STATUS_PENDING_USER_ACTION) {
        Object requested = intent.getParcelableExtra(Intent.EXTRA_INTENT);
        if (requested instanceof Intent action) confirmation = new Confirmation(receipt.callback(), action);
      } else {
        confirmation = null;
      }
      recordStatus(receipt, status);
    }
  }

  public Intent takeConfirmation() throws IOException {
    requireInstallAccess();
    synchronized (LOCK) {
      var receipt = read();
      if (receipt == null || receipt.status() != PackageInstaller.STATUS_PENDING_USER_ACTION
          || confirmation == null || !receipt.callback().equals(confirmation.callback()))
        throw new IOException("APPFORGE_APKSET_CONFIRM_UNAVAILABLE");
      requireAbsent(receipt.target());
      var action = confirmation.intent();
      confirmation = null;
      return action;
    }
  }

  public void abandon() throws IOException {
    synchronized (LOCK) {
      var receipt = read();
      if (receipt == null || !receipt.active()) return;
      if (installer.getSessionInfo(receipt.session()) != null) installer.abandonSession(receipt.session());
      var installed = installedMembers(receipt.target());
      int status = installed.isEmpty() ? ABANDONED : installed.equals(receipt.members()) ? OBSERVED : UNKNOWN;
      confirmation = null;
      recordStatus(receipt, status);
    }
  }

  public State state() throws IOException {
    synchronized (LOCK) {
      var receipt = read();
      if (receipt == null) return null;
      int status = receipt.status();
      Outcome outcome = switch (status) {
        case WAITING -> Outcome.WAITING;
        case PackageInstaller.STATUS_PENDING_USER_ACTION -> Outcome.PENDING;
        case ABANDONED -> Outcome.CANCELLED;
        case UNKNOWN -> Outcome.UNCONFIRMED;
        case OBSERVED, PackageInstaller.STATUS_SUCCESS -> installedMembers(receipt.target()).equals(receipt.members())
            ? Outcome.INSTALLED : Outcome.UNCONFIRMED;
        case PackageInstaller.STATUS_FAILURE_ABORTED -> installedMembers(receipt.target()).isEmpty()
            ? Outcome.CANCELLED : Outcome.UNCONFIRMED;
        default -> Outcome.FAILED;
      };
      boolean ready = outcome == Outcome.PENDING && confirmation != null
          && receipt.callback().equals(confirmation.callback());
      return new State(receipt.target(), outcome, status <= UNKNOWN ? null : status, ready);
    }
  }

  private List<String> installedMembers(String target) throws IOException {
    try {
      var pm = context.getPackageManager();
      var before = pm.getPackageInfo(target, 0);
      var app = before.applicationInfo;
      if (app == null || app.sourceDir == null || (app.splitSourceDirs != null && app.splitSourceDirs.length >= 64))
        throw new IOException("APPFORGE_APKSET_INSTALLED_UNVERIFIED");
      var digests = new ArrayList<String>();
      digests.add(installedSha(app.sourceDir));
      if (app.splitSourceDirs != null) {
        for (String split : app.splitSourceDirs) digests.add(installedSha(split));
      }
      var after = pm.getPackageInfo(target, 0);
      if (after.applicationInfo == null || before.lastUpdateTime != after.lastUpdateTime
          || !app.sourceDir.equals(after.applicationInfo.sourceDir)
          || !java.util.Arrays.equals(app.splitSourceDirs, after.applicationInfo.splitSourceDirs))
        throw new IOException("APPFORGE_INSTALL_PACKAGE_CHANGED");
      Collections.sort(digests);
      return digests;
    } catch (PackageManager.NameNotFoundException absent) {
      return List.of();
    }
  }

  private static String installedSha(String name) throws IOException {
    Path path = Paths.get(name);
    if (!Files.isRegularFile(path, java.nio.file.LinkOption.NOFOLLOW_LINKS)
        || Files.size(path) > AppForgeHarnessJob.MAX_APK_BYTES)
      throw new IOException("APPFORGE_APKSET_INSTALLED_UNVERIFIED");
    return AppForgeApkStore.hash(path);
  }

  private void requireAbsent(String target) throws IOException {
    try {
      context.getPackageManager().getPackageInfo(target, 0);
      throw new IOException("APPFORGE_APKSET_TARGET_PRESENT");
    } catch (PackageManager.NameNotFoundException absent) {
      // 只为设备上不存在的包创建会话。
    }
  }

  private void requireInstallAccess() throws IOException {
    requireAccess();
    if (installationLimit() != AppForgeApkSetCompatibility.Limit.NONE)
      throw new IOException("APPFORGE_APKSET_INSTALLER_UNSUPPORTED");
    if (!context.getPackageManager().canRequestPackageInstalls())
      throw new IOException("APPFORGE_APKSET_SOURCE_PERMISSION");
    if (context.checkSelfPermission("android.permission.INSTALL_PACKAGES") == PackageManager.PERMISSION_GRANTED)
      throw new IOException("APPFORGE_APKSET_PRIVILEGED_INSTALL");
  }

  public AppForgeApkSetCompatibility.Limit installationLimit() {
    var pm = context.getPackageManager();
    var frontend = new Intent(AppForgeApkSetCompatibility.CONFIRM_INSTALL).resolveActivity(pm);
    return AppForgeApkSetCompatibility.limit(Build.VERSION.SDK_INT,
        frontend == null ? "" : frontend.getPackageName(),
        installerVersion(AppForgeApkSetCompatibility.COLOROS_INSTALLER),
        installerVersion(AppForgeApkSetCompatibility.MIUI_INSTALLER));
  }

  private long installerVersion(String name) {
    try { return context.getPackageManager().getPackageInfo(name, 0).getLongVersionCode(); }
    catch (PackageManager.NameNotFoundException absent) { return -1; }
  }

  private static void requireAccess() throws IOException {
    if (!AppForgeAccess.enabled() || !AppForgeAccess.allowsWorkbench())
      throw new IOException("APPFORGE_HARNESS_FULL_ACCESS_REQUIRED");
  }

  private Receipt read() throws IOException {
    var fs = new AndroidBackupFileSystem();
    var dir = context.getNoBackupFilesDir().getCanonicalFile();
    var file = fs.child(dir, RECEIPT);
    if (fs.stat(file).type.equals("MISSING")) file = fs.child(dir, RECEIPT + ".previous");
    if (fs.stat(file).type.equals("MISSING")) return null;
    var fields = BackupJson.read(fs.small(file, LIMIT), LIMIT);
    return decode(fields);
  }

  static Receipt decode(Map<String, Object> fields) throws IOException {
    long session = BackupJson.number(fields, "session"), status = BackupJson.number(fields, "status");
    String callback = BackupJson.string(fields, "callback"), target = BackupJson.string(fields, "target");
    if (session < 0 || session > Integer.MAX_VALUE || status < WAITING || status > Integer.MAX_VALUE
        || (status < PackageInstaller.STATUS_PENDING_USER_ACTION && status > UNKNOWN)
        || !callback.matches("appforge-set://install/[a-f0-9]{8}(?:-[a-f0-9]{4}){3}-[a-f0-9]{12}")
        || !target.matches("[A-Za-z][A-Za-z0-9_]*(?:\\.[A-Za-z][A-Za-z0-9_]*)+"))
      throw new IOException("APPFORGE_APKSET_INSTALL_RECEIPT");
    var members = new ArrayList<String>();
    if (!(fields.get("members") instanceof List<?> stored) || stored.size() < 2 || stored.size() > 64)
      throw new IOException("APPFORGE_APKSET_INSTALL_RECEIPT");
    for (Object item : stored) {
      if (!(item instanceof String sha) || !sha.matches("[a-f0-9]{64}"))
        throw new IOException("APPFORGE_APKSET_INSTALL_RECEIPT");
      members.add(sha);
    }
    if (!members.equals(members.stream().sorted().collect(java.util.stream.Collectors.toList())))
      throw new IOException("APPFORGE_APKSET_INSTALL_RECEIPT");
    return new Receipt((int) session, callback, target, List.copyOf(members), (int) status);
  }

  private void write(Receipt receipt) throws IOException {
    var fs = new AndroidBackupFileSystem();
    fs.atomic(context.getNoBackupFilesDir().getCanonicalFile(), RECEIPT, BackupJson.write(Map.of(
        "session", receipt.session(), "callback", receipt.callback(), "target", receipt.target(),
        "members", receipt.members(), "status", receipt.status()), LIMIT));
  }

  private void recordStatus(Receipt receipt, int status) throws IOException {
    write(new Receipt(receipt.session(), receipt.callback(), receipt.target(), receipt.members(), status));
    if (receipt.status() != status) audit(statusEvent(status));
  }

  static String statusEvent(int status) {
    return switch (status) {
      case PackageInstaller.STATUS_PENDING_USER_ACTION -> "APPFORGE_APKSET_CONFIRMATION_REQUIRED";
      case PackageInstaller.STATUS_SUCCESS -> "APPFORGE_APKSET_SYSTEM_SUCCESS_REPORTED";
      case PackageInstaller.STATUS_FAILURE_ABORTED -> "APPFORGE_APKSET_SYSTEM_ABORT_REPORTED";
      case ABANDONED -> "APPFORGE_APKSET_SESSION_ABANDONED";
      case OBSERVED -> "APPFORGE_APKSET_INSTALLED_MEMBERS_VERIFIED";
      case UNKNOWN -> "APPFORGE_APKSET_RESULT_UNCONFIRMED";
      default -> "APPFORGE_APKSET_SYSTEM_FAILURE_REPORTED";
    };
  }

  private void audit(String code) {
    DiagnosticLog.record(context, code, "");
  }
}
