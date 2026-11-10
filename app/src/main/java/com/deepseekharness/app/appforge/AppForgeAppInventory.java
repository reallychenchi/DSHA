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

  record Split(String name, File apk) {}
  record Source(Entry entry, File apk, int minSdk, int targetSdk, List<String> signers, List<Split> splits) {
    Source(Entry entry, File apk, int minSdk, int targetSdk, List<String> signers) {
      this(entry, apk, minSdk, targetSdk, signers, List.of());
    }
  }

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
    return source(selected, false);
  }

  Source source(Entry selected, boolean includeSplits) throws IOException {
    PackageInfo info;
    try {
      info = packages.getPackageInfo(selected.packageName(), PackageManager.GET_SIGNING_CERTIFICATES);
    } catch (PackageManager.NameNotFoundException absent) {
      throw new IOException("APPFORGE_SOURCE_CHANGED", absent);
    }
    ApplicationInfo app = info.applicationInfo;
    if (app == null || app.sourceDir == null) throw new IOException("APPFORGE_SOURCE_UNAVAILABLE");
    Entry current = entry(info);
    if (!includeSplits && current.splitCount() != 0) throw new IOException("APPFORGE_SPLIT_UNSUPPORTED");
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
    List<Split> splits = current.splitCount() == 0 ? List.of() : splits(app.splitNames, app.splitSourceDirs);
    return new Source(current, new File(app.sourceDir), app.minSdkVersion, app.targetSdkVersion,
        List.copyOf(signers), splits);
  }

  private Entry entry(PackageInfo info) {
    var app = info.applicationInfo;
    CharSequence label = packages.getApplicationLabel(app);
    return new Entry(info.packageName, label == null ? info.packageName : label.toString(),
        info.getLongVersionCode(), info.versionName, info.lastUpdateTime,
        Math.max(app.splitSourceDirs == null ? 0 : app.splitSourceDirs.length,
            app.splitNames == null ? 0 : app.splitNames.length));
  }

  private static List<Split> splits(String[] names, String[] paths) throws IOException {
    if (names == null || paths == null || names.length != paths.length)
      throw new IOException("APPFORGE_SPLIT_METADATA");
    var namesSeen = new java.util.HashSet<String>();
    var pathsSeen = new java.util.HashSet<String>();
    var result = new ArrayList<Split>();
    for (int i = 0; i < names.length; i++) {
      if (names[i] == null || !names[i].matches("[A-Za-z0-9_.-]{1,200}") || !namesSeen.add(names[i])
          || paths[i] == null || !paths[i].startsWith("/") || !pathsSeen.add(paths[i]))
        throw new IOException("APPFORGE_SPLIT_METADATA");
      result.add(new Split(names[i], new File(paths[i])));
    }
    return List.copyOf(result);
  }

  static MessageDigest sha256() {
    try {
      return MessageDigest.getInstance("SHA-256");
    } catch (NoSuchAlgorithmException impossible) {
      throw new IllegalStateException(impossible);
    }
  }
}
