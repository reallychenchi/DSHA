package com.deepseekharness.app.appforge;

import static org.junit.Assert.*;

import android.app.Activity;
import com.deepseekharness.app.appforge.AppForgeHarnessInstall.Outcome;
import com.deepseekharness.app.appforge.AppForgeHarnessInstall.Receipt;
import com.deepseekharness.app.appforge.AppForgeHarnessInstall.RuntimeCheck;
import com.deepseekharness.app.appforge.AppForgeHarnessInstall.RuntimeResult;
import com.deepseekharness.app.backup.JvmBackupFileSystem;
import java.util.List;
import java.util.UUID;
import org.junit.Rule;
import org.junit.Test;
import org.junit.rules.TemporaryFolder;

public class AppForgeHarnessInstallTest {
  @Test public void generalReceiptRequiresTheSameSignedTaskTargetAndArtifactAcrossRestart() throws Exception {
    UUID task = UUID.randomUUID();
    var dir = temp.newFolder(task.toString());
    var fs = new JvmBackupFileSystem();
    var store = new AppForgeHarnessInstall.Store(fs, dir);
    String target = "org.example.reader.appforge";
    var pending = new Receipt(task, UUID.randomUUID(), "harness-7.apk", APK, "", "",
        Outcome.PENDING, 10, 0, "", 0, 0, target);
    assertThrows(java.io.IOException.class, () -> store.write(pending));
    java.nio.file.Files.write(dir.toPath().resolve(AppForgeGeneralJob.STATE), new byte[] {1});
    var history = new AppForgeHarnessHistory(fs, temp.getRoot());
    history.beginDetailed(task, PRIOR, "apk-ad-removal", AppForgeHarnessHistory.documentVersion(PRIOR), 1);
    history.advance(task, AppForgeHarnessHistory.Phase.PLAN_READY, "", PRIOR);
    history.advance(task, AppForgeHarnessHistory.Phase.APPROVED, "", "");
    history.advance(task, AppForgeHarnessHistory.Phase.PATCHING, "", "");
    history.advance(task, AppForgeHarnessHistory.Phase.BUILDING, "", "");
    assertThrows(java.io.IOException.class, () -> store.write(pending));
    history.advance(task, AppForgeHarnessHistory.Phase.SIGNING, "", "");
    history.advance(task, AppForgeHarnessHistory.Phase.VERIFIED, "", "");
    history.signed(task, APK, new AppForgeHarnessHistory.Output(target, PRIOR));
    store.write(pending);
    assertEquals(pending, new AppForgeHarnessInstall.Store(fs, dir).read(task, pending.attempt()));
    var wrongDigest = new Receipt(task, UUID.randomUUID(), "harness-8.apk", PRIOR, "", "",
        Outcome.PENDING, 10, 0, "", 0, 0, target);
    assertThrows(java.io.IOException.class, () -> store.write(wrongDigest));
    for (String invalid : List.of("org.example.reader", "org.other.appforge", AppForgeHarnessJob.STANDARD_TARGET)) {
      var wrongTarget = new Receipt(task, UUID.randomUUID(), "harness-8.apk", APK, "", "",
          Outcome.PENDING, 10, 0, "", 0, 0, invalid);
      assertThrows(java.io.IOException.class, () -> store.write(wrongTarget));
    }
    var cancelled = AppForgeHarnessInstall.resolve(pending, "", 0, Activity.RESULT_CANCELED, null, false, 20);
    store.write(cancelled);
    assertEquals(cancelled, new AppForgeHarnessInstall.Store(fs, dir).read(task, pending.attempt()));
    var file = dir.toPath().resolve("harness-install-" + pending.attempt() + ".json");
    var fields = com.deepseekharness.app.backup.BackupJson.read(java.nio.file.Files.readAllBytes(file), 4096);
    fields.put("expected", PRIOR);
    java.nio.file.Files.write(file, com.deepseekharness.app.backup.BackupJson.write(fields, 4096));
    assertThrows(java.io.IOException.class, () -> store.read(task, pending.attempt()));
  }
  private static final String APK = "a".repeat(64);
  private static final String PRIOR = "b".repeat(64);
  @Rule public TemporaryFolder temp = new TemporaryFolder();

  @Test
  public void colorOsMissingLibraryReturnWithoutDataCannotProveCancellation() throws Exception {
    // OPPO 真机：系统显示共享库丢失，但 Activity 回调是 0/null；旧实现误记为取消。
    UUID task = UUID.randomUUID();
    var pending = new Receipt(task, UUID.randomUUID(), "harness-1.apk", APK, "", "",
        Outcome.PENDING, 10, 0, "", 0, 0, AppForgeHarnessJob.STANDARD_TARGET);
    var unresolved = AppForgeHarnessInstall.resolve(pending, "", 0, Activity.RESULT_CANCELED,
        null, false, 20);
    assertEquals(Outcome.UNCONFIRMED, unresolved.outcome());
    assertEquals("0", unresolved.systemResult());
    assertNull(unresolved.installerStatus());
    assertNull(unresolved.runtimeCheck());
    var store = new AppForgeHarnessInstall.Store(new JvmBackupFileSystem(), temp.newFolder());
    store.write(unresolved);
    assertEquals(unresolved, store.read(task, pending.attempt()));
  }

