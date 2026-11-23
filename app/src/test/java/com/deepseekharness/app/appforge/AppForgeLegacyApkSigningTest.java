package com.deepseekharness.app.appforge;

import static org.junit.Assert.*;

import com.android.apksig.ApkVerifier;
import com.android.apksig.apk.ApkUtils;
import com.android.apksig.util.DataSources;
import com.deepseekharness.app.util.AppForgeApkIntegrity;
import com.deepseekharness.app.util.AppForgeApkSigning;
import java.io.IOException;
import java.io.RandomAccessFile;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Base64;
import java.util.Properties;
import java.util.zip.ZipEntry;
import java.util.zip.ZipOutputStream;
import java.util.zip.ZipFile;
import org.junit.Rule;
import org.junit.Test;
import org.junit.rules.TemporaryFolder;

/** 用真实签名库检查 APK 自报的整个 API 范围，不依赖手机、模拟器或测试密钥文件。 */
public class AppForgeLegacyApkSigningTest {
  @Rule public TemporaryFolder temp = new TemporaryFolder();

  private Path unsigned(int minimum) throws Exception {
    var properties = new Properties();
    try (var stream = getClass().getResourceAsStream("/appforge/legacy-signature-manifests.properties")) {
      assertNotNull(stream);
      properties.load(stream);
    }
    var manifest = Base64.getDecoder().decode(properties.getProperty("sdk" + minimum));
    Path path = temp.getRoot().toPath().resolve("unsigned-" + minimum + ".apk");
    try (var zip = new ZipOutputStream(Files.newOutputStream(path))) {
      for (var entry : java.util.Map.of(
          "AndroidManifest.xml", manifest,
          "assets/owner.txt", "owned fixture".getBytes(StandardCharsets.UTF_8),
          "META-INF/services/owned.service", "owned implementation".getBytes(StandardCharsets.UTF_8),
          "META-INF/owned.json", "owned metadata".getBytes(StandardCharsets.UTF_8)).entrySet()) {
        zip.putNextEntry(new ZipEntry(entry.getKey()));
        zip.write(entry.getValue());
        zip.closeEntry();
      }
    }
    try (var file = new RandomAccessFile(path.toFile(), "r")) {
      assertEquals(minimum, ApkUtils.getMinSdkVersionFromBinaryAndroidManifest(
          ApkUtils.getAndroidManifest(DataSources.asDataSource(file))));
    }
    return path;
  }

  private void checkRange(int minimum, boolean v1) throws Exception {
    Path input = unsigned(minimum), output = input.resolveSibling("signed-" + minimum + ".apk");
    byte[] original = Files.readAllBytes(input);
    var key = AppForgeSignerArchive.generate();
    AppForgeApkSigning.sign(input, output, key, true);
    var result = new ApkVerifier.Builder(output.toFile()).setMaxCheckedPlatformVersion(35).build().verify();
    assertTrue(result.getErrors().toString(), result.isVerified());
    assertTrue(result.isVerifiedUsingV2Scheme());
    assertEquals(v1, result.isVerifiedUsingV1Scheme());
    assertEquals(1, result.getSignerCertificates().size());
    assertArrayEquals(key.getCertificate().getEncoded(), result.getSignerCertificates().get(0).getEncoded());
    AppForgeApkSigning.samePayload(input, output, result);
    if (v1) assertThrows(IOException.class, () -> AppForgeApkIntegrity.samePayload(input, output));
    else AppForgeApkIntegrity.samePayload(input, output);
    assertArrayEquals(original, Files.readAllBytes(input));
  }

  private Path changed(Path input, String target, String value) throws Exception {
    Path path = temp.newFile().toPath();
    try (var source = new ZipFile(input.toFile());
        var output = new ZipOutputStream(Files.newOutputStream(path))) {
      boolean found = false;
      var entries = source.entries();
      while (entries.hasMoreElements()) {
        var entry = entries.nextElement();
        output.putNextEntry(new ZipEntry(entry.getName()));
        if (entry.getName().equals(target)) {
          output.write(value.getBytes(StandardCharsets.UTF_8));
          found = true;
        } else try (var bytes = source.getInputStream(entry)) { bytes.transferTo(output); }
        output.closeEntry();
      }
      if (!found) {
        output.putNextEntry(new ZipEntry(target));
        output.write(value.getBytes(StandardCharsets.UTF_8));
        output.closeEntry();
      }
    }
    return path;
  }

  @Test public void verifiedV1MetadataDoesNotHideOtherMetaInfOrPayloadChanges() throws Exception {
    Path input = unsigned(21), signed = temp.getRoot().toPath().resolve("signed.apk");
    AppForgeApkSigning.sign(input, signed, AppForgeSignerArchive.generate(), true);
    var proof = new ApkVerifier.Builder(signed.toFile()).setMaxCheckedPlatformVersion(35).build().verify();
    assertTrue(proof.isVerified());
    for (String target : java.util.List.of("META-INF/owned.json", "META-INF/services/owned.service",
        "META-INF/OTHER.SF", "assets/owner.txt")) {
      var wrong = changed(input, target, "unexpected change");
      assertThrows(target, IOException.class, () -> AppForgeApkSigning.samePayload(wrong, signed, proof));
    }
  }

  @Test public void failedSignatureProofCannotAuthorizeExcludingMetadata() throws Exception {
    Path input = unsigned(21), signed = temp.getRoot().toPath().resolve("incomplete-signature.apk");
    var key = AppForgeSignerArchive.generate();
    var signer = new com.android.apksig.ApkSigner.SignerConfig.Builder("AppForge", key.getPrivateKey(),
        java.util.List.of((java.security.cert.X509Certificate) key.getCertificate())).build();
    new com.android.apksig.ApkSigner.Builder(java.util.List.of(signer)).setInputApk(input.toFile())
        .setOutputApk(signed.toFile()).setV1SigningEnabled(false).setV2SigningEnabled(true)
        .setV3SigningEnabled(false).setV4SigningEnabled(false).build().sign();
    var proof = new ApkVerifier.Builder(signed.toFile()).setMaxCheckedPlatformVersion(35).build().verify();
    assertFalse(proof.isVerified());
    assertThrows(IOException.class, () -> AppForgeApkSigning.samePayload(input, signed, proof));
  }

  @Test public void minimum21RetainsV1AndV2AcrossItsDeclaredRange() throws Exception { checkRange(21, true); }
  @Test public void minimum23RetainsV1AndV2AcrossItsDeclaredRange() throws Exception { checkRange(23, true); }
  @Test public void minimum24StillUsesV2WithoutAdditionalJarEntries() throws Exception { checkRange(24, false); }
  @Test public void minimum30StillUsesV2WithoutAdditionalJarEntries() throws Exception { checkRange(30, false); }
}
