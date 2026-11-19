package com.deepseekharness.app.appforge;

import static org.junit.Assert.*;
import com.deepseekharness.app.backup.BackupJson;
import com.deepseekharness.app.backup.JvmBackupFileSystem;
import com.deepseekharness.app.util.AppForgeToolReceipt;
import com.deepseekharness.app.util.AppForgeToolReceiptTest;
import com.deepseekharness.app.util.BoundedProcessRunner;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import org.junit.Rule;
import org.junit.Test;
import org.junit.rules.TemporaryFolder;

public class AppForgeToolReceiptsTest {
  @Rule public TemporaryFolder temporary = new TemporaryFolder();
  private record Fixture(AppForgeToolReceipts store, Path task, Path work, UUID taskId, UUID run, AppForgeToolReceipts.Ticket ticket) {}
  private Fixture fixture() throws Exception {
    return fixture(false);
  }
  private Fixture fixture(boolean python) throws Exception {
    Path task = temporary.newFolder().toPath(), work = temporary.newFolder().toPath(); UUID id = UUID.randomUUID(), run = UUID.randomUUID();
    Files.write(work.resolve("appforge-tool-receipts.mjs"), new byte[] {1});
    Files.write(work.resolve("appforge-general-harness.mjs"), new byte[] {2});
    Files.write(work.resolve(AppForgeToolReceipts.IDENTITIES), AppForgeToolReceiptTest.identities());
    if (python) Files.write(work.resolve("appforge_apk_analysis.py"), new byte[] {7});
    var store = new AppForgeToolReceipts(new JvmBackupFileSystem());
    var ticket = store.begin(task.toFile(), id, work.toFile(), run, "scan", AppForgeToolReceiptTest.INPUT, "appforge-general-harness.mjs");
    return new Fixture(store, task, work, id, run, ticket);
  }
  private void journal(Fixture value, boolean closed) throws Exception {
    Files.write(value.work.resolve("tool-receipts-scan.json"), AppForgeToolReceiptTest.journal(value.ticket.binding(), List.of(AppForgeToolReceiptTest.execution()), closed));
  }
  @Test public void capturedEvidenceSurvivesGuestWorkspaceRemovalAndPreviousRenameBoundary() throws Exception {
    var value = fixture(); journal(value, true); value.store.capture(value.ticket, BoundedProcessRunner.localCompletion("private output omitted"));
    for (var file : value.work.toFile().listFiles()) Files.delete(file.toPath()); Files.delete(value.work);
    var read = value.store.read(value.task.toFile(), value.taskId, AppForgeToolReceiptTest.INPUT);
    assertEquals("captured", read.get("status"));
    String json = new String(BackupJson.write(read, 1024 * 1024), java.nio.charset.StandardCharsets.UTF_8);
    assertTrue(json.contains("SUCCEEDED")); assertFalse(json.contains("private output") || json.contains(value.work.toString()));
    Path original = value.ticket.directory().toPath().resolve(value.ticket.name());
    Files.move(original, original.resolveSibling(original.getFileName() + ".previous"));
    assertEquals(read, value.store.read(value.task.toFile(), value.taskId, AppForgeToolReceiptTest.INPUT));
  }
  @Test public void oldRunnerAndPendingOrMissingEvidenceRemainUnknown() throws Exception {
    Path task = temporary.newFolder().toPath(), work = temporary.newFolder().toPath();
    var store = new AppForgeToolReceipts(new JvmBackupFileSystem()); UUID id = UUID.randomUUID();
    assertNull(store.begin(task.toFile(), id, work.toFile(), UUID.randomUUID(), "scan", AppForgeToolReceiptTest.INPUT, "appforge-general-harness.mjs"));
    assertEquals("unavailable", store.read(task.toFile(), id, AppForgeToolReceiptTest.INPUT).get("status"));
    var value = fixture(); assertEquals("incomplete", value.store.read(value.task.toFile(), value.taskId, AppForgeToolReceiptTest.INPUT).get("status"));
    assertEquals("APPFORGE_TOOL_RECEIPT_MISSING", assertThrows(java.io.IOException.class,
        () -> value.store.capture(value.ticket, null)).getMessage());
    var read = value.store.read(value.task.toFile(), value.taskId, AppForgeToolReceiptTest.INPUT);
    assertTrue(new String(BackupJson.write(read, 1024 * 1024)).contains("APPFORGE_TOOL_RECEIPT_MISSING"));
  }
  @Test public void maliciousGuestFieldsNeverGetCopiedOrExported() throws Exception {
    var value = fixture(); journal(value, true);
    Path raw = value.work.resolve("tool-receipts-scan.json"); var json = BackupJson.read(Files.readAllBytes(raw), AppForgeToolReceipt.LIMIT);
    json.put("apiKey", "sk-synthetic-private-value-/Users/private"); Files.write(raw, BackupJson.write(json, AppForgeToolReceipt.LIMIT));
    assertEquals("APPFORGE_TOOL_RECEIPT_INVALID", assertThrows(java.io.IOException.class,
        () -> value.store.capture(value.ticket, null)).getMessage());
    var read = value.store.read(value.task.toFile(), value.taskId, AppForgeToolReceiptTest.INPUT);
    assertEquals("incomplete", read.get("status"));
    String nativeFile = Files.readString(value.ticket.directory().toPath().resolve(value.ticket.name()));
    assertFalse(nativeFile.contains("sk-synthetic") || nativeFile.contains("/Users/private"));
    assertTrue(nativeFile.contains("APPFORGE_TOOL_RECEIPT_INVALID"));
  }
  @Test public void nativeTaskOrSourceMismatchIsNotReportedAsCaptured() throws Exception {
    var value = fixture(); journal(value, true); value.store.capture(value.ticket, null);
    assertEquals("incomplete", value.store.read(value.task.toFile(), UUID.randomUUID(), AppForgeToolReceiptTest.INPUT).get("status"));
    assertEquals("incomplete", value.store.read(value.task.toFile(), value.taskId, "e".repeat(64)).get("status"));
    assertThrows(java.io.IOException.class, () -> value.store.begin(value.task.toFile(), value.taskId, value.work.toFile(), value.run,
        "scan", AppForgeToolReceiptTest.INPUT, "appforge-general-harness.mjs"));
  }
  @Test public void receiptWriteFailureCannotReplaceTheOriginalToolOrCancellationFailure() throws Exception {
    var storage = new java.io.IOException("APPFORGE_TOOL_RECEIPT_CAPTURE_FAILED");
    var tool = new java.io.IOException("APPFORGE_PATCH_POSTCONDITION_FAILED");
    assertSame(tool, assertThrows(java.io.IOException.class, () -> AppForgeToolReceipts.complete(storage, () -> { throw tool; })));
    assertArrayEquals(new Throwable[] {storage}, tool.getSuppressed());
    assertSame(storage, assertThrows(java.io.IOException.class, () -> AppForgeToolReceipts.complete(storage, () -> "verified")));
    assertEquals("verified", AppForgeToolReceipts.complete(null, () -> "verified"));
    var cancellation = new AppForgeHarnessJob.Cancellation(); cancellation.request();
    var cancelled = assertThrows(AppForgeHarnessJob.Cancelled.class,
        () -> AppForgeToolReceipts.complete(storage, () -> { cancellation.check(); return "must not complete"; }));
    assertArrayEquals(new Throwable[] {storage}, cancelled.getSuppressed());
  }
  @Test public void newProtocolCannotPassWithAnUnfinishedJournal() throws Exception {
    var value = fixture(); journal(value, false);
    assertEquals("APPFORGE_TOOL_RECEIPT_INCOMPLETE", assertThrows(java.io.IOException.class,
        () -> value.store.capture(value.ticket, BoundedProcessRunner.localCompletion("unexpected incomplete protocol"))).getMessage());
    assertEquals("incomplete", value.store.read(value.task.toFile(), value.taskId, AppForgeToolReceiptTest.INPUT).get("status"));
  }
  @Test public void successfulPythonCallWithoutItsRuntimeVersionStopsTheNewTask() throws Exception {
    var value = fixture(true); var row = AppForgeToolReceiptTest.execution();
    row.put("tool", "python3"); row.put("artifactSha256", value.ticket.binding().pythonArtifacts().get("appforge_apk_analysis.py"));
    row.remove("version"); row.remove("versionSource"); row.put("warningCode", "APPFORGE_TOOL_VERSION_UNAVAILABLE");
    Files.write(value.work.resolve("tool-receipts-scan.json"), AppForgeToolReceiptTest.journal(value.ticket.binding(), List.of(row), true));
    assertEquals("APPFORGE_TOOL_VERSION_UNAVAILABLE", assertThrows(java.io.IOException.class,
        () -> value.store.capture(value.ticket, BoundedProcessRunner.localCompletion("tool returned zero"))).getMessage());
    String recorded = new String(BackupJson.write(value.store.read(value.task.toFile(), value.taskId, AppForgeToolReceiptTest.INPUT), 1024 * 1024));
    assertTrue(recorded.contains("APPFORGE_TOOL_VERSION_UNAVAILABLE"));
    assertFalse(recorded.contains("running-interpreter"));
  }
}
