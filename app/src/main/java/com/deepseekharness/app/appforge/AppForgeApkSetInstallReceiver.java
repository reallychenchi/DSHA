package com.deepseekharness.app.appforge;

import android.content.BroadcastReceiver;
import android.content.Context;
import android.content.Intent;
import androidx.annotation.RequiresApi;
import com.deepseekharness.app.core.DiagnosticLog;
import java.util.concurrent.CompletableFuture;

@RequiresApi(30)
public final class AppForgeApkSetInstallReceiver extends BroadcastReceiver {
  @Override public void onReceive(Context context, Intent intent) {
    if (android.os.Build.VERSION.SDK_INT < 30 || !AppForgeApkSetInstaller.CALLBACK.equals(intent.getAction())) return;
    var pending = goAsync();
    var app = context.getApplicationContext();
    CompletableFuture.runAsync(() -> {
      try {
        new AppForgeApkSetInstaller(app).receive(intent);
      } catch (Exception failure) {
        DiagnosticLog.record(app, "APPFORGE_APKSET_INSTALL_CALLBACK", failure.getClass().getSimpleName());
      } finally {
        pending.finish();
      }
    });
  }
}