  @Test
  public void zeroResultWithoutAnInstalledChangeIsUnconfirmedAndSuccessRequiresMatchingDigest() {
    UUID task = UUID.randomUUID();
    var same = new Receipt(task, UUID.randomUUID(), "harness-1.apk", APK, APK, "", Outcome.PENDING, 1, 0, "", 10, 0, AppForgeHarnessJob.LEGACY_TARGET);
    assertEquals(Outcome.UNCONFIRMED, AppForgeHarnessInstall.outcome(same, APK, 10, Activity.RESULT_CANCELED));
    assertEquals(Outcome.INSTALLED, AppForgeHarnessInstall.outcome(same, APK, 11, Activity.RESULT_CANCELED));
    assertEquals(Outcome.UNCONFIRMED, AppForgeHarnessInstall.outcome(same, PRIOR, 10, Activity.RESULT_OK));
    assertEquals(Outcome.INSTALLED, AppForgeHarnessInstall.outcome(same, APK, 10, Activity.RESULT_OK));
    var update = new Receipt(task, UUID.randomUUID(), "harness-2.apk", APK, PRIOR, "", Outcome.PENDING, 2, 0, "", 10, 0, AppForgeHarnessJob.LEGACY_TARGET);
    assertEquals(Outcome.INSTALLED, AppForgeHarnessInstall.outcome(update, APK, 11, Activity.RESULT_CANCELED));
    assertEquals(Outcome.FAILED, AppForgeHarnessInstall.outcome(update, PRIOR, 10, Activity.RESULT_FIRST_USER));
  }

  @Test
  public void restartingRetainsSeparatePendingAndCancelledAttempts() throws Exception {
    UUID task = UUID.randomUUID();
    var dir = temp.newFolder();
    var store = new AppForgeHarnessInstall.Store(new JvmBackupFileSystem(), dir);
    var first = new Receipt(task, UUID.randomUUID(), "harness-1.apk", APK, PRIOR, PRIOR, Outcome.CANCELLED, 1, 2, "0", 10, 10, AppForgeHarnessJob.LEGACY_TARGET);
    var next = new Receipt(task, UUID.randomUUID(), "harness-2.apk", APK, PRIOR, "", Outcome.PENDING, 3, 0, "", 10, 0, AppForgeHarnessJob.LEGACY_TARGET);
    store.write(first);
    store.write(next);
    var reopened = new AppForgeHarnessInstall.Store(new JvmBackupFileSystem(), dir);
    assertEquals(List.of(first, next), reopened.list(task));
    var done = new Receipt(task, next.attempt(), next.cache(), APK, PRIOR, APK, Outcome.INSTALLED, 3, 4, "-1", 10, 11, AppForgeHarnessJob.LEGACY_TARGET);
    reopened.write(done);
    assertEquals(List.of(first, done), store.list(task));
  }

  @Test
  public void retainsTargetAcrossRestartAndDefaultsOnlyOldReceiptsToLegacy() throws Exception {
    UUID task = UUID.randomUUID();
    var dir = temp.newFolder();
    var store = new AppForgeHarnessInstall.Store(new JvmBackupFileSystem(), dir);
    var pending = new Receipt(task, UUID.randomUUID(), "harness-1.apk", APK, "", "",
        Outcome.PENDING, 1, 0, "", 0, 0, AppForgeHarnessJob.STANDARD_TARGET);
    store.write(pending);
    assertEquals(pending, store.read(task, pending.attempt()));

    var path = dir.toPath().resolve("harness-install-" + pending.attempt() + ".json");
    var json = com.deepseekharness.app.backup.BackupJson.read(java.nio.file.Files.readAllBytes(path), 4096);
    json.put("targetPackage", AppForgeHarnessJob.SOURCE);
    java.nio.file.Files.write(path, com.deepseekharness.app.backup.BackupJson.write(json, 4096));
    assertThrows(java.io.IOException.class, () -> store.read(task, pending.attempt()));

    json.remove("targetPackage");
    java.nio.file.Files.write(path, com.deepseekharness.app.backup.BackupJson.write(json, 4096));
    assertEquals(AppForgeHarnessJob.LEGACY_TARGET, store.read(task, pending.attempt()).targetPackage());
  }

