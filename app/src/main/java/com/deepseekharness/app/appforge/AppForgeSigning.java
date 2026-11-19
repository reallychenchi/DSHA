package com.deepseekharness.app.appforge;

import android.content.Context;
import android.content.pm.PackageInfo;
import android.content.pm.PackageManager;
import android.os.Build;
import android.security.keystore.KeyGenParameterSpec;
import android.security.keystore.KeyProperties;
import androidx.annotation.RequiresApi;
import com.android.apksig.ApkSigner;
import com.android.apksig.ApkVerifier;
import com.android.apksig.apk.ApkUtils;
import com.android.apksig.internal.zip.LocalFileRecord;
import com.android.apksig.internal.zip.ZipUtils;
import com.android.apksig.util.DataSources;
import com.deepseekharness.app.util.AppForgeFixturePatch;
import com.deepseekharness.app.util.AppForgeApkIntegrity;
import com.deepseekharness.app.util.AppForgePackageIdentity;
import java.io.IOException;
import java.io.RandomAccessFile;
import java.nio.file.Files;
import java.nio.file.LinkOption;
import java.nio.file.Path;
import java.nio.file.Paths;
import java.nio.file.StandardCopyOption;
import java.security.KeyPairGenerator;
import java.security.KeyStore;
import java.security.cert.X509Certificate;
import java.util.Arrays;
import java.util.List;
import java.util.UUID;
import java.util.zip.CRC32;
import java.util.zip.ZipEntry;
import java.util.zip.ZipFile;
import java.util.zip.ZipOutputStream;
import javax.security.auth.x500.X500Principal;

/** 对已批准的自有夹具签名，安装入口只交付独立包名。 */
@RequiresApi(30)
public final class AppForgeSigning {
  public record Receipt(UUID task, String signer, String conflictSha, String installSha, boolean installed) {}

  static final String ALIAS = "appforge.sprint1.local-apk-signing";
  private static final String KEYSTORE = "AndroidKeyStore";
  private static final String CONFLICT = "same-package.apk";
  private static final String COEXIST = "side-by-side.apk";
  private static final int MAX_BYTES = 64 * 1024;
  private static final Object SIGN_LOCK = new Object();
  private static final List<String> ENTRIES = List.of("classes.dex", "AndroidManifest.xml", "resources.arsc");

  private final Context context;

  public AppForgeSigning(Context context) {
    this.context = context.getApplicationContext();
  }

  public Receipt prepare(UUID task) throws Exception {
    synchronized (SIGN_LOCK) {
      return prepareOnce(task);
    }
  }

  private Receipt prepareOnce(UUID task) throws Exception {
    var work = approvedWork(task);
    var directory = work.resolveSibling("signed");
    if (Files.exists(directory, LinkOption.NOFOLLOW_LINKS)) return inspect(task);
    var signer = keyForSigning();
    String fingerprint = fingerprint(signer);
    requireOriginal(fingerprint);
    Path stage = Files.createTempDirectory(work.getParent(), ".sign-");
    try {
      Path sibling = stage.resolve("variant.apk");
      writeSibling(work, sibling);
      sign(work, stage.resolve(CONFLICT), signer);
      sign(sibling, stage.resolve(COEXIST), signer);
      Files.delete(sibling);
      Receipt verified = verify(task, work, stage, fingerprint);
      Files.move(stage, directory, StandardCopyOption.ATOMIC_MOVE);
      return verified;
    } catch (Exception failure) {
      try {
        for (String name : List.of("variant.apk", CONFLICT, COEXIST))
          Files.deleteIfExists(stage.resolve(name));
        Files.deleteIfExists(stage);
      } catch (IOException cleanup) {
        failure.addSuppressed(cleanup);
      }
      throw failure;
    }
  }

  public Receipt inspect(UUID task) throws Exception {
    Path work = approvedWork(task);
    Path signed = work.resolveSibling("signed");
    if (!Files.exists(signed, LinkOption.NOFOLLOW_LINKS)) return null;
    return verify(task, work, signed, fingerprint(existingKey(keyStore())));
  }

  public Path stageInstall(Receipt requested) throws Exception {
    Receipt actual = inspect(requested.task());
    if (actual == null || !actual.equals(requested) || actual.installed())
      throw new IOException("APPFORGE_INSTALL_PREFLIGHT_CHANGED");
    Path work = approvedWork(requested.task());
    Path cache = context.getCacheDir().toPath().resolve("appforge-install");
    Files.createDirectories(cache);
    Path staged = Files.createTempFile(cache, "install-", ".apk");
    try {
      Files.copy(work.resolveSibling("signed").resolve(COEXIST), staged, StandardCopyOption.REPLACE_EXISTING);
      if (!hash(staged).equals(actual.installSha())) throw new IOException("APPFORGE_INSTALL_COPY_MISMATCH");
      return staged;
    } catch (IOException | RuntimeException failure) {
      try {
        Files.deleteIfExists(staged);
      } catch (IOException cleanup) {
        failure.addSuppressed(cleanup);
      }
      throw failure;
    }
  }

