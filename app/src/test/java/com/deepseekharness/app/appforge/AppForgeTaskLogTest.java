package com.deepseekharness.app.appforge;

import static org.junit.Assert.*;

import com.deepseekharness.app.appforge.AppForgeHarnessHistory.Phase;
import com.deepseekharness.app.appforge.AppForgeHarnessHistory.Event;
import com.deepseekharness.app.appforge.AppForgeHarnessHistory.Task;
import com.deepseekharness.app.appforge.AppForgeHarnessInstall.Outcome;
import com.deepseekharness.app.backup.BackupJson;
import com.deepseekharness.app.backup.JvmBackupFileSystem;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import org.junit.Rule;
import org.junit.Test;
import org.junit.rules.TemporaryFolder;

public class AppForgeTaskLogTest {
  @Rule public TemporaryFolder temp = new TemporaryFolder();
  private static final String INPUT = "a".repeat(64);
  private static final String ARTIFACT = "b".repeat(64);
  private static final String SIGNER = "f".repeat(64);
  private static final String VERSION = AppForgeHarnessHistory.documentVersion("e".repeat(64));
  private static final Map<String, ?> SOURCE = Map.of(
      "packageName", AppForgeHarnessJob.SOURCE, "versionCode", 1L,
      "signerSha256", List.of("d".repeat(64)), "origin", AppForgeApkStore.INSTALLED,
      "apk", "/data/user/0/private/input/base.apk", "versionName", "private-fixture");

  @Test
  public void exportsAllStagesAndInstallReceiptsWithoutPrivateFields() throws Exception {
    UUID task = UUID.randomUUID();
    var dir = temp.newFolder(task.toString());
    var fs = new JvmBackupFileSystem();
    var history = new AppForgeHarnessHistory(fs, temp.getRoot());
    history.begin(task, INPUT, "apk-ad-removal", VERSION);
    history.advance(task, Phase.REVIEW, "", "c".repeat(64));
    history.advance(task, Phase.BUILDING, "", "");
    history.signed(task, ARTIFACT, new AppForgeHarnessHistory.Output(AppForgeHarnessJob.LEGACY_TARGET, SIGNER));
    var file = dir.toPath().resolve("harness-history.json");
    var internal = BackupJson.read(Files.readAllBytes(file), 16384);
    internal.put("commandOutput", "Bearer private-fixture /data/user/0/private/path");
    Files.write(file, BackupJson.write(internal, 16384));

    var installs = new AppForgeHarnessInstall.Store(fs, dir);
    installs.write(new AppForgeHarnessInstall.Receipt(task, UUID.randomUUID(),
        "harness-872.apk", ARTIFACT, "", "", Outcome.CANCELLED, 10, 20, "0", 0, 0, AppForgeHarnessJob.LEGACY_TARGET));
    installs.write(new AppForgeHarnessInstall.Receipt(task, UUID.randomUUID(),
        "harness-873.apk", ARTIFACT, "", ARTIFACT, Outcome.INSTALLED, 30, 40, "-1", 0, 40,
        AppForgeHarnessJob.LEGACY_TARGET, new AppForgeHarnessInstall.RuntimeCheck(
            AppForgeHarnessInstall.RuntimeResult.STARTED, 50)));

    var report = AppForgeTaskLog.encode(history.read(task), installs.list(task), SOURCE);
    var json = BackupJson.read(report.bytes(), 16384);
    var stages = (List<?>) json.get("stages");
    var attempts = (List<?>) json.get("installationAttempts");
    assertEquals(4, stages.size());
    assertEquals(2, attempts.size());
    assertEquals(VERSION, json.get("skillVersion"));
    assertEquals(Map.of("packageName", AppForgeHarnessJob.LEGACY_TARGET, "sha256", ARTIFACT,
        "signerSha256", SIGNER), json.get("output"));
    assertEquals(Map.of("packageName", AppForgeHarnessJob.SOURCE, "versionCode", 1L,
        "origin", "installed", "signerSha256", List.of("d".repeat(64))), json.get("input"));
    assertEquals("REVIEW", ((Map<?, ?>) stages.get(1)).get("phase"));
    assertEquals("c".repeat(64), ((Map<?, ?>) stages.get(1)).get("sha256"));
    assertEquals("CANCELLED", ((Map<?, ?>) attempts.get(0)).get("outcome"));
    assertEquals("INSTALLED", ((Map<?, ?>) attempts.get(1)).get("outcome"));
    assertFalse(((Map<?, ?>) attempts.get(0)).containsKey("manualRuntimeCheck"));
    assertEquals(Map.of("result", "STARTED", "timeMs", 50L),
        ((Map<?, ?>) attempts.get(1)).get("manualRuntimeCheck"));
    String text = new String(report.bytes(), StandardCharsets.UTF_8);
    assertFalse(text.contains("private-fixture"));
    assertFalse(text.contains("/data/user"));
    assertFalse(text.contains("harness-872.apk"));
    assertArrayEquals(report.bytes(), AppForgeTaskLog.encode(history.read(task), installs.list(task), SOURCE).bytes());
    assertThrows(IOException.class, () -> AppForgeTaskLog.encode(history.read(task), List.of(
        new AppForgeHarnessInstall.Receipt(task, UUID.randomUUID(), "harness-999.apk", INPUT, "", "",
            Outcome.CANCELLED, 50, 60, "0", 0, 0, AppForgeHarnessJob.LEGACY_TARGET)), SOURCE));
    internal.remove("output");
    Files.write(file, BackupJson.write(internal, 16384));
    var legacy = AppForgeTaskLog.encode(history.read(task), installs.list(task), SOURCE);
    assertFalse(BackupJson.read(legacy.bytes(), 16384).containsKey("output"));
  }

