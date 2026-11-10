package com.deepseekharness.app.appforge;

import static org.junit.Assert.*;

import android.content.pm.PackageInstaller;
import java.io.IOException;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import org.junit.Test;

public class AppForgeApkSetInstallerTest {
  private static final Map<String, Object> PENDING = Map.of(
      "session", 42L, "status", (long) PackageInstaller.STATUS_PENDING_USER_ACTION,
      "callback", "appforge-set://install/4e713ac5-39fd-4ea9-a7fb-e4e07ce47bd9",
      "target", "cn.appforge.sprint1.splitfixture", "members", List.of("a".repeat(64), "b".repeat(64)));

  @Test
  public void acceptsExpectedReceiptAndDistinguishesTerminalStatus() throws Exception {
    var receipt = AppForgeApkSetInstaller.decode(PENDING);
    assertEquals(42, receipt.session());
    assertEquals(2, receipt.members().size());
    assertTrue(receipt.active());
    var installed = new HashMap<>(PENDING);
    installed.put("status", (long) PackageInstaller.STATUS_SUCCESS);
    assertFalse(AppForgeApkSetInstaller.decode(installed).active());
  }

  @Test
  public void auditDistinguishesAndroidCallbackFromVerifiedInstalledMembers() {
    assertEquals("APPFORGE_APKSET_CONFIRMATION_REQUIRED",
        AppForgeApkSetInstaller.statusEvent(PackageInstaller.STATUS_PENDING_USER_ACTION));
    assertEquals("APPFORGE_APKSET_SYSTEM_SUCCESS_REPORTED",
        AppForgeApkSetInstaller.statusEvent(PackageInstaller.STATUS_SUCCESS));
    assertEquals("APPFORGE_APKSET_SYSTEM_ABORT_REPORTED",
        AppForgeApkSetInstaller.statusEvent(PackageInstaller.STATUS_FAILURE_ABORTED));
    assertEquals("APPFORGE_APKSET_SYSTEM_FAILURE_REPORTED",
        AppForgeApkSetInstaller.statusEvent(PackageInstaller.STATUS_FAILURE_CONFLICT));
    assertEquals("APPFORGE_APKSET_SYSTEM_FAILURE_REPORTED", AppForgeApkSetInstaller.statusEvent(99));
  }

  @Test
  public void rejectsUnboundCallbackAndMalformedMemberDigests() {
    var invalid = new HashMap<>(PENDING);
    invalid.put("callback", "appforge-set://install/unbound");
    assertThrows(IOException.class, () -> AppForgeApkSetInstaller.decode(invalid));
    invalid.put("callback", PENDING.get("callback"));
    invalid.put("members", List.of("b".repeat(64), "a".repeat(64)));
    assertThrows(IOException.class, () -> AppForgeApkSetInstaller.decode(invalid));
    invalid.put("members", List.of("a".repeat(64)));
    assertThrows(IOException.class, () -> AppForgeApkSetInstaller.decode(invalid));
  }
}