  private Path approvedWork(UUID id) throws IOException {
    try (var store = new AppForgePatchStore(context)) {
      var plan = store.prepare(id);
      if (plan.outputSha() == null) throw new IOException("APPFORGE_INSTALL_PATCH_REQUIRED");
      return AppForgeApkStore.taskDirectory(context).resolve(id.toString()).resolve(plan.output());
    }
  }

  static KeyStore keyStore() throws Exception {
    var store = KeyStore.getInstance(KEYSTORE);
    store.load(null);
    return store;
  }

  private KeyStore.PrivateKeyEntry keyForSigning() throws Exception {
    synchronized (AppForgeSigning.class) {
      var store = keyStore();
      if (!store.containsAlias(ALIAS)) {
        if (AppForgeSigningIdentity.hasBackup(context)) throw new IOException("APPFORGE_SIGNER_RESTORE_PENDING");
        var generator = KeyPairGenerator.getInstance(KeyProperties.KEY_ALGORITHM_RSA, KEYSTORE);
        generator.initialize(new KeyGenParameterSpec.Builder(ALIAS, KeyProperties.PURPOSE_SIGN | KeyProperties.PURPOSE_VERIFY)
            .setKeySize(2048)
            .setDigests(KeyProperties.DIGEST_SHA256, KeyProperties.DIGEST_SHA512)
            .setSignaturePaddings(KeyProperties.SIGNATURE_PADDING_RSA_PKCS1, KeyProperties.SIGNATURE_PADDING_RSA_PSS)
            .setCertificateSubject(new X500Principal("CN=AppForge Local APK"))
            .build());
        generator.generateKeyPair();
      }
      return existingKey(store);
    }
  }

  private static KeyStore.PrivateKeyEntry existingKey(KeyStore store) throws Exception {
    var entry = store.getEntry(ALIAS, null);
    if (!(entry instanceof KeyStore.PrivateKeyEntry signer)) throw new IOException("APPFORGE_SIGNER_UNAVAILABLE");
    return signer;
  }

  static String fingerprint(KeyStore.PrivateKeyEntry signer) throws Exception {
    return AppForgeFixturePatch.digest(signer.getCertificate().getEncoded());
  }

  private static void sign(Path input, Path output, KeyStore.PrivateKeyEntry key) throws Exception {
    sign(input, output, key, false);
  }

  private static void sign(Path input, Path output, KeyStore.PrivateKeyEntry key, boolean general) throws Exception {
    var signer = new ApkSigner.SignerConfig.Builder(
        "AppForge", key.getPrivateKey(), List.of((X509Certificate) key.getCertificate())).build();
    var builder = new ApkSigner.Builder(List.of(signer))
        .setInputApk(input.toFile()).setOutputApk(output.toFile())
        .setV1SigningEnabled(false).setV2SigningEnabled(true)
        .setV3SigningEnabled(false).setV4SigningEnabled(false)
        .setAlignmentPreserved(false);
    if (general) builder.setLibraryPageAlignmentBytes(16 * 1024);
    builder.build().sign();
  }

  private Receipt verify(UUID task, Path work, Path signed, String signer) throws Exception {
    if (!Files.isDirectory(signed, LinkOption.NOFOLLOW_LINKS)) throw new IOException("APPFORGE_SIGNED_OUTPUT_MISMATCH");
    Path conflict = signed.resolve(CONFLICT);
    Path coexist = signed.resolve(COEXIST);
    verifyArtifact(work, conflict, signer, false);
    verifyArtifact(work, coexist, signer, true);
    requireOriginal(signer);
    String installSha = hash(coexist);
    PackageInfo installed = installed(AppForgeFixturePatch.INSTALL_PACKAGE);
    if (installed != null && (installed.getLongVersionCode() != 1
        || installed.applicationInfo == null
        || !hasSigner(installed, signer)
        || !hash(Paths.get(installed.applicationInfo.sourceDir)).equals(installSha)))
      throw new IOException("APPFORGE_INSTALL_DESTINATION_OCCUPIED");
    return new Receipt(task, signer, hash(conflict), installSha, installed != null);
  }

  private void requireOriginal(String signer) throws IOException {
    PackageInfo original = installed(AppForgeFixturePatch.PACKAGE);
    if (original == null || original.applicationInfo == null
        || !AppForgeFixturePatch.INPUT_SHA.equals(hash(Paths.get(original.applicationInfo.sourceDir))))
      throw new IOException("APPFORGE_ORIGINAL_INSTALLATION_CHANGED");
    if (hasSigner(original, signer)) throw new IOException("APPFORGE_SIGNER_NOT_INDEPENDENT");
  }

