package com.deepseekharness.app.appforge;

import android.content.Context;
import android.content.pm.PackageManager;
import android.net.Uri;
import android.security.keystore.KeyProperties;
import android.security.keystore.KeyProtection;
import androidx.annotation.RequiresApi;
import com.deepseekharness.app.backup.AndroidBackupFileSystem;
import com.deepseekharness.app.backup.BackupControl;
import com.deepseekharness.app.backup.DocumentStreams;
import com.deepseekharness.app.core.AppForgeAccess;
import com.deepseekharness.app.util.AppForgeFixturePatch;
import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.security.KeyStore;
import java.util.Arrays;
import java.util.List;

/** Android Keystore 保存在线签名身份，独立的密码加密文件用于离线恢复。 */
@RequiresApi(30)
public final class AppForgeSigningIdentity {
  private static final String FILE = "appforge-signing-identity.dshasigner";
  private final Context context;

  public enum Mode { EMPTY, DEVICE_ONLY, PORTABLE, RESTORE_PENDING }
  public record Status(Mode mode, String certificate) {}

  public AppForgeSigningIdentity(Context context) {
    this.context = context.getApplicationContext();
  }

  public Status status() throws Exception {
    synchronized (AppForgeSigning.class) {
      var cert = AppForgeSigning.keyStore().getCertificate(AppForgeSigning.ALIAS);
      boolean backup = hasBackup(context);
      Mode mode = cert == null ? (backup ? Mode.RESTORE_PENDING : Mode.EMPTY)
          : (backup ? Mode.PORTABLE : Mode.DEVICE_ONLY);
      return new Status(mode, cert == null ? "" : AppForgeFixturePatch.digest(cert.getEncoded()));
    }
  }

  public Status create(char[] password) throws Exception {
    requireAccess();
    synchronized (AppForgeSigning.class) {
      if (status().mode() != Mode.EMPTY) throw new IOException("APPFORGE_SIGNER_ALREADY_CONFIGURED");
      byte[] archive = AppForgeSignerArchive.encrypt(AppForgeSignerArchive.generate(), password);
      return restore(archive, password);
    }
  }

  public Status resume(char[] password) throws Exception {
    requireAccess();
    synchronized (AppForgeSigning.class) {
      if (status().mode() != Mode.RESTORE_PENDING) throw new IOException("APPFORGE_SIGNER_RESTORE_UNAVAILABLE");
      return restore(readBackup(), password);
    }
  }

  public Status importBackup(Uri uri, char[] password) throws Exception {
    requireAccess();
    if (!"content".equals(uri.getScheme())) throw new IOException("APPFORGE_SIGNER_DOCUMENT_REQUIRED");
    byte[] archive;
    try (var input = DocumentStreams.input(context.getContentResolver(), uri, new BackupControl(null))) {
      archive = bounded(input);
    }
    synchronized (AppForgeSigning.class) {
      return restore(archive, password);
    }
  }

  private Status restore(byte[] archive, char[] password) throws Exception {
    requireAccess();
    var current = status();
    if (current.mode() == Mode.DEVICE_ONLY) throw new IOException("APPFORGE_SIGNER_DEVICE_ONLY");
    if (hasBackup(context) && !Arrays.equals(archive, readBackup()))
      throw new IOException("APPFORGE_SIGNER_BACKUP_CONFLICT");
    var signer = AppForgeSignerArchive.decrypt(archive, password);
    String fingerprint = AppForgeSigning.fingerprint(signer);
    if (current.mode() == Mode.PORTABLE) {
      if (!fingerprint.equals(current.certificate())) throw new IOException("APPFORGE_SIGNER_BACKUP_CONFLICT");
      return current;
    }
    requireCompatible(fingerprint);
    requireAccess();
    if (current.mode() == Mode.EMPTY) {
      // 先提交加密文件。若导入中断，签名入口拒绝自动生成另一把钥匙。
      var fs = new AndroidBackupFileSystem();
      fs.atomic(context.getNoBackupFilesDir().getCanonicalFile(), FILE, archive);
    }
    var protection = new KeyProtection.Builder(KeyProperties.PURPOSE_SIGN | KeyProperties.PURPOSE_VERIFY)
        .setDigests(KeyProperties.DIGEST_SHA256, KeyProperties.DIGEST_SHA512)
        .setSignaturePaddings(KeyProperties.SIGNATURE_PADDING_RSA_PKCS1, KeyProperties.SIGNATURE_PADDING_RSA_PSS)
        .build();
    var store = AppForgeSigning.keyStore();
    if (store.containsAlias(AppForgeSigning.ALIAS)) throw new IOException("APPFORGE_SIGNER_ALREADY_CONFIGURED");
    store.setEntry(AppForgeSigning.ALIAS, signer, protection);
    var observed = status();
    if (!fingerprint.equals(observed.certificate())) throw new IOException("APPFORGE_SIGNER_IMPORT_MISMATCH");
    return observed;
  }

