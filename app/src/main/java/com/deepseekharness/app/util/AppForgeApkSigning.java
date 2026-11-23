package com.deepseekharness.app.util;

import com.android.apksig.ApkSigner;
import com.android.apksig.ApkVerifier;
import com.android.apksig.apk.ApkUtils;
import com.android.apksig.util.DataSources;
import java.io.IOException;
import java.io.RandomAccessFile;
import java.nio.file.Path;
import java.security.KeyStore;
import java.security.cert.X509Certificate;
import java.util.List;
import java.util.Set;

/** APK 签名的纯 Java 部分；不选择、读取或创建用户签名身份。 */
public final class AppForgeApkSigning {
  private static final String SIGNER_NAME = "AppForge";
  private static final int LIBRARY_PAGE_BYTES = 16 * 1024;
  private static final int V2_MINIMUM_SDK = 24;
  private AppForgeApkSigning() {}

  public static void sign(Path input, Path output, KeyStore.PrivateKeyEntry key,
      boolean alignLibraries) throws Exception {
    int minimum;
    try (var file = new RandomAccessFile(input.toFile(), "r")) {
      minimum = ApkUtils.getMinSdkVersionFromBinaryAndroidManifest(
          ApkUtils.getAndroidManifest(DataSources.asDataSource(file)));
    }
    var signer = new ApkSigner.SignerConfig.Builder(
        SIGNER_NAME, key.getPrivateKey(), List.of((X509Certificate) key.getCertificate())).build();
    var builder = new ApkSigner.Builder(List.of(signer))
        .setInputApk(input.toFile()).setOutputApk(output.toFile())
        .setV1SigningEnabled(minimum < V2_MINIMUM_SDK).setV2SigningEnabled(true)
        .setV3SigningEnabled(false).setV4SigningEnabled(false)
        .setAlignmentPreserved(false);
    if (alignLibraries) builder.setLibraryPageAlignmentBytes(LIBRARY_PAGE_BYTES);
    builder.build().sign();
  }

  /** 必须先验签当前输出；仅忽略该次已验证 V1 signer 的精确元数据，其他条目保持。 */
  public static void samePayload(Path input, Path output, ApkVerifier.Result verified) throws IOException {
    if (!verified.isVerified() || !verified.isVerifiedUsingV2Scheme()
        || verified.getSignerCertificates().size() != 1)
      throw new IOException(AppForgeApkIntegrity.PAYLOAD_MISMATCH);
    Set<String> metadata = Set.of();
    if (verified.isVerifiedUsingV1Scheme()) {
      var signers = verified.getV1SchemeSigners();
      if (signers.size() != 1) throw new IOException(AppForgeApkIntegrity.PAYLOAD_MISMATCH);
      var signer = signers.get(0);
      metadata = Set.of(AppForgeApkIntegrity.JAR_MANIFEST,
          signer.getSignatureFileName(), signer.getSignatureBlockFileName());
    }
    AppForgeApkIntegrity.samePayload(input, output, metadata);
  }
}