  private PackageInfo installed(String packageName) {
    try {
      return context.getPackageManager().getPackageInfo(packageName, PackageManager.GET_SIGNING_CERTIFICATES);
    } catch (PackageManager.NameNotFoundException absent) {
      return null;
    }
  }

  private static boolean hasSigner(PackageInfo info, String sha) {
    var signers = info.signingInfo == null ? null : info.signingInfo.getApkContentsSigners();
    return signers != null && signers.length == 1
        && sha.equals(AppForgeFixturePatch.digest(signers[0].toByteArray()));
  }

  private static void verifyArtifact(Path work, Path apk, String signer, boolean sibling) throws Exception {
    verifyEnvelope(apk, signer, sibling ? AppForgeFixturePatch.INSTALL_PACKAGE : AppForgeFixturePatch.PACKAGE);
    verifyPayload(work, apk, sibling);
  }

  record HarnessSignature(String apkSha256, String signerSha256) {}

  HarnessSignature signHarnessVariant(Path work, Path signed, String expectedPackage) throws Exception {
    var signer = keyForSigning();
    String signerSha = fingerprint(signer);
    sign(work, signed, signer);
    verifyEnvelope(signed, signerSha, expectedPackage);
    verifyPayload(work, signed, false);
    return new HarnessSignature(hash(signed), signerSha);
  }

  HarnessSignature signGeneralVariant(Path unsigned, Path signed, String sourcePackage, long version) throws Exception {
    synchronized (SIGN_LOCK) {
      String target = AppForgePackageIdentity.coexist(sourcePackage);
      AppForgeApkIntegrity.hash(unsigned, AppForgeApkIntegrity.MAX_APK_BYTES);
      var signer = keyForSigning();
      String fingerprint = fingerprint(signer);
      sign(unsigned, signed, signer, true);
      verifyEnvelope(signed, fingerprint, target, true, version, AppForgeApkIntegrity.MAX_APK_BYTES);
      AppForgeApkIntegrity.samePayload(unsigned, signed);
      return new HarnessSignature(AppForgeApkIntegrity.hash(signed, AppForgeApkIntegrity.MAX_APK_BYTES), fingerprint);
    }
  }

  void verifyGeneralInstall(Path apk, String sourcePackage, long version) throws Exception {
    String target = AppForgePackageIdentity.coexist(sourcePackage);
    String signer = fingerprint(existingKey(keyStore()));
    verifyEnvelope(apk, signer, target, true, version, AppForgeApkIntegrity.MAX_APK_BYTES);
    PackageInfo current = installed(target);
    if (current != null && (current.getLongVersionCode() > version || !hasSigner(current, signer)))
      throw new IOException("APPFORGE_HARNESS_TARGET_CONFLICT");
  }

  void verifyHarnessInstall(Path apk, String targetPackage) throws Exception {
    if (!AppForgeHarnessJob.supportedTarget(targetPackage))
      throw new IOException("APPFORGE_APK_IDENTITY_MISMATCH");
    String signer = fingerprint(existingKey(keyStore()));
    verifyEnvelope(apk, signer, targetPackage);
    PackageInfo current = installed(targetPackage);
    if (current != null && (current.getLongVersionCode() != 1 || !hasSigner(current, signer)))
      throw new IOException("APPFORGE_HARNESS_TARGET_CONFLICT");
  }

  static String harnessTarget(Path signed) throws IOException {
    try (var file = new RandomAccessFile(signed.toFile(), "r")) {
      var manifest = ApkUtils.getAndroidManifest(DataSources.asDataSource(file));
      String target = ApkUtils.getPackageNameFromBinaryAndroidManifest(manifest);
      if (AppForgeHarnessJob.supportedTarget(target)) return target;
    } catch (com.android.apksig.apk.ApkFormatException | IllegalArgumentException invalid) {
      throw new IOException("APPFORGE_APK_IDENTITY_MISMATCH", invalid);
    }
    throw new IOException("APPFORGE_APK_IDENTITY_MISMATCH");
  }

  static void verifyHarnessDraftSource(Path original, String originalSigner, Path unsigned, Path signed,
      String targetPackage) throws Exception {
    verifyEnvelope(original, originalSigner, AppForgeHarnessJob.SOURCE, false);
    verifyEnvelope(signed, fingerprint(existingKey(keyStore())), targetPackage);
    verifyPayload(unsigned, signed, false);
  }

