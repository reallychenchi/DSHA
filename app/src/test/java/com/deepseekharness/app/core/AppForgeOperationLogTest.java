package com.deepseekharness.app.core;

import static org.junit.Assert.*;

import com.deepseekharness.app.backup.BackupJson;
import com.deepseekharness.app.backup.JvmBackupFileSystem;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.util.List;
import java.util.Map;
import org.junit.Rule;
import org.junit.Test;
import org.junit.rules.TemporaryFolder;

public class AppForgeOperationLogTest {
  @Rule public TemporaryFolder temp = new TemporaryFolder();
  private static final String OTHER = "11-09 12:00:00 [DSHA_OTHER] retain this\n";
  private static final String APPFORGE = "11-09 12:00:01 [APPFORGE_ACCESS_MODE] SUPERVISED\n";

  @Test
  public void exportKeepsFixedDetailsAndDropsFreeFormFields() throws Exception {
    var report = AppForgeOperationLog.report(OTHER + APPFORGE
        + "11-09 12:00:02 [APPFORGE_SCRIPT_APPROVED] operation=skill-script\n"
        + "11-09 12:00:03 [SKILL_ZIP_IO] Bearer test-fixture /data/user/0/private\n");
    var result = BackupJson.read(report.bytes(), 128 * 1024);
    assertEquals(3, report.entries());
    assertEquals(List.of(
        Map.of("localTime", "11-09 12:00:01", "code", "APPFORGE_ACCESS_MODE", "mode", "SUPERVISED"),
        Map.of("localTime", "11-09 12:00:02", "code", "APPFORGE_SCRIPT_APPROVED", "operation", "skill-script"),
        Map.of("localTime", "11-09 12:00:03", "code", "SKILL_ZIP_IO")), result.get("operations"));
    assertFalse(new String(report.bytes(), StandardCharsets.UTF_8).contains("test-fixture"));
  }

  @Test
  public void clearsOnlyAppForgeEntriesAndDoesNotResurfacePreviousActiveHistory() throws Exception {
    var fs = new JvmBackupFileSystem();
    var root = temp.getRoot();
    String unrelated = OTHER + "11-09 12:00:04 [DSHA_OTHER] text\u2028" + APPFORGE;
    // 真实记录边界只有 LF，消息内 Unicode 行分隔符不能伪装另一条日志。
    Files.writeString(root.toPath().resolve("diagnostic-events.txt.previous"), APPFORGE + unrelated);
    assertEquals(1, DiagnosticHistory.clearAppForge(fs, root));
    assertEquals(unrelated, DiagnosticHistory.read(fs, root));
    assertEquals(0, DiagnosticHistory.clearAppForge(fs, root));
    DiagnosticHistory.write(fs, root, "11-09 12:00:05 [DSHA_OTHER] next\n");
    assertEquals(unrelated + "11-09 12:00:05 [DSHA_OTHER] next\n", DiagnosticHistory.read(fs, root));
  }
}
