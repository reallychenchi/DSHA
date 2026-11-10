package com.deepseekharness.app.ui;

import android.content.Context;
import android.content.Intent;
import android.os.Bundle;
import android.widget.Button;
import android.widget.LinearLayout;
import android.widget.ScrollView;
import android.widget.TextView;
import androidx.activity.result.contract.ActivityResultContracts;
import androidx.appcompat.app.AppCompatActivity;
import com.deepseekharness.app.core.AppForgeAccess;
import com.deepseekharness.app.core.AppForgeAgent;
import com.deepseekharness.app.util.AppForgeWorkspace;
import com.deepseekharness.app.util.UiText;
import java.io.IOException;
import java.util.Map;
import java.util.concurrent.CompletableFuture;

/** Native Sprint 0 restricted entry. File access is granted by the user through SAF. */
public final class AppForgeAccessActivity extends AppCompatActivity {
  private TextView status;
  private TextView inspection;
  private Button inspect;
  private Button agent;
  private Button installed;
  private Button modifications;
  private Button access;
  private Button supervision;
  private Button workbench;
  private AppForgeInstallFlow installFlow;
  private final androidx.activity.result.ActivityResultLauncher<String[]> picker =
      registerForActivityResult(new ActivityResultContracts.OpenDocument(), uri -> {
        if (uri == null) return;
        inspect.setEnabled(false);
        agent.setEnabled(false);
        CompletableFuture.supplyAsync(() -> {
          try {
            var task = AppForgeAgent.stage(getApplicationContext(), uri);
            return AppForgeAgent.dispatch(task, AppForgeAgent.INSPECT, Map.of("file", AppForgeWorkspace.INPUT));
          } catch (Exception failure) {
            if (failure instanceof InterruptedException) Thread.currentThread().interrupt();
            com.deepseekharness.app.core.DiagnosticLog.record(
                this, "APPFORGE_APK_INSPECT_FAILED", failure.getClass().getSimpleName());
            return UiText.choose("APK 检查失败，请选择不超过 64 MiB 的 APK。", "Select an APK up to 64 MiB.");
          }
        }).thenAccept(result -> runOnUiThread(() -> {
          if (isDestroyed() || isFinishing()) return;
          inspection.setText(result);
          inspect.setEnabled(true);
          agent.setEnabled(true);
        }));
      });

  static boolean redirectRestricted(AppCompatActivity from) {
    if (AppForgeAccess.allowsWorkbench()) return false;
    open(from);
    from.finish();
    return true;
  }

  static void open(Context context) {
    context.startActivity(new Intent(context, AppForgeAccessActivity.class)
        .addFlags(Intent.FLAG_ACTIVITY_CLEAR_TOP | Intent.FLAG_ACTIVITY_SINGLE_TOP));
  }

  @Override
  protected void onCreate(Bundle state) {
    super.onCreate(state);
    if (!AppForgeAccess.enabled()) {
      finish();
      return;
    }
    var body = new LinearLayout(this);
    body.setOrientation(LinearLayout.VERTICAL);
    int pad = Math.round(24 * getResources().getDisplayMetrics().density);
    body.setPadding(pad, pad, pad, pad);
    var scroll = new ScrollView(this);
    scroll.addView(body);
    setContentView(scroll);
    status = new TextView(this);
    body.addView(status);
    inspect = new Button(this);
    inspect.setText(UiText.choose("检查 APK 的 SHA-256", "Inspect APK SHA-256"));
    inspect.setOnClickListener(v -> picker.launch(new String[] {"application/vnd.android.package-archive"}));
    body.addView(inspect);
    inspection = new TextView(this);
    body.addView(inspection);
    agent = new Button(this);
    agent.setText(UiText.choose("Agent 工具", "Agent tools"));
    agent.setOnClickListener(v -> AppForgeAgentDialog.open(this));
    body.addView(agent);
    installed = new Button(this);
    modifications = new Button(this);
    installed.setText(UiText.choose("已安装应用", "Installed apps"));
    modifications.setText(UiText.choose("改造任务", "Modification tasks"));
    if (android.os.Build.VERSION.SDK_INT >= 30) {
      installFlow = new AppForgeInstallFlow(this);
      installFlow.restore(state);
      installed.setOnClickListener(v -> AppForgeInstalledApkDialog.open(this, installed));
      body.addView(installed);
      modifications.setOnClickListener(v -> AppForgePatchDialog.open(this, modifications, installFlow));
      body.addView(modifications);
      var history = new Button(this);
      history.setText(UiText.choose("Harness 任务记录", "Harness task history"));
      history.setOnClickListener(v -> AppForgeHarnessDialog.history(this));
      body.addView(history);
      var operations = new Button(this);
      operations.setText(UiText.choose("AppForge 操作日志", "AppForge operation log"));
      operations.setOnClickListener(v -> AppForgeTaskLogActivity.openOperations(this));
      body.addView(operations);
      var drafts = new Button(this);
      drafts.setText(UiText.choose("已签名任务草稿", "Signed task drafts"));
      drafts.setOnClickListener(v -> AppForgeDraftActivity.open(this, null));
      body.addView(drafts);
    }
    access = new Button(this);
    body.addView(access);
    supervision = new Button(this);
    body.addView(supervision);
    if (android.os.Build.VERSION.SDK_INT >= 30) {
      workbench = new Button(this);
      workbench.setText(UiText.choose("AppForge 工作台", "AppForge workbench"));
      workbench.setOnClickListener(v -> AppForgeWorkbenchActivity.open(this));
      body.addView(workbench);
    }
    if (AppForgeAccess.needsRetirement(this)) retire();
    else renderAccess();
  }

