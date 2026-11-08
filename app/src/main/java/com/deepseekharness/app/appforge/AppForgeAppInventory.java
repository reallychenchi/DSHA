package com.deepseekharness.app.appforge;

import android.content.Context;
import android.content.pm.ApplicationInfo;
import android.content.pm.PackageInfo;
import android.content.pm.PackageManager;
import androidx.annotation.RequiresApi;
import com.deepseekharness.app.backup.BackupArchive;
import java.io.File;
import java.io.IOException;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;

/** 系统可见应用清单及 APK 来源快照。路径和签名来自 PackageManager。 */
@RequiresApi(30)
public final class AppForgeAppInventory {
  public record Entry(
      String packageName, String label, long versionCode, String versionName,
      long lastUpdateTime, int splitCount) {}

  record Source(Entry entry, File apk, int minSdk, int targetSdk, List<String> signers) {}

  private final PackageManager packages;
  private final String ownPackage;

  public AppForgeAppInventory(Context context) {
    packages = context.getPackageManager();
    ownPackage = context.getPackageName();
  }

  public List<Entry> list() {
    var result = new ArrayList<Entry>();
    for (PackageInfo item : packages.getInstalledPackages(0)) {
      ApplicationInfo app = item.applicationInfo;
      if (app == null
          || ownPackage.equals(item.packageName)
          || (app.flags & (ApplicationInfo.FLAG_SYSTEM | ApplicationInfo.FLAG_UPDATED_SYSTEM_APP)) != 0)
        continue;
      result.add(entry(item));
    }
    result.sort(Comparator.comparing(Entry::packageName));
    return result;
  }

  Source source(Entry selected) throws IOException {
    PackageInfo info;
    try {
      info = packages.getPackageInfo(selected.packageName(), PackageManager.GET_SIGNING_CERTIFICATES);
    } catch (PackageManager.NameNotFoundException absent) {
      throw new IOException("APPFORGE_SOURCE_CHANGED", absent);
    }
    ApplicationInfo app = info.applicationInfo;
    if (app == null || app.sourceDir == null) throw new IOException("APPFORGE_SOURCE_UNAVAILABLE");
    Entry current = entry(info);
    if (current.splitCount() != 0) throw new IOException("APPFORGE_SPLIT_UNSUPPORTED");
    if (current.versionCode() != selected.versionCode()
        || current.lastUpdateTime() != selected.lastUpdateTime()
        || selected.splitCount() != current.splitCount())
      throw new IOException("APPFORGE_SOURCE_CHANGED");
    var certificates = info.signingInfo == null ? null : info.signingInfo.getApkContentsSigners();
    if (certificates == null || certificates.length == 0)
      throw new IOException("APPFORGE_SIGNER_UNAVAILABLE");
    var signers = new ArrayList<String>();
    for (var signer : certificates) {
      signers.add(BackupArchive.hex(sha256().digest(signer.toByteArray())));
    }
    signers.sort(String::compareTo);
    return new Source(current, new File(app.sourceDir), app.minSdkVersion, app.targetSdkVersion,
        List.copyOf(signers));
  }

  private Entry entry(PackageInfo info) {
    var app = info.applicationInfo;
    CharSequence label = packages.getApplicationLabel(app);
    return new Entry(info.packageName, label == null ? info.packageName : label.toString(),
        info.getLongVersionCode(), info.versionName, info.lastUpdateTime,
        app.splitSourceDirs == null ? 0 : app.splitSourceDirs.length);
  }

  static MessageDigest sha256() {
    try {
      return MessageDigest.getInstance("SHA-256");
    } catch (NoSuchAlgorithmException impossible) {
      throw new IllegalStateException(impossible);
    }
  }
}
