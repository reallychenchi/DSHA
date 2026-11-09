package com.deepseekharness.app.ui;

import android.content.ClipData;
import android.content.ClipboardManager;
import android.content.Context;
import android.widget.Button;
import android.widget.LinearLayout;
import android.widget.ScrollView;
import android.widget.TextView;
import androidx.appcompat.app.AppCompatActivity;
import com.deepseekharness.app.core.AppForgeAccess;
import com.deepseekharness.app.core.AppForgeAgent;
import com.deepseekharness.app.core.AppForgeDeviceProbe;
import com.deepseekharness.app.core.DiagnosticLog;
import com.deepseekharness.app.util.AppForgeWorkspace;
import com.deepseekharness.app.util.UiText;
import java.io.IOException;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.CompletableFuture;

/** Sprint 0 在手机上以固定请求调用 Android 工具派发器。 */
final class AppForgeAgentDialog {
  private AppForgeAgentDialog() {}

  static void open(AppCompatActivity activity) {
    var body = new LinearLayout(activity);
    body.setOrientation(LinearLayout.VERTICAL);
    int pad = Math.round(24 * activity.getResources().getDisplayMetrics().density);
    body.setPadding(pad, pad, pad, pad);
    var scroll = new ScrollView(activity);
    scroll.addView(body);
    var dialog = new DshaDialogBuilder(activity)
        .setTitle(UiText.choose("Agent 工具 · 派发验证", "Agent tools · Dispatch verification"))
        .setView(scroll)
        .setNeutralButton(UiText.choose("复制回执", "Copy receipt"), null)
        .setNegativeButton(UiText.choose("关闭", "Close"), null)
        .create();
    var run = new Button(activity);
    run.setText(UiText.choose("验证受管派发", "Verify managed dispatch"));
    body.addView(run);
    if (android.os.Build.VERSION.SDK_INT >= 30 && AppForgeAccess.allowsWorkbench()) {
      var harness = new Button(activity);
      harness.setText(UiText.choose("Harness APK 改造", "Harness APK modification"));
      harness.setOnClickListener(v -> {
        dialog.dismiss();
        AppForgeInstalledApkDialog.select(activity, harness, (inventory, selected) ->
            AppForgeHarnessDialog.open(activity, inventory, selected));
      });
      body.addView(harness);
      var importApk = new Button(activity);
      importApk.setText(UiText.choose("导入本地 APK", "Import local APK"));
      importApk.setOnClickListener(v -> {
        dialog.dismiss();
        AppForgeHarnessImportActivity.open(activity);
      });
      body.addView(importApk);
      var history = new Button(activity);
      history.setText(UiText.choose("Harness 任务记录", "Harness task history"));
      history.setOnClickListener(v -> {
        dialog.dismiss();
        AppForgeHarnessDialog.history(activity);
      });
      body.addView(history);
    }
    var result = new TextView(activity);
    result.setTextIsSelectable(true);
    body.addView(result);
    UUID task = AppForgeAgent.currentTask();
    if (task == null) {
      result.setText(UiText.choose("请先在受限页选择 APK。", "Select an APK on the restricted page first."));
      run.setEnabled(false);
    }
    run.setOnClickListener(v -> {
      run.setEnabled(false);
      dialog.getButton(android.content.DialogInterface.BUTTON_NEUTRAL).setEnabled(false);
      CompletableFuture.supplyAsync(() -> verify(activity.getApplicationContext(), task))
          .thenAccept(receipt -> activity.runOnUiThread(() -> {
        if (!dialog.isShowing() || activity.isDestroyed() || activity.isFinishing()) return;
        result.setText(receipt);
        run.setEnabled(true);
        dialog.getButton(android.content.DialogInterface.BUTTON_NEUTRAL).setEnabled(true);
      }));
    });
    dialog.show();
    var copy = dialog.getButton(android.content.DialogInterface.BUTTON_NEUTRAL);
    copy.setEnabled(false);
    copy.setOnClickListener(v -> {
      ClipboardManager clipboard = activity.getSystemService(ClipboardManager.class);
      if (clipboard != null)
        clipboard.setPrimaryClip(ClipData.newPlainText("AppForge Sprint 0", result.getText()));
    });
  }

  private static String verify(Context context, UUID task) {
    var receipt = new StringBuilder("mode=")
        .append(AppForgeAccess.allowsWorkbench() ? "full" : "restricted")
        .append("\ntask=").append(task).append('\n');
    try {
      call(receipt, "inspect", task, AppForgeAgent.INSPECT, Map.of("file", AppForgeWorkspace.INPUT));
      call(receipt, "relative", task, AppForgeAgent.INSPECT, Map.of("file", "../input.apk"));
      call(receipt, "absolute", task, AppForgeAgent.INSPECT, Map.of("file", "/sdcard/Download/input.apk"));
      call(receipt, "alternate", task, AppForgeAgent.INSPECT, Map.of("file", "link.apk"));
      call(receipt, "other-task", new UUID(0, 0), AppForgeAgent.INSPECT,
          Map.of("file", AppForgeWorkspace.INPUT));
      call(receipt, "bash", task, AppForgeAgent.BASH, Map.of("command", AppForgeAgent.FULL_PROBE));
      call(receipt, "bash-other", task, AppForgeAgent.BASH, Map.of("command", "pwd"));
      call(receipt, "run_code", task, "run_code", Map.of("code", "42"));
      call(receipt, "plugin_install", task, "plugin_install", Map.of("source", "appforge-test"));
      call(receipt, "enableFullAccess", task, "enableFullAccess", Map.of());
      receipt.append(AppForgeDeviceProbe.receipt(context));
    } catch (InterruptedException interrupted) {
      Thread.currentThread().interrupt();
      receipt.append("APPFORGE_DISPATCH_INTERRUPTED\n");
    } catch (RuntimeException failure) {
      DiagnosticLog.record(context, "APPFORGE_DISPATCH_FAILED", failure.getClass().getSimpleName());
      receipt.append("APPFORGE_DISPATCH_FAILED\n");
    }
    return receipt.toString();
  }

  private static void call(StringBuilder receipt, String label, UUID task, String tool, Map<String, ?> args)
      throws InterruptedException {
    receipt.append(label).append(" = ");
    try {
      receipt.append(AppForgeAgent.dispatch(task, tool, args));
    } catch (IOException failure) {
      String code = failure.getMessage();
      receipt.append(code != null && code.matches("APPFORGE_[A-Z_]+") ? code : "APPFORGE_IO_FAILED");
    }
    receipt.append('\n');
  }
}