  public String backupDigest() throws IOException {
    requireAccess();
    synchronized (AppForgeSigning.class) {
      return AppForgeFixturePatch.digest(readBackup());
    }
  }

  public String exportBackup(Uri uri, String expected) throws IOException {
    requireAccess();
    if (!"content".equals(uri.getScheme())) throw new IOException("APPFORGE_SIGNER_DOCUMENT_REQUIRED");
    byte[] archive;
    synchronized (AppForgeSigning.class) {
      archive = readBackup();
    }
    if (!expected.equals(AppForgeFixturePatch.digest(archive)))
      throw new IOException("APPFORGE_SIGNER_BACKUP_CHANGED");
    var control = new BackupControl(null);
    var resolver = context.getContentResolver();
    try (var output = DocumentStreams.output(resolver, uri, control)) {
      output.write(archive);
    }
    try (var input = DocumentStreams.input(resolver, uri, control)) {
      if (!Arrays.equals(archive, bounded(input))) throw new IOException("APPFORGE_SIGNER_EXPORT_MISMATCH");
    }
    return expected;
  }

  static boolean hasBackup(Context context) throws IOException {
    var fs = new AndroidBackupFileSystem();
    var record = fs.child(context.getNoBackupFilesDir().getCanonicalFile(), FILE);
    return !fs.stat(record).type.equals("MISSING");
  }

  private byte[] readBackup() throws IOException {
    if (!hasBackup(context)) throw new IOException("APPFORGE_SIGNER_BACKUP_UNAVAILABLE");
    var fs = new AndroidBackupFileSystem();
    return fs.small(fs.child(context.getNoBackupFilesDir().getCanonicalFile(), FILE), AppForgeSignerArchive.LIMIT);
  }

  private void requireCompatible(String fingerprint) throws Exception {
    var pm = context.getPackageManager();
    for (String target : List.of(AppForgeHarnessJob.LEGACY_TARGET, AppForgeHarnessJob.STANDARD_TARGET,
        AppForgeHarnessJob.LABEL_TARGET, AppForgeFixturePatch.INSTALL_PACKAGE)) {
      try {
        var info = pm.getPackageInfo(target, PackageManager.GET_SIGNING_CERTIFICATES);
        var certs = info.signingInfo == null ? null : info.signingInfo.getApkContentsSigners();
        if (certs == null || certs.length != 1
            || !fingerprint.equals(AppForgeFixturePatch.digest(certs[0].toByteArray())))
          throw new IOException("APPFORGE_SIGNER_INSTALLED_CONFLICT");
      } catch (PackageManager.NameNotFoundException absent) {
        // 此共存包未安装。
      }
    }
  }

  private static byte[] bounded(InputStream input) throws IOException {
    var bytes = new ByteArrayOutputStream();
    byte[] buffer = new byte[4096];
    for (int count; (count = input.read(buffer)) != -1; ) {
      if (bytes.size() + count > AppForgeSignerArchive.LIMIT)
        throw new IOException("APPFORGE_SIGNER_BACKUP_INVALID");
      bytes.write(buffer, 0, count);
    }
    return bytes.toByteArray();
  }

  private static void requireAccess() throws IOException {
    if (!AppForgeAccess.allowsWorkbench()) throw new IOException("APPFORGE_SIGNER_FULL_ACCESS_REQUIRED");
  }
}
