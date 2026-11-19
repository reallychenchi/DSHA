package com.deepseekharness.app.appforge;

import android.content.Context;
import android.content.pm.PackageManager;
import androidx.annotation.RequiresApi;
import com.deepseekharness.app.backup.BackupFileSystem;
import com.deepseekharness.app.util.AppForgeFixturePatch;
import java.io.File;
import java.io.IOException;
import java.util.List;
import java.util.Set;
import java.util.TreeSet;
import java.util.UUID;

/** 恢复前只核对旧固定目标与本机已签名任务的输出，不扫描包名后缀猜测归属。 */
@RequiresApi(30)
final class AppForgeSigningCompatibility {
  private static final String RECORDS_INVALID = AppForgeSigningIdentity.TASK_RECORDS_INVALID;
  private static final List<String> FIXED = List.of(AppForgeHarnessJob.LEGACY_TARGET, AppForgeHarnessJob.STANDARD_TARGET,
      AppForgeHarnessJob.LABEL_TARGET, AppForgeFixturePatch.INSTALL_PACKAGE);
  private final Context context;
  private final BackupFileSystem fs;
  AppForgeSigningCompatibility(Context context, BackupFileSystem fs) {
    this.context = context.getApplicationContext(); this.fs = fs;
  }

  void require(String fingerprint) throws Exception {
    // 保持旧目标的优先级；读任务记录不创建目录、不更改任务状态或申请 guest 运行锁。
    for (String target : FIXED) requireInstalled(target, fingerprint);
    for (String target : recordedTargets()) if (!FIXED.contains(target)) requireInstalled(target, fingerprint);
  }

  private Set<String> recordedTargets() throws IOException {
    try {
      File appforge = fs.child(context.getNoBackupFilesDir().getCanonicalFile(), "appforge");
      if (fs.stat(appforge).type.equals("MISSING")) return Set.of();
      if (!fs.stat(appforge).type.equals("DIRECTORY")) throw invalid();
      File tasks = fs.child(appforge, "tasks");
      if (fs.stat(tasks).type.equals("MISSING")) return Set.of();
      if (!fs.stat(tasks).type.equals("DIRECTORY")) throw invalid();
      var history = new AppForgeHarnessHistory(fs, tasks);
      var targets = new TreeSet<String>();
      for (String name : fs.list(tasks)) {
        if (!name.matches("[a-f0-9]{8}(?:-[a-f0-9]{4}){3}-[a-f0-9]{12}")) continue;
        File directory = fs.child(tasks, name);
        if (!fs.stat(directory).type.equals("DIRECTORY")) throw invalid();
        var task = history.read(UUID.fromString(name));
        if (task != null && task.latest().phase() == AppForgeHarnessHistory.Phase.READY_TO_INSTALL && task.output() == null
            && !fs.stat(fs.child(directory, AppForgeGeneralJob.STATE)).type.equals("MISSING")) throw invalid();
        if (task != null && task.output() != null) targets.add(task.output().packageName());
      }
      return targets;
    } catch (IOException failure) { throw new IOException(RECORDS_INVALID, failure); }
  }

  private void requireInstalled(String target, String fingerprint) throws Exception {
    try {
      var info = context.getPackageManager().getPackageInfo(target, PackageManager.GET_SIGNING_CERTIFICATES);
      var certs = info.signingInfo == null ? null : info.signingInfo.getApkContentsSigners();
      if (certs == null || certs.length != 1 || !fingerprint.equals(AppForgeFixturePatch.digest(certs[0].toByteArray())))
        throw new IOException("APPFORGE_SIGNER_INSTALLED_CONFLICT");
    } catch (PackageManager.NameNotFoundException absent) {
      // 此目标未在当前用户安装；不查询或改动其他 Android 用户。
    }
  }
  private static IOException invalid() { return new IOException(RECORDS_INVALID); }
}
