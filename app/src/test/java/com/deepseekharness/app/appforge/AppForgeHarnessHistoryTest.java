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
  private static final String INPUT = "a".repeat(64);
  private static final String PLAN = "b".repeat(64);
  private static final String VERSION = AppForgeHarnessHistory.archiveVersion("c".repeat(64));
  @Rule public TemporaryFolder temp = new TemporaryFolder();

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
