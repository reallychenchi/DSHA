package com.deepseekharness.app.util;

import static org.junit.Assert.assertEquals;
import static com.deepseekharness.app.util.AppForgeApkSetCompatibility.*;
import org.junit.Test;

public class AppForgeApkSetCompatibilityTest {
  @Test public void blocksOnlyTheObservedColorosVersionAndAndroidBoundary() {
    assertEquals(Limit.COLOROS_BASE_ONLY, limit(34, ANDROID_INSTALLER, 52703, -1));
    assertEquals(Limit.COLOROS_BASE_ONLY, limit(34, COLOROS_INSTALLER, 52703, -1));
    for (int sdk : new int[] {30, 33, 35, 36})
      assertEquals(Limit.NONE, limit(sdk, ANDROID_INSTALLER, 52703, -1));
    for (long version : new long[] {-1, 50260, 52702, 52704})
      assertEquals(Limit.NONE, limit(34, ANDROID_INSTALLER, version, -1));
  }

  @Test public void miuiCodeBranchIsBoundToVersionFrontendAndSupportedSdkRange() {
    for (int sdk : new int[] {30, 31, 33, 34})
      assertEquals(Limit.MIUI_SESSION_REJECTED, limit(sdk, MIUI_INSTALLER, -1, 55402));
    for (int sdk : new int[] {29, 35, 36})
      assertEquals(Limit.NONE, limit(sdk, MIUI_INSTALLER, -1, 55402));
    for (long version : new long[] {-1, 52152, 55401, 55403})
      assertEquals(Limit.NONE, limit(33, MIUI_INSTALLER, -1, version));
  }

  @Test public void installedVendorPackageDoesNotBlockAnotherChosenFrontend() {
    for (String frontend : new String[] {null, "", "owned.other.installer"})
      assertEquals(Limit.NONE, limit(34, frontend, 52703, 55402));
    assertEquals(Limit.NONE, limit(33, ANDROID_INSTALLER, 52703, 55402));
    assertEquals(Limit.NONE, limit(34, ANDROID_INSTALLER, -1, 55402));
  }
}
