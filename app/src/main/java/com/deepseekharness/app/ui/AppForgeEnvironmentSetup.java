package com.deepseekharness.app.ui;

import android.content.Intent;
import androidx.appcompat.app.AppCompatActivity;
import com.deepseekharness.app.core.AppForgeAccess;

/** 受管工具准备只进入原有资产维护页，完成后返回原生工作台，不启动通用 Web。 */
final class AppForgeEnvironmentSetup {
  private static final String MANAGED_SETUP = "appforge.managed_environment_setup";

  private AppForgeEnvironmentSetup() {}

  static void open(AppCompatActivity activity) {
    if (!AppForgeAccess.allowsManagedApkTasks(activity)) return;
    activity.startActivity(intent(activity));
  }

  static Intent intent(AppCompatActivity activity) {
    return new Intent(activity, ExtractActivity.class).putExtra(MANAGED_SETUP, true);
  }

  static Intent firstSetupIntent(AppCompatActivity activity) {
    return AppForgeAccess.enabled() && !AppForgeAccess.allowsWorkbench() ? intent(activity)
        : new Intent(activity, ExtractActivity.class).putExtra("first_setup", true);
  }

  static boolean allows(ExtractActivity activity) {
    return activity.getIntent().getBooleanExtra(MANAGED_SETUP, false)
        && !activity.getIntent().getBooleanExtra("force_extract", false)
        && AppForgeAccess.allowsManagedApkTasks(activity);
  }
}