  static String verifyGeneralDraftSource(Path original, String originalSigner, Path unsigned, Path signed,
      String sourcePackage, long version) throws Exception {
    verifyEnvelope(original, originalSigner, sourcePackage, false, version, AppForgeApkIntegrity.MAX_APK_BYTES);
    String signer = fingerprint(existingKey(keyStore()));
    verifyEnvelope(signed, signer, AppForgePackageIdentity.coexist(sourcePackage), true, version, AppForgeApkIntegrity.MAX_APK_BYTES);
    AppForgeApkIntegrity.samePayload(unsigned, signed);
    return signer;
  }

  private static void verifyEnvelope(Path apk, String signer, String expected) throws Exception {
    verifyEnvelope(apk, signer, expected, true);
  }

  private static void verifyEnvelope(Path apk, String signer, String expected, boolean built)
      throws Exception {
    verifyEnvelope(apk, signer, expected, built, 1, MAX_BYTES);
  }

  static void verifyEnvelope(Path apk, String signer, String expected, boolean built, long version,
      long maximum) throws Exception {
    AppForgeApkIntegrity.hash(apk, maximum);
    var result = new ApkVerifier.Builder(apk.toFile()).setMaxCheckedPlatformVersion(Build.VERSION.SDK_INT)
        .build().verify();
    if (!result.isVerified() || (built && !result.isVerifiedUsingV2Scheme())
        || result.getSignerCertificates().size() != 1
        || !signer.equals(AppForgeFixturePatch.digest(result.getSignerCertificates().get(0).getEncoded())))
      throw new IOException("APPFORGE_APK_SIGNATURE_INVALID");
    try (var file = new RandomAccessFile(apk.toFile(), "r")) {
      var source = DataSources.asDataSource(file);
      var manifest = ApkUtils.getAndroidManifest(source);
      if (!expected.equals(ApkUtils.getPackageNameFromBinaryAndroidManifest(manifest.duplicate()))
          || ApkUtils.getLongVersionCodeFromBinaryAndroidManifest(manifest.duplicate()) != version)
        throw new IOException("APPFORGE_APK_IDENTITY_MISMATCH");
      if (!built) return;
      var sections = ApkUtils.findZipSections(source);
      for (var entry : ZipUtils.parseZipCentralDirectory(source, sections)) {
        var local = LocalFileRecord.getRecord(source, entry, sections.getZipCentralDirectoryOffset());
        if (!local.isDataCompressed()
            && (local.getStartOffsetInArchive() + local.getDataStartOffsetInRecord()) % 4 != 0)
          throw new IOException("APPFORGE_APK_ALIGNMENT_INVALID");
      }
    }
  }

  private static void verifyPayload(Path work, Path apk, boolean sibling) throws IOException {
    try (var input = new ZipFile(work.toFile()); var output = new ZipFile(apk.toFile())) {
      if (output.size() != ENTRIES.size()) throw new IOException("APPFORGE_SIGNED_PAYLOAD_MISMATCH");
      for (String name : ENTRIES) {
        byte[] expected = entry(input, name);
        if (sibling) expected = AppForgeFixturePatch.forSideBySideInstall(name, expected);
        if (!Arrays.equals(expected, entry(output, name)))
          throw new IOException("APPFORGE_SIGNED_PAYLOAD_MISMATCH");
      }
    }
  }

  private static void writeSibling(Path work, Path destination) throws IOException {
    try (var input = new ZipFile(work.toFile()); var output = new ZipOutputStream(Files.newOutputStream(destination))) {
      for (String name : ENTRIES) {
        byte[] bytes = AppForgeFixturePatch.forSideBySideInstall(name, entry(input, name));
        var entry = new ZipEntry(name);
        if (input.getEntry(name).getMethod() == ZipEntry.STORED) {
          var crc = new CRC32();
          crc.update(bytes);
          entry.setMethod(ZipEntry.STORED);
          entry.setSize(bytes.length);
          entry.setCrc(crc.getValue());
        }
        output.putNextEntry(entry);
        output.write(bytes);
        output.closeEntry();
      }
    }
  }

  private static byte[] entry(ZipFile file, String name) throws IOException {
    var entry = file.getEntry(name);
    if (entry == null || entry.getSize() < 0 || entry.getSize() > MAX_BYTES)
      throw new IOException("APPFORGE_SIGNED_PAYLOAD_MISMATCH");
    try (var stream = new java.io.DataInputStream(file.getInputStream(entry))) {
      byte[] data = new byte[(int) entry.getSize()];
      stream.readFully(data);
      if (stream.read() != -1) throw new IOException("APPFORGE_SIGNED_PAYLOAD_MISMATCH");
      return data;
    }
  }

  private static String hash(Path apk) throws IOException {
    if (!Files.isRegularFile(apk, LinkOption.NOFOLLOW_LINKS) || Files.size(apk) > MAX_BYTES)
      throw new IOException("APPFORGE_SIGNED_OUTPUT_MISMATCH");
    return AppForgeFixturePatch.digest(Files.readAllBytes(apk));
  }
}
