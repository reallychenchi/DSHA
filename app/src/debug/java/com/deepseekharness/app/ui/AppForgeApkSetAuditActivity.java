package com.deepseekharness.app.ui;

import android.content.Context;
import android.content.res.Configuration;

/** 复用真实集合页；只在调试审计中注入短屏和字体配置，不进入正式包。 */
public final class AppForgeApkSetAuditActivity extends AppForgeApkSetInstallActivity {
  @Override protected void attachBaseContext(Context base) {
    var config = new Configuration(base.getResources().getConfiguration());
    config.fontScale = LayoutAuditInstrumentation.scale;
    config.screenWidthDp = LayoutAuditInstrumentation.width;
    config.screenHeightDp = LayoutAuditInstrumentation.height;
    config.smallestScreenWidthDp = Math.min(config.screenWidthDp, config.screenHeightDp);
    super.attachBaseContext(base.createConfigurationContext(config));
  }
}
