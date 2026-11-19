package com.deepseekharness.app.appforge;

import static org.junit.Assert.*;

import com.deepseekharness.app.appforge.AppForgeHarnessHistory.Phase;
import com.deepseekharness.app.backup.BackupJson;
import com.deepseekharness.app.backup.JvmBackupFileSystem;
import java.io.IOException;
import java.nio.file.Files;
import java.util.List;
import java.util.UUID;
import org.junit.Rule;
import org.junit.Test;
import org.junit.rules.TemporaryFolder;

public class AppForgeHarnessHistoryTest {
  @Test public void localAnalysisCanWaitForExplicitSendAfterColdStartButPlanningCannotReplay() throws Exception {
    UUID id = UUID.randomUUID();
    var dir = temp.newFolder(id.toString()).toPath();
    var history = new AppForgeHarnessHistory(new JvmBackupFileSystem(), temp.getRoot());
    history.beginDetailed(id, INPUT, "apk-ad-removal", AppForgeHarnessHistory.documentVersion(INPUT), 1);
    history.advance(id, Phase.ANALYSIS_READY, "", INPUT);
    assertNull(AppForgeHarnessJob.recoverPhase(dir, history.read(id).latest(), false));
    history.advance(id, Phase.PLANNING, "", "");
    assertEquals(Phase.INTERRUPTED, AppForgeHarnessJob.recoverPhase(dir, history.read(id).latest(), false));
    history.advance(id, Phase.INTERRUPTED, "", "");
    assertThrows(IOException.class, () -> history.advance(id, Phase.PLANNING, "", ""));
  }
  private static final String INPUT = "a".repeat(64);
  private static final String PLAN = "b".repeat(64);
  private static final String VERSION = AppForgeHarnessHistory.archiveVersion("c".repeat(64));
  @Rule public TemporaryFolder temp = new TemporaryFolder();

  @Test
  public void detailedPipelinePersistsRealBoundariesAndCannotSkipSigningOrReapprove() throws Exception {
    UUID id = UUID.randomUUID();
    var dir = temp.newFolder(id.toString());
    var store = new AppForgeHarnessHistory(new JvmBackupFileSystem(), temp.getRoot());
    long created = System.currentTimeMillis() - 100;
    store.beginDetailed(id, INPUT, "apk-ad-removal", VERSION, created);
    assertEquals(created, store.read(id).events().get(0).time());
    store.advance(id, Phase.PLAN_READY, "", PLAN);
    assertThrows(IOException.class, () -> store.advance(id, Phase.BUILDING, "", ""));
    store.advance(id, Phase.APPROVED, "", "");
    store.advance(id, Phase.PATCHING, "", "");
    assertThrows(IOException.class, () -> store.advance(id, Phase.PATCHING, "", ""));
    store.advance(id, Phase.BUILDING, "", "");
    var output = new AppForgeHarnessHistory.Output(AppForgeHarnessJob.STANDARD_TARGET, "f".repeat(64));
    assertThrows(IOException.class, () -> store.signed(id, INPUT, output));
    store.advance(id, Phase.SIGNING, "", "");
    assertEquals(Phase.INTERRUPTED, AppForgeHarnessJob.recoverPhase(dir.toPath(), store.read(id).latest(), false));
    store.advance(id, Phase.VERIFIED, "", "");
    store.signed(id, INPUT, output);
    var reopened = new AppForgeHarnessHistory(new JvmBackupFileSystem(), temp.getRoot()).read(id);
    assertEquals(List.of(Phase.CREATED, Phase.EXTRACTED, Phase.ANALYZING, Phase.PLAN_READY, Phase.APPROVED,
        Phase.PATCHING, Phase.BUILDING, Phase.SIGNING, Phase.VERIFIED, Phase.READY_TO_INSTALL),
        reopened.events().stream().map(AppForgeHarnessHistory.Event::phase).toList());
    assertEquals(PLAN, reopened.events().get(3).sha());
    assertNull(AppForgeHarnessJob.recoverPhase(dir.toPath(), reopened.latest(), false));
    assertThrows(IOException.class, () -> store.advance(id, Phase.APPROVED, "", ""));
  }

  @Test
  public void everyDetailedActiveStageRecoversWithoutReplayAndKeepsInput() throws Exception {
    var phases = List.of(Phase.PLAN_READY, Phase.APPROVED, Phase.PATCHING, Phase.BUILDING, Phase.SIGNING, Phase.VERIFIED);
    for (int end = 0; end < phases.size(); end++) {
      UUID id = UUID.randomUUID();
      var dir = temp.newFolder(id.toString());
      var store = new AppForgeHarnessHistory(new JvmBackupFileSystem(), temp.getRoot());
      store.beginDetailed(id, INPUT, "apk-ad-removal", VERSION, 100);
      for (int n = 0; n <= end; n++) store.advance(id, phases.get(n), "", n == 0 ? PLAN : "");
      if (end == 0) {
        assertNull(AppForgeHarnessJob.recoverPhase(dir.toPath(), store.read(id).latest(), true));
        var decision = dir.toPath().resolve(AppForgeHarnessJob.DECISION);
        Files.writeString(decision, "CANCELLED\n" + PLAN);
        assertEquals(Phase.CANCELLED, AppForgeHarnessJob.recoverPhase(dir.toPath(), store.read(id).latest(), false));
        Files.delete(decision);
      }
      var recovered = AppForgeHarnessJob.recoverPhase(dir.toPath(), store.read(id).latest(), false);
      assertEquals(Phase.INTERRUPTED, recovered);
      store.advance(id, recovered, "", "");
      assertEquals(INPUT, store.read(id).inputSha());
      assertNull(store.read(id).output());
      assertThrows(IOException.class, () -> store.advance(id, Phase.APPROVED, "", ""));
    }
  }

