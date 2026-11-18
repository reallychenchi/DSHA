package com.deepseekharness.app.util;

/** 仅拒绝已有设备证据的安装器组合；未知组合继续走原有会话和成员核验。 */
public final class AppForgeApkSetCompatibility {
  public static final String CONFIRM_INSTALL = "android.content.pm.action.CONFIRM_INSTALL";
  public static final String ANDROID_INSTALLER = "com.android.packageinstaller";
  public static final String COLOROS_INSTALLER = "com.oplus.appdetail";
  public static final String MIUI_INSTALLER = "com.miui.packageinstaller";
  private static final long COLOROS_BASE_ONLY_VERSION = 52703;
  private static final long MIUI_REJECTS_SESSION_VERSION = 55402;

  public enum Limit { NONE, COLOROS_BASE_ONLY, MIUI_SESSION_REJECTED }

  private AppForgeApkSetCompatibility() {}

  public static Limit limit(int sdk, String frontend, long colorosVersion, long miuiVersion) {
    if (sdk == 34 && colorosVersion == COLOROS_BASE_ONLY_VERSION
        && (ANDROID_INSTALLER.equals(frontend) || COLOROS_INSTALLER.equals(frontend)))
      return Limit.COLOROS_BASE_ONLY;
    if (sdk >= 30 && sdk <= 34 && miuiVersion == MIUI_REJECTS_SESSION_VERSION
        && MIUI_INSTALLER.equals(frontend)) return Limit.MIUI_SESSION_REJECTED;
    return Limit.NONE;
  }
}