  @Test
  public void failedTaskExportsStableCodeWithoutAnInstallAttempt() throws Exception {
    UUID task = UUID.randomUUID();
    temp.newFolder(task.toString());
    var history = new AppForgeHarnessHistory(new JvmBackupFileSystem(), temp.getRoot());
    history.begin(task, INPUT, "apk-ad-removal", VERSION);
    history.advance(task, Phase.FAILED, "APPFORGE_HARNESS_FAILED", "");
    var report = AppForgeTaskLog.encode(history.read(task), List.of(), SOURCE);
    assertEquals("FAILED", report.phase());
    assertEquals(2, report.stages());
    assertEquals(0, report.attempts());
    assertTrue(new String(report.bytes(), StandardCharsets.UTF_8).contains("APPFORGE_HARNESS_FAILED"));
  }

  @Test
  public void reportsKnownStageIntervalsAndOmitsClockRollbackAndInterruption() throws Exception {
    var task = new Task(UUID.randomUUID(), INPUT, "apk-ad-removal", "", List.of(
        new Event(Phase.ANALYZING, 100, "", ""), new Event(Phase.REVIEW, 160, "", "c".repeat(64)),
        new Event(Phase.BUILDING, 150, "", ""), new Event(Phase.INTERRUPTED, 400, "", "")), null);
    var legacySource = new java.util.HashMap<>(SOURCE);
    legacySource.remove("origin");
    var report = AppForgeTaskLog.encode(task, List.of(), legacySource);
    var json = BackupJson.read(report.bytes(), 16384);
    assertFalse(json.containsKey("skillVersion"));
    assertFalse(((Map<?, ?>) json.get("input")).containsKey("origin"));
    var stages = (List<?>) json.get("stages");
    assertEquals(60L, ((Map<?, ?>) stages.get(0)).get("durationToNextMs"));
    for (int i = 1; i < stages.size(); i++)
      assertFalse(((Map<?, ?>) stages.get(i)).containsKey("durationToNextMs"));
  }

  @Test
  public void sourceSnapshotMustMatchTaskAndInputDigest() throws Exception {
    UUID id = UUID.randomUUID();
    var root = temp.newFolder().toPath();
    Files.write(root.resolve("task.json"), BackupJson.write(Map.of("taskId", id.toString(), "sha256", INPUT), 4096));
    assertEquals(INPUT, AppForgeApkStore.boundMetadata(root, id, INPUT).get("sha256"));
    assertThrows(IOException.class, () -> AppForgeApkStore.boundMetadata(root, id, ARTIFACT));
    assertThrows(IOException.class, () -> AppForgeApkStore.boundMetadata(root, UUID.randomUUID(), INPUT));
  }
}
