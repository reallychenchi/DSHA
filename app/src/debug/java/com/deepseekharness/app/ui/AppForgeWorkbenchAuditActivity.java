package com.deepseekharness.app.ui;

import android.content.Context;
import android.content.res.Configuration;

/** 真实原生工作台的独立短屏审计，不读取凭据或启动工具。 */
public final class AppForgeWorkbenchAuditActivity extends AppForgeWorkbenchActivity {
  @Override protected void attachBaseContext(Context base) {
    var config = new Configuration(base.getResources().getConfiguration());
    config.fontScale = LayoutAuditInstrumentation.scale;
    super.attachBaseContext(base.createConfigurationContext(config));
  }
}
