package com.deepseekharness.app.util;

import static org.junit.Assert.*;
import com.deepseekharness.app.backup.BackupJson;
import java.io.IOException;
import java.util.Map;
import java.util.UUID;
import org.junit.Test;

public class AppForgeNativeSigningReceiptTest {
  public static AppForgeNativeSigningReceipt.Binding binding() {
    return new AppForgeNativeSigningReceipt.Binding(UUID.randomUUID(), "a".repeat(64), "b".repeat(64), "org.example.reader.appforge", 7,
        "c".repeat(64), AppForgeNativeSigningReceipt.GENERAL_ALIGNMENT);
  }
  public static AppForgeNativeSigningReceipt.Identity identity() {
    return new AppForgeNativeSigningReceipt.Identity("9.1.1", "d".repeat(64), "e".repeat(64), "f".repeat(64));
  }
  private byte[] success(AppForgeNativeSigningReceipt.Binding binding) throws Exception {
    return BackupJson.write(AppForgeNativeSigningReceipt.succeeded(AppForgeNativeSigningReceipt.started(binding, identity(), 10),
        20, 10, "1".repeat(64), "2".repeat(64)), AppForgeNativeSigningReceipt.LIMIT);
  }
  @Test public void nativeApiSuccessHasNoExternalCommandOrExitCodeAndDoesNotOverstateAlignment() throws Exception {
    var binding = binding();
    var result = AppForgeNativeSigningReceipt.project(success(binding), binding, "1".repeat(64), "2".repeat(64));
    assertEquals("SUCCEEDED", result.get("state"));
    assertEquals(4L, result.get("verifiedStoredEntryAlignmentBytes"));
    assertEquals(AppForgeNativeSigningReceipt.GENERAL_ALIGNMENT, ((Map<?, ?>) result.get("binding")).get("alignmentPolicy"));
    assertFalse(result.containsKey("exitCode") || result.containsKey("command") || result.containsKey("privateKey"));
    assertEquals("verified-build-dependency", ((Map<?, ?>) result.get("dependency")).get("source"));
  }
  @Test public void wrongTaskSourcePlanTargetVersionUnsignedOrAlignmentCannotBeRebound() throws Exception {
    var binding = binding(); byte[] bytes = success(binding);
    for (String field : binding.fields().keySet()) {
      var changed = new java.util.TreeMap<>(binding.fields());
      changed.put(field, field.equals("versionCode") ? 8L : field.equals("targetPackage") ? "org.other.appforge"
          : field.equals("alignmentPolicy") ? AppForgeNativeSigningReceipt.DEFAULT_ALIGNMENT
          : field.equals("task") ? UUID.randomUUID().toString() : "0".repeat(64));
      var expected = AppForgeNativeSigningReceipt.Binding.read(BackupJson.read(BackupJson.write(changed, 4096), 4096));
      assertThrows(IOException.class, () -> AppForgeNativeSigningReceipt.project(bytes, expected, null, null));
    }
  }
  @Test public void expectedOutputAndSignerMustMatchTheRecordedApiResult() throws Exception {
    var binding = binding(); var bytes = success(binding);
    assertThrows(IOException.class, () -> AppForgeNativeSigningReceipt.project(bytes, binding, "0".repeat(64), "2".repeat(64)));
    assertThrows(IOException.class, () -> AppForgeNativeSigningReceipt.project(bytes, binding, "1".repeat(64), "0".repeat(64)));
  }
  @Test public void unfinishedAndFailedCallsCannotBecomeSignedHistory() throws Exception {
    var binding = binding(); var start = AppForgeNativeSigningReceipt.started(binding, identity(), 10);
    byte[] pending = BackupJson.write(start, 4096);
    assertEquals("UNFINISHED", AppForgeNativeSigningReceipt.project(pending, binding, null, null).get("state"));
    assertThrows(IOException.class, () -> AppForgeNativeSigningReceipt.project(pending, binding, "1".repeat(64), null));
    byte[] failed = BackupJson.write(AppForgeNativeSigningReceipt.failed(start, 20, 10, "APPFORGE_APK_SIGNATURE_INVALID"), 4096);
    assertEquals("FAILED", AppForgeNativeSigningReceipt.project(failed, binding, null, null).get("state"));
    assertThrows(IOException.class, () -> AppForgeNativeSigningReceipt.project(failed, binding, null, "2".repeat(64)));
  }
  @Test public void rawMessagesPathsKeysAndFabricatedExitCodesAreRejected() throws Exception {
    var binding = binding(); var bytes = success(binding);
    for (String field : java.util.List.of("exitCode", "command", "privateKey", "message")) {
      var changed = BackupJson.read(bytes, 4096); changed.put(field, "sk-synthetic-/Users/private");
      assertThrows(IOException.class, () -> AppForgeNativeSigningReceipt.project(BackupJson.write(changed, 4096), binding, null, null));
    }
    var start = AppForgeNativeSigningReceipt.started(binding, identity(), 10);
    assertThrows(IOException.class, () -> AppForgeNativeSigningReceipt.failed(start, 20, 10, "private /Users/password"));
  }
  @Test public void dependencyAndSourceIdentityMustBeWellFormed() throws Exception {
    var binding = binding(); var changed = BackupJson.read(success(binding), 4096);
    var dependency = AppForgeNativeSigningReceipt.object(changed.get("dependency"));
    dependency.put("jarSha256", "/root/private");
    assertThrows(IOException.class, () -> AppForgeNativeSigningReceipt.project(BackupJson.write(changed, 4096), binding, null, null));
  }

  @Test public void newSigningCollaboratorIsIdentifiedWithoutBackfillingLegacyReceipts() throws Exception {
    var old = identity().fields();
    assertFalse(old.containsKey("apkSigningSourceSha256"));
    assertEquals(old, AppForgeNativeSigningReceipt.Identity.read(old).fields());
    var current = new AppForgeNativeSigningReceipt.Identity("9.1.1", "d".repeat(64), "e".repeat(64),
        "f".repeat(64), "1".repeat(64));
    assertEquals("1".repeat(64), AppForgeNativeSigningReceipt.Identity.read(current.fields()).apkSigningSourceSha());
    var invalid = new java.util.TreeMap<>(current.fields());
    invalid.put("apkSigningSourceSha256", "");
    assertThrows(IOException.class, () -> AppForgeNativeSigningReceipt.Identity.read(invalid));
    invalid.put("apkSigningSourceSha256", "/private/not-a-digest");
    assertThrows(IOException.class, () -> AppForgeNativeSigningReceipt.Identity.read(invalid));
  }
}
