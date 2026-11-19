package com.deepseekharness.app.appforge;

import static org.junit.Assert.*;
import android.content.pm.ApplicationInfo;
import android.content.pm.PackageInfo;
import android.content.pm.Signature;
import android.content.pm.SigningInfo;
import com.deepseekharness.app.backup.JvmBackupFileSystem;
import com.deepseekharness.app.util.AppForgeFixturePatch;
import java.io.IOException;
import java.nio.file.Files;
import java.util.UUID;
import org.junit.Test;
import org.junit.runner.RunWith;
import org.robolectric.RobolectricTestRunner;
import org.robolectric.RuntimeEnvironment;
import org.robolectric.annotation.Config;
import org.robolectric.shadow.api.Shadow;
import org.robolectric.shadows.ShadowSigningInfo;
import org.robolectric.shadows.ShadowPackageManager;
import static com.deepseekharness.app.appforge.AppForgeHarnessHistory.Phase;

/** 只验证恢复前的记录/PackageManager 合同；合成签名不代表密钥导入或 APK 验签。 */
@RunWith(RobolectricTestRunner.class)
@Config(sdk = 35, application = android.app.Application.class, manifest = Config.NONE)
public class AppForgeSigningCompatibilityTest {
  private static final String DYNAMIC = "org.example.reader.appforge";
  private static final byte[] CERT = "owned synthetic installed certificate".getBytes(java.nio.charset.StandardCharsets.UTF_8);
  private static final String FINGERPRINT = AppForgeFixturePatch.digest(CERT);
  private static final String OTHER = "f".repeat(64);
  private static void installed(String target) {
    installed(target, CERT);
  }
  private static void installed(String target, byte[] certificate) {
    var info = new PackageInfo(); info.packageName = target; info.applicationInfo = new ApplicationInfo();
    info.applicationInfo.packageName = target; info.signingInfo = new SigningInfo();
    ShadowSigningInfo signing = Shadow.extract(info.signingInfo); signing.setSignatures(new Signature[] {new Signature(certificate)});
    ShadowPackageManager packages = Shadow.extract(RuntimeEnvironment.getApplication().getPackageManager());
    packages.installPackage(info);
  }
  private static UUID signed(String target) throws Exception {
    var app = RuntimeEnvironment.getApplication(); var tasks = AppForgeApkStore.taskDirectory(app);
    var id = UUID.randomUUID(); Files.createDirectories(tasks.resolve(id.toString()));
    var history = new AppForgeHarnessHistory(new JvmBackupFileSystem(), tasks.toFile());
    history.beginDetailed(id, OTHER, "apk-ad-removal", AppForgeHarnessHistory.documentVersion(OTHER), 1);
    history.advance(id, Phase.PLAN_READY, "", OTHER); history.advance(id, Phase.APPROVED, "", "");
    history.advance(id, Phase.PATCHING, "", ""); history.advance(id, Phase.BUILDING, "", "");
    history.advance(id, Phase.SIGNING, "", ""); history.advance(id, Phase.VERIFIED, "", "");
    history.signed(id, OTHER, new AppForgeHarnessHistory.Output(target, FINGERPRINT));
    return id;
  }
  private static void check(String fingerprint) throws Exception {
    var app = RuntimeEnvironment.getApplication();
    var identity = new AppForgeSigningIdentity(app, new AppForgeSigningCompatibility(app, new JvmBackupFileSystem()));
    var method = AppForgeSigningIdentity.class.getDeclaredMethod("requireCompatible", String.class); method.setAccessible(true);
    try { method.invoke(identity, fingerprint); }
    catch (java.lang.reflect.InvocationTargetException failure) { throw (Exception) failure.getCause(); }
  }
  @Test public void aRecordedGenericVariantRejectsAnIncompatibleRestoredSignerBeforeKeyImport() throws Exception {
    signed(DYNAMIC); installed(DYNAMIC);
    assertNotNull(RuntimeEnvironment.getApplication().getPackageManager().getPackageInfo(DYNAMIC, android.content.pm.PackageManager.GET_SIGNING_CERTIFICATES).signingInfo);
    var failure = assertThrows(IOException.class, () -> check(OTHER));
    assertEquals("cause: " + failure.getCause(), "APPFORGE_SIGNER_INSTALLED_CONFLICT", failure.getMessage());
  }
  @Test public void matchingGenericCertificatePassesWithoutWritingIdentityOrChangingTheHistory() throws Exception {
    var id = signed(DYNAMIC); installed(DYNAMIC);
    var dir = AppForgeApkStore.taskDirectory(RuntimeEnvironment.getApplication()).resolve(id.toString());
    byte[] before = Files.readAllBytes(dir.resolve("harness-history.json"));
    check(FINGERPRINT);
    assertArrayEquals(before, Files.readAllBytes(dir.resolve("harness-history.json")));
    assertFalse(Files.exists(RuntimeEnvironment.getApplication().getNoBackupFilesDir().toPath().resolve("appforge-signing-identity.dshasigner")));
  }
  @Test public void currentPackageCertificateWinsOverAStaleTaskCertificate() throws Exception {
    signed(DYNAMIC);
    byte[] current = "owned replacement installed certificate".getBytes(java.nio.charset.StandardCharsets.UTF_8);
    installed(DYNAMIC, current);
    assertEquals("APPFORGE_SIGNER_INSTALLED_CONFLICT", assertThrows(IOException.class, () -> check(FINGERPRINT)).getMessage());
    check(AppForgeFixturePatch.digest(current));
  }
  @Test public void oldFixedTargetsRemainProtectedEvenWhenTaskHistoryIsBroken() throws Exception {
    var id = signed(DYNAMIC);
    var file = AppForgeApkStore.taskDirectory(RuntimeEnvironment.getApplication()).resolve(id.toString()).resolve("harness-history.json");
    Files.writeString(file, "broken historical record");
    for (String target : java.util.List.of(AppForgeHarnessJob.LEGACY_TARGET, AppForgeHarnessJob.STANDARD_TARGET,
        AppForgeHarnessJob.LABEL_TARGET, AppForgeFixturePatch.INSTALL_PACKAGE)) installed(target);
    assertEquals("APPFORGE_SIGNER_INSTALLED_CONFLICT", assertThrows(IOException.class, () -> check(OTHER)).getMessage());
  }
  @Test public void uninstalledOutputsAndUnrecordedSuffixesDoNotRestrictAnUnrelatedRestore() throws Exception {
    signed(DYNAMIC);
    installed("org.unrelated.appforge");
    check(OTHER);
  }
  @Test public void emptyAndUnpublishedTaskDirectoriesDoNotRequireAContainerOrCreateState() throws Exception {
    var app = RuntimeEnvironment.getApplication();
    assertFalse(Files.exists(app.getNoBackupFilesDir().toPath().resolve("appforge")));
    check(OTHER);
    assertFalse(Files.exists(app.getNoBackupFilesDir().toPath().resolve("appforge")));
    var tasks = AppForgeApkStore.taskDirectory(app);
    Files.createDirectories(tasks.resolve(UUID.randomUUID().toString()));
    Files.createDirectories(tasks.resolve(".staging-owned-incomplete"));
    check(OTHER);
  }
  @Test public void unsignedActiveTasksAreNotRecoveredOrChangedByTheRestoreCheck() throws Exception {
    var app = RuntimeEnvironment.getApplication(); var tasks = AppForgeApkStore.taskDirectory(app);
    var id = UUID.randomUUID(); Files.createDirectories(tasks.resolve(id.toString()));
    var history = new AppForgeHarnessHistory(new JvmBackupFileSystem(), tasks.toFile());
    history.beginDetailed(id, OTHER, "apk-ad-removal", AppForgeHarnessHistory.documentVersion(OTHER), 1);
    byte[] before = Files.readAllBytes(tasks.resolve(id.toString()).resolve("harness-history.json"));
    check(OTHER);
    assertEquals(Phase.ANALYZING, history.read(id).latest().phase());
    assertArrayEquals(before, Files.readAllBytes(tasks.resolve(id.toString()).resolve("harness-history.json")));
  }
  @Test public void aCorruptKnownRecordFailsExplicitlyBeforeIdentityWrite() throws Exception {
    var id = signed(DYNAMIC); var app = RuntimeEnvironment.getApplication();
    var file = AppForgeApkStore.taskDirectory(app).resolve(id.toString()).resolve("harness-history.json");
    Files.writeString(file, "corrupt record");
    assertEquals(AppForgeSigningIdentity.TASK_RECORDS_INVALID, assertThrows(IOException.class, () -> check(OTHER)).getMessage());
    assertFalse(Files.exists(app.getNoBackupFilesDir().toPath().resolve("appforge-signing-identity.dshasigner")));
    assertEquals("corrupt record", Files.readString(file));
  }
  @Test public void aGenericSignedRecordMissingItsOutputFailsWithoutBreakingTheOlderOptionalField() throws Exception {
    var id = signed(DYNAMIC); var app = RuntimeEnvironment.getApplication();
    var directory = AppForgeApkStore.taskDirectory(app).resolve(id.toString());
    var file = directory.resolve("harness-history.json");
    var fields = com.deepseekharness.app.backup.BackupJson.read(Files.readAllBytes(file), 16384);
    fields.remove("output");
    Files.write(file, com.deepseekharness.app.backup.BackupJson.write(fields, 16384));
    Files.write(directory.resolve(AppForgeGeneralJob.STATE), new byte[] {1});
    assertEquals(AppForgeSigningIdentity.TASK_RECORDS_INVALID, assertThrows(IOException.class, () -> check(OTHER)).getMessage());
    Files.delete(directory.resolve(AppForgeGeneralJob.STATE));
    // 旧固定夹具的历史格式没有必需的 output，仍由原四个固定包名保护。
    check(OTHER);
  }
}