  @Test
  public void failureStatusSurvivesRestartWithoutChangingOutcomeRules() throws Exception {
    UUID task = UUID.randomUUID();
    var pending = new Receipt(task, UUID.randomUUID(), "harness-1.apk", APK, PRIOR, "",
        Outcome.PENDING, 1, 0, "", 10, 0, AppForgeHarnessJob.STANDARD_TARGET);
    var failed = AppForgeHarnessInstall.resolve(pending, PRIOR, 10, Activity.RESULT_FIRST_USER,
        -4, false, 20);
    var dir = temp.newFolder();
    var fs = new JvmBackupFileSystem();
    new AppForgeHarnessInstall.Store(fs, dir).write(failed);
    assertEquals(failed, new AppForgeHarnessInstall.Store(fs, dir).read(task, pending.attempt()));
    assertEquals(Outcome.FAILED, failed.outcome());
    assertEquals("1", failed.systemResult());
    assertEquals(Integer.valueOf(-4), failed.installerStatus());

    var cancelled = AppForgeHarnessInstall.resolve(pending, PRIOR, 10, Activity.RESULT_CANCELED,
        -4, false, 20);
    assertEquals(Outcome.UNCONFIRMED, cancelled.outcome());
    assertNull(cancelled.installerStatus());
    var installed = AppForgeHarnessInstall.resolve(pending, APK, 11, Activity.RESULT_FIRST_USER,
        -4, false, 20);
    assertEquals(Outcome.INSTALLED, installed.outcome());
    assertNull(installed.installerStatus());
    var missing = AppForgeHarnessInstall.resolve(pending, PRIOR, 10, Activity.RESULT_FIRST_USER,
        0, false, 20);
    assertEquals(Outcome.FAILED, missing.outcome());
    assertNull(missing.installerStatus());
  }

  @Test
  public void runtimeObservationIsBoundToInstalledBytesAndUpdateTime() throws Exception {
    UUID task = UUID.randomUUID();
    UUID attempt = UUID.randomUUID();
    var check = new RuntimeCheck(RuntimeResult.EFFECT_PASSED, 50);
    var installed = new Receipt(task, attempt, "harness-1.apk", APK, "", APK,
        Outcome.INSTALLED, 20, 30, "-1", 0, 25, AppForgeHarnessJob.STANDARD_TARGET, check);
    var dir = temp.newFolder();
    var fs = new JvmBackupFileSystem();
    var store = new AppForgeHarnessInstall.Store(fs, dir);
    store.write(installed);
    assertEquals(installed, new AppForgeHarnessInstall.Store(fs, dir).read(task, attempt));
    assertTrue(AppForgeHarnessInstall.matchesInstallation(installed, APK, 25));
    assertFalse(AppForgeHarnessInstall.matchesInstallation(installed, PRIOR, 25));
    assertFalse(AppForgeHarnessInstall.matchesInstallation(installed, APK, 26));
    assertFalse(AppForgeHarnessInstall.matchesInstallation(installed, "", 0));

    var cancelled = new Receipt(task, attempt, "harness-1.apk", APK, APK, APK,
        Outcome.CANCELLED, 20, 30, "0", 25, 25, AppForgeHarnessJob.STANDARD_TARGET, check);
    assertFalse(AppForgeHarnessInstall.matchesInstallation(cancelled, APK, 25));
    assertThrows(java.io.IOException.class, () -> store.write(cancelled));
    assertEquals(installed, store.read(task, attempt));
  }

  @Test
  public void lostCallbackRequiresMatchingBytesAndEvidenceOfNewInstallation() {
    UUID task = UUID.randomUUID();
    var same = new Receipt(task, UUID.randomUUID(), "harness-1.apk", APK, APK, "",
        Outcome.PENDING, 20, 0, "", 10, 0, AppForgeHarnessJob.LEGACY_TARGET);
    assertEquals(Outcome.UNCONFIRMED, AppForgeHarnessInstall.recoveredOutcome(same, APK, 10));
    assertEquals(Outcome.UNCONFIRMED, AppForgeHarnessInstall.recoveredOutcome(same, APK, 19));
    assertEquals(Outcome.INSTALLED, AppForgeHarnessInstall.recoveredOutcome(same, APK, 21));
    var fresh = new Receipt(task, UUID.randomUUID(), "harness-2.apk", APK, "", "",
        Outcome.PENDING, 20, 0, "", 0, 0, AppForgeHarnessJob.LEGACY_TARGET);
    assertEquals(Outcome.UNCONFIRMED, AppForgeHarnessInstall.recoveredOutcome(fresh, "", 0));
    assertEquals(Outcome.UNCONFIRMED, AppForgeHarnessInstall.recoveredOutcome(fresh, PRIOR, 21));
    assertEquals(Outcome.INSTALLED, AppForgeHarnessInstall.recoveredOutcome(fresh, APK, 21));
  }
}
