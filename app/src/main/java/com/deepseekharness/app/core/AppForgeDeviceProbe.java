package com.deepseekharness.app.core;

import android.Manifest;
import android.app.admin.DevicePolicyManager;
import android.content.ComponentName;
import android.content.Context;
import android.content.pm.PackageManager;
import android.os.Build;
import android.os.Process;

/** 固定的只读权限探针。调用 Android 设备策略服务时不申请权限或更改系统设置。 */
public final class AppForgeDeviceProbe {
  private AppForgeDeviceProbe() {}

  public static String receipt(Context context) {
    int secureSettings = context.checkSelfPermission(Manifest.permission.WRITE_SECURE_SETTINGS);
    return "uid = " + Process.myUid()
        + "\nsecure-settings = "
        + (secureSettings == PackageManager.PERMISSION_DENIED
            ? "ANDROID_SECURE_SETTINGS_DENIED" : "ANDROID_SECURE_SETTINGS_GRANTED")
        + "\ndevice-admin = " + deviceAdmin(context) + '\n';
  }

  private static String deviceAdmin(Context context) {
    if (Build.VERSION.SDK_INT < 29) return "ANDROID_DEVICE_ADMIN_UNAVAILABLE";
    DevicePolicyManager policy = context.getSystemService(DevicePolicyManager.class);
    if (policy == null) return "ANDROID_DEVICE_ADMIN_UNAVAILABLE";
    // 候选包没有 DeviceAdminReceiver。此查询只用于验证设备策略服务拒绝当前 UID。
    var caller = new ComponentName(context, AppForgeDeviceProbe.class);
    try {
      policy.getGlobalPrivateDnsMode(caller);
      return "ANDROID_DEVICE_ADMIN_UNEXPECTEDLY_ALLOWED";
    } catch (SecurityException denied) {
      return "ANDROID_DEVICE_ADMIN_DENIED";
    }
  }
}
