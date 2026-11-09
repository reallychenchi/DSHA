package com.deepseekharness.app.appforge;

import static org.junit.Assert.*;

import com.deepseekharness.app.appforge.AppForgeHarnessHistory.Phase;
import com.deepseekharness.app.backup.JvmBackupFileSystem;
import java.io.IOException;
import java.util.List;
import java.util.UUID;
import org.junit.Rule;
import org.junit.Test;
import org.junit.rules.TemporaryFolder;

public class AppForgeHarnessHistoryTest {
  private static final String INPUT = "a".repeat(64);
  private static final String PLAN = "b".repeat(64);
  @Rule public TemporaryFolder temp = new TemporaryFolder();

  @Test
  public void reopeningInterruptedBuildPreservesApprovalHistoryAndRejectsReplay() throws Exception {
    UUID id = UUID.randomUUID();
    temp.newFolder(id.toString());
    var store = new AppForgeHarnessHistory(new JvmBackupFileSystem(), temp.getRoot());
    store.begin(id, INPUT, "apk-ad-removal");
    store.advance(id, Phase.REVIEW, "", PLAN);
    store.advance(id, Phase.BUILDING, "", "");
    var reopened = new AppForgeHarnessHistory(new JvmBackupFileSystem(), temp.getRoot());
    assertEquals(Phase.BUILDING, reopened.read(id).latest().phase());
    reopened.advance(id, Phase.INTERRUPTED, "", "");
    assertEquals(INPUT, reopened.read(id).inputSha());
    assertEquals(List.of(Phase.ANALYZING, Phase.REVIEW, Phase.BUILDING, Phase.INTERRUPTED),
        reopened.read(id).events().stream().map(AppForgeHarnessHistory.Event::phase).toList());
    assertEquals(PLAN, reopened.read(id).events().get(1).sha());
    assertThrows(IOException.class, () -> reopened.advance(id, Phase.BUILDING, "", ""));
    assertThrows(IOException.class, () -> reopened.advance(id, Phase.READY_TO_INSTALL, "", "c".repeat(64)));
    assertThrows(IOException.class, () -> reopened.begin(id, INPUT, "apk-ad-removal"));
  }
}