  @Test
  public void onlyManagedBuildProgressCanAdvanceThePipeline() throws Exception {
    assertNull(AppForgeHarnessJob.progressPhase("ordinary output"));
    assertEquals(Phase.PATCHING, AppForgeHarnessJob.progressPhase("APPFORGE_HARNESS_STAGE PATCHING"));
    assertEquals(Phase.BUILDING, AppForgeHarnessJob.progressPhase("APPFORGE_HARNESS_STAGE BUILDING"));
    for (String unsafe : List.of("APPROVED", "READY_TO_INSTALL", "BUILDING extra", "BUILDING\nSIGNING"))
      assertThrows(IOException.class, () -> AppForgeHarnessJob.progressPhase("APPFORGE_HARNESS_STAGE " + unsafe));
  }

  @Test
  public void reopeningInterruptedBuildPreservesApprovalHistoryAndRejectsReplay() throws Exception {
    UUID id = UUID.randomUUID();
    temp.newFolder(id.toString());
    var store = new AppForgeHarnessHistory(new JvmBackupFileSystem(), temp.getRoot());
    store.begin(id, INPUT, "apk-ad-removal", VERSION);
    store.advance(id, Phase.REVIEW, "", PLAN);
    store.advance(id, Phase.BUILDING, "", "");
    assertThrows(IOException.class, () -> store.signed(id, INPUT,
        new AppForgeHarnessHistory.Output(AppForgeHarnessJob.LEGACY_TARGET, "/private/key")));
    var reopened = new AppForgeHarnessHistory(new JvmBackupFileSystem(), temp.getRoot());
    assertEquals(Phase.BUILDING, reopened.read(id).latest().phase());
    reopened.advance(id, Phase.INTERRUPTED, "", "");
    assertEquals(INPUT, reopened.read(id).inputSha());
    assertEquals(VERSION, reopened.read(id).skillVersion());
    assertEquals(List.of(Phase.ANALYZING, Phase.REVIEW, Phase.BUILDING, Phase.INTERRUPTED),
        reopened.read(id).events().stream().map(AppForgeHarnessHistory.Event::phase).toList());
    assertEquals(PLAN, reopened.read(id).events().get(1).sha());
    assertThrows(IOException.class, () -> reopened.advance(id, Phase.BUILDING, "", ""));
    assertThrows(IOException.class, () -> reopened.advance(id, Phase.READY_TO_INSTALL, "", "c".repeat(64)));
    assertThrows(IOException.class, () -> reopened.begin(id, INPUT, "apk-ad-removal", VERSION));
  }

  @Test
  public void coldReviewBecomesInterruptedAndKeepsTheUnapprovedPlanDigest() throws Exception {
    UUID id = UUID.randomUUID();
    var dir = temp.newFolder(id.toString()).toPath();
    var store = new AppForgeHarnessHistory(new JvmBackupFileSystem(), temp.getRoot());
    store.begin(id, INPUT, "apk-ad-removal", VERSION);
    store.advance(id, Phase.REVIEW, "", PLAN);
    var review = store.read(id).latest();
    assertNull(AppForgeHarnessJob.recoverPhase(dir, review, true));
    var decision = dir.resolve(AppForgeHarnessJob.DECISION);
    Files.writeString(decision, "CANCELLED\n" + PLAN);
    assertEquals(Phase.CANCELLED, AppForgeHarnessJob.recoverPhase(dir, review, false));
    Files.writeString(decision, "CANCELLED\n" + INPUT);
    var recovered = AppForgeHarnessJob.recoverPhase(dir, review, false);
    assertEquals(Phase.INTERRUPTED, recovered);
    store.advance(id, recovered, "", "");
    assertNull(AppForgeHarnessJob.recoverPhase(dir, store.read(id).latest(), false));
    assertEquals(INPUT, store.read(id).inputSha());
    assertEquals(PLAN, store.read(id).events().get(1).sha());
    assertNull(store.read(id).output());
    assertThrows(IOException.class, () -> store.advance(id, Phase.BUILDING, "", ""));
  }

  @Test
  public void legacyTaskKeepsVersionUnknownOnRecoveryAndRejectsInvalidVersion() throws Exception {
    UUID id = UUID.randomUUID();
    var dir = temp.newFolder(id.toString());
    var store = new AppForgeHarnessHistory(new JvmBackupFileSystem(), temp.getRoot());
    assertThrows(IOException.class, () -> store.begin(id, INPUT, "apk-ad-removal", "/private/skill"));
    store.begin(id, INPUT, "apk-ad-removal", VERSION);
    var file = dir.toPath().resolve("harness-history.json");
    var fields = BackupJson.read(Files.readAllBytes(file), 16384);
    fields.put("skillVersion", "/private/skill");
    Files.write(file, BackupJson.write(fields, 16384));
    assertThrows(IOException.class, () -> store.read(id));
    fields.remove("skillVersion");
    Files.write(file, BackupJson.write(fields, 16384));
    store.advance(id, Phase.INTERRUPTED, "", "");
    assertEquals("", store.read(id).skillVersion());
    assertFalse(BackupJson.read(Files.readAllBytes(file), 16384).containsKey("skillVersion"));
  }
}