  @Override
  protected void onSaveInstanceState(Bundle state) {
    super.onSaveInstanceState(state);
    if (android.os.Build.VERSION.SDK_INT >= 30 && installFlow != null) installFlow.save(state);
  }

  private void renderAccess() {
    boolean supervised = AppForgeAccess.mode() == AppForgeAccess.Mode.SUPERVISED;
    status.setText(supervised
        ? UiText.choose("监督模式 · 逐条审批", "Supervised · Approval per operation")
        : UiText.choose("受限模式 · APK 校验", "Restricted · APK inspection"));
    inspect.setEnabled(true);
    agent.setEnabled(true);
    installed.setEnabled(true);
    modifications.setEnabled(true);
    access.setEnabled(!supervised);
    access.setText(UiText.choose("开启完全访问", "Enable full access"));
    access.setOnClickListener(v -> confirm());
    supervision.setEnabled(true);
    if (workbench != null) workbench.setEnabled(true);
    supervision.setText(supervised
        ? UiText.choose("退出监督模式", "Exit supervised mode")
        : UiText.choose("开启监督模式", "Enable supervised mode"));
    supervision.setOnClickListener(v -> {
      if (supervised) retire();
      else confirmSupervision();
    });
  }

  private void retire() {
    status.setText(UiText.choose("正在确认完整工作台退出…", "Verifying full workbench shutdown…"));
    inspect.setEnabled(false);
    agent.setEnabled(false);
    installed.setEnabled(false);
    modifications.setEnabled(false);
    access.setEnabled(false);
    supervision.setEnabled(false);
    if (workbench != null) workbench.setEnabled(false);
    AppForgeAccess.restrict(this).whenComplete((ignored, error) -> runOnUiThread(() -> {
      if (isFinishing() || isDestroyed()) return;
      if (error == null) {
        renderAccess();
      } else {
        status.setText(UiText.choose("退出尚未确认，请重试。", "Shutdown unconfirmed. Retry."));
        access.setText(UiText.choose("重新确认退出", "Retry shutdown"));
        access.setOnClickListener(v -> retire());
        access.setEnabled(true);
      }
    }));
  }

  private void confirmSupervision() {
    new DshaDialogBuilder(this)
        .setTitle(UiText.choose("开启监督模式？", "Enable supervised mode?"))
        .setMessage(UiText.choose(
            "本次会话可逐条批准受管诊断命令、模型提出的命令和已启用 Skill 的 Shell 脚本。终端和完整工作台仍关闭，Android 系统权限独立管理。",
            "This session can approve managed diagnostic commands, model-proposed commands and enabled skill shell scripts one at a time. The terminal and full workbench stay closed. Android permissions are managed separately."))
        .setNegativeButton(android.R.string.cancel, null)
        .setPositiveButton(UiText.choose("开启", "Enable"), (dialog, which) -> {
          try {
            AppForgeAccess.confirmSupervised(this);
            renderAccess();
          } catch (IOException error) {
            status.setText(UiText.choose("监督模式开启失败。", "Supervised mode could not be enabled."));
          }
        })
        .show();
  }

  private void confirm() {
    new DshaDialogBuilder(this)
        .setTitle(UiText.choose("开启完全访问？", "Enable full access?"))
        .setMessage(UiText.choose(
            "本次应用会话将开放完整工作台。Shell 和插件可读写本应用可访问的文件并发起网络请求。Android 系统权限仍需单独授权。",
            "This app session will open the full workbench. Shell and plugins can access app-visible files and the network. Android permissions still require separate grants."))
        .setNegativeButton(android.R.string.cancel, null)
        .setPositiveButton(UiText.choose("开启", "Enable"), (dialog, which) -> {
          try {
            AppForgeAccess.confirmFullAccess(this);
            startActivity(new Intent(this, MainActivity.class));
            finish();
          } catch (IOException error) {
            status.setText(UiText.choose("完全访问开启失败。", "Full access could not be enabled."));
          }
        })
        .show();
  }
}
