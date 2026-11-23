package com.deepseekharness.app.appforge;

import static org.junit.Assert.*;
import com.deepseekharness.app.backup.BackupFileSystem;
import com.deepseekharness.app.backup.BackupJson;
import com.deepseekharness.app.backup.JvmBackupFileSystem;
import com.deepseekharness.app.util.AppForgeFixturePatch;
import java.io.File;
import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.atomic.AtomicInteger;
import org.junit.Rule;
import org.junit.Test;
import org.junit.rules.TemporaryFolder;

/** 文件/结果合同使用自有 stub action；真实 apksig 另做宿主及真机验证。 */
public class AppForgeSigningEvidenceTest {
  @Rule public TemporaryFolder temporary = new TemporaryFolder();
  private static final String INPUT = "a".repeat(64), PLAN = "b".repeat(64), SIGNER = "c".repeat(64), TARGET = "org.example.reader.appforge";
  private record Fixture(Path task, Path unsigned, Path signed, UUID id, AppForgeSigningEvidence store) {}
  private Fixture fixture(BackupFileSystem fs) throws Exception {
    Path task = temporary.newFolder().toPath(); Files.createDirectory(task.resolve("harness-output"));
    Path unsigned = task.resolve("harness-output/unsigned.apk"), signed = task.resolve("harness-output/signed.apk");
    Files.writeString(unsigned, "owned stub unsigned bytes");
    return new Fixture(task, unsigned, signed, UUID.randomUUID(), new AppForgeSigningEvidence(fs));
  }
  private AppForgeSigning.HarnessSignature stub(Fixture fixture) throws Exception {
    byte[] bytes = "owned stub signed bytes; not APK acceptance".getBytes(java.nio.charset.StandardCharsets.UTF_8);
    Files.write(fixture.signed, bytes); return new AppForgeSigning.HarnessSignature(AppForgeFixturePatch.digest(bytes), SIGNER);
  }
  private Map<String, ?> plan() { return Map.of("sha256", PLAN, "targetPackage", TARGET, "recipe", "appforge-structured-v2"); }
  private AppForgeHarnessHistory.Task history(Fixture f, AppForgeSigning.HarnessSignature result) {
    return new AppForgeHarnessHistory.Task(f.id, INPUT, "apk-ad-removal", "", List.of(new AppForgeHarnessHistory.Event(
        result == null ? AppForgeHarnessHistory.Phase.SIGNING : AppForgeHarnessHistory.Phase.READY_TO_INSTALL, 1, "", result == null ? "" : result.apkSha256())),
        result == null ? null : new AppForgeHarnessHistory.Output(TARGET, result.signerSha256()));
  }
  @Test public void stubIoResultIsBoundAndOldTaskRemainsUnknownWithoutReexecution() throws Exception {
    var f = fixture(new JvmBackupFileSystem());
    assertEquals("unavailable", f.store.read(f.task.toFile(), history(f, null), Map.of("versionCode", 7L), plan()).get("status"));
    var result = f.store.execute(f.task.toFile(), f.id, INPUT, PLAN, TARGET, 7, true, () -> stub(f));
    var read = f.store.read(f.task.toFile(), history(f, result), Map.of("versionCode", 7L), plan());
    assertEquals("captured", read.get("status"));
    var dependency = (Map<?, ?>) ((Map<?, ?>) read.get("operation")).get("dependency");
    assertEquals(com.deepseekharness.app.BuildConfig.APPFORGE_APK_SIGNING_SOURCE_SHA256,
        dependency.get("apkSigningSourceSha256"));
    String json = new String(BackupJson.write(read, 32768), java.nio.charset.StandardCharsets.UTF_8);
    assertTrue(json.contains("SUCCEEDED")); assertFalse(json.contains(f.task.toString()) || json.contains("exitCode") || json.contains("owned stub signed"));
    var calls = new AtomicInteger();
    assertThrows(IOException.class, () -> f.store.execute(f.task.toFile(), f.id, INPUT, PLAN, TARGET, 7, true, () -> { calls.incrementAndGet(); return result; }));
    assertEquals(0, calls.get());
    Path record = f.task.resolve(AppForgeSigningEvidence.FILE); Files.move(record, record.resolveSibling(AppForgeSigningEvidence.FILE + ".previous"));
    assertEquals(read, f.store.read(f.task.toFile(), history(f, result), Map.of("versionCode", 7L), plan()));
  }
  @Test public void inputMutationCannotBeRecordedAsSuccess() throws Exception {
    var f = fixture(new JvmBackupFileSystem());
    assertEquals("APPFORGE_NATIVE_SIGNING_INPUT_CHANGED", assertThrows(IOException.class,
        () -> f.store.execute(f.task.toFile(), f.id, INPUT, PLAN, TARGET, 7, true, () -> { var result = stub(f); Files.writeString(f.unsigned, "changed"); return result; })).getMessage());
    String raw = Files.readString(f.task.resolve(AppForgeSigningEvidence.FILE));
    assertTrue(raw.contains("FAILED")); assertFalse(raw.contains("SUCCEEDED"));
  }
  @Test public void wrongApprovedPlanOrOutputCannotBeProjectedAsThisTask() throws Exception {
    var f = fixture(new JvmBackupFileSystem()); var result = f.store.execute(f.task.toFile(), f.id, INPUT, PLAN, TARGET, 7, true, () -> stub(f));
    assertEquals("unverified", f.store.read(f.task.toFile(), history(f, result), Map.of("versionCode", 7L),
        Map.of("sha256", "d".repeat(64), "targetPackage", TARGET, "recipe", "appforge-structured-v2")).get("status"));
    var other = new AppForgeSigning.HarnessSignature("f".repeat(64), SIGNER);
    assertEquals("unverified", f.store.read(f.task.toFile(), history(f, other), Map.of("versionCode", 7L), plan()).get("status"));
  }
  @Test public void rawApiFailureIsNotCopiedAndPersistenceFailureDoesNotReplaceItsCause() throws Exception {
    var fs = new JvmBackupFileSystem() { int writes;
      @Override public void atomic(File directory, String name, byte[] bytes) throws IOException {
        if (++writes == 2) throw new IOException("owned persistence fault"); super.atomic(directory, name, bytes);
      }
    };
    var f = fixture(fs); var original = new IOException("private sk-synthetic-/Users/private");
    assertSame(original, assertThrows(IOException.class,
        () -> f.store.execute(f.task.toFile(), f.id, INPUT, PLAN, TARGET, 7, true, () -> { throw original; })));
    assertEquals("APPFORGE_NATIVE_SIGNING_RECEIPT_WRITE_FAILED", original.getSuppressed()[0].getMessage());
    String raw = Files.readString(f.task.resolve(AppForgeSigningEvidence.FILE));
    assertTrue(raw.contains("UNFINISHED")); assertFalse(raw.contains("sk-synthetic") || raw.contains("/Users/private"));
  }
  @Test public void resultCannotPassWhenItsFinalReceiptCannotBePersisted() throws Exception {
    var fs = new JvmBackupFileSystem() { int writes;
      @Override public void atomic(File directory, String name, byte[] bytes) throws IOException {
        if (++writes == 2) throw new IOException("owned persistence fault"); super.atomic(directory, name, bytes);
      }
    };
    var f = fixture(fs);
    assertEquals("APPFORGE_NATIVE_SIGNING_RECEIPT_WRITE_FAILED", assertThrows(IOException.class,
        () -> f.store.execute(f.task.toFile(), f.id, INPUT, PLAN, TARGET, 7, true, () -> stub(f))).getMessage());
  }
  @Test public void failedApiCallKeepsOnlyAStableErrorAndRemainsReadable() throws Exception {
    var f = fixture(new JvmBackupFileSystem());
    var original = new IOException("private sk-synthetic-/Users/private");
    assertSame(original, assertThrows(IOException.class,
        () -> f.store.execute(f.task.toFile(), f.id, INPUT, PLAN, TARGET, 7, true, () -> { throw original; })));
    var read = f.store.read(f.task.toFile(), history(f, null), Map.of("versionCode", 7L), plan());
    assertEquals("captured", read.get("status"));
    String json = new String(BackupJson.write(read, 32768), java.nio.charset.StandardCharsets.UTF_8);
    assertTrue(json.contains("APPFORGE_NATIVE_SIGNING_FAILED") && json.contains("FAILED"));
    assertFalse(json.contains("sk-synthetic") || json.contains("/Users/private"));
  }
  @Test public void startRecordFailurePreventsTheSigningApiFromRunning() throws Exception {
    var fs = new JvmBackupFileSystem() {
      @Override public void atomic(File directory, String name, byte[] bytes) throws IOException { throw new IOException("owned start fault"); }
    };
    var f = fixture(fs); var calls = new AtomicInteger();
    assertEquals("APPFORGE_NATIVE_SIGNING_RECEIPT_WRITE_FAILED", assertThrows(IOException.class,
        () -> f.store.execute(f.task.toFile(), f.id, INPUT, PLAN, TARGET, 7, true, () -> { calls.incrementAndGet(); return stub(f); })).getMessage());
    assertEquals(0, calls.get());
  }
}
