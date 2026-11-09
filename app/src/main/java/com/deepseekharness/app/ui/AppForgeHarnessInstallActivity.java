package com.deepseekharness.app.ui;

import android.content.Intent;
import android.os.Bundle;
import android.widget.Button;
import android.widget.LinearLayout;
import android.widget.ScrollView;
import android.widget.TextView;
import androidx.activity.result.contract.ActivityResultContracts;
import androidx.annotation.RequiresApi;
import androidx.appcompat.app.AppCompatActivity;
import androidx.core.content.FileProvider;
import com.deepseekharness.app.appforge.AppForgeHarnessInstall;
import com.deepseekharness.app.appforge.AppForgeHarnessJob;
import com.deepseekharness.app.core.AppForgeAccess;
import com.deepseekharness.app.core.DiagnosticLog;
import com.deepseekharness.app.util.UiText;
import java.nio.file.Files;
import java.util.UUID;

/** 安装结果独立于改造任务，Activity 重建时仅接收已有请求的结果。 */
@RequiresApi(30)
public final class AppForgeHarnessInstallActivity extends AppCompatActivity {
  private static final String TASK = "task";
  private static final String ATTEMPT = "attempt";
  private UUID task;
  private UUID attempt;
  private AppForgeHarnessInstall install;
  private Button launch;
  private TextView details;
  private boolean busy;

  private final androidx.activity.result.ActivityResultLauncher<Intent> installer =
      registerForActivityResult(new ActivityResultContracts.StartActivityForResult(),
          result -> finishAttempt(result.getResultCode()));

  static void open(AppCompatActivity activity, UUID task) {
    activity.startActivity(new Intent(activity, AppForgeHarnessInstallActivity.class)
        .putExtra(TASK, task.toString()));
  }

  @Override
  protected void onCreate(Bundle state) {
    super.onCreate(state);
    if (!AppForgeAccess.enabled() || android.os.Build.VERSION.SDK_INT < 30) {
      finish();
      return;
    }
    task = UUID.fromString(getIntent().getStringExtra(TASK));
    if (state != null && state.getString(ATTEMPT) != null) attempt = UUID.fromString(state.getString(ATTEMPT));
    install = new AppForgeHarnessInstall(this);
    var scroll = new ScrollView(this);
    var body = new LinearLayout(this);
    body.setOrientation(LinearLayout.VERTICAL);
    int padding = Math.round(24 * getResources().getDisplayMetrics().density);
    body.setPadding(padding, padding, padding, padding);
    scroll.addView(body);
    setContentView(scroll);
    details = new TextView(this);
    details.setTextIsSelectable(true);
    body.addView(details);
    launch = new Button(this);
    launch.setText(t("打开系统安装器", "Open system installer"));
    launch.setOnClickListener(v -> prepare());
    body.addView(launch);
    refresh();
  }

  @Override
  protected void onSaveInstanceState(Bundle state) {
    super.onSaveInstanceState(state);
    if (attempt != null) state.putString(ATTEMPT, attempt.toString());
  }

  private void refresh() {
    launch.setEnabled(false);
    AppForgeSkillZipDialog.work(this, () -> install.list(task), receipts -> {
      var text = new StringBuilder(t("Harness 安装回执", "Harness installation receipts"))
          .append("\n").append(AppForgeHarnessJob.TARGET).append("\n").append(task);
      boolean pending = false;
      for (var receipt : receipts) {
        pending |= receipt.outcome() == AppForgeHarnessInstall.Outcome.PENDING;
        text.append("\n\n").append(switch (receipt.outcome()) {
          case PENDING -> t("安装结果待确认", "Installation outcome pending");
          case INSTALLED -> t("已安装，摘要一致", "Installed, digest verified");
          case CANCELLED -> t("已取消安装", "Installation cancelled");
          case FAILED -> t("安装失败", "Installation failed");
          case UNCONFIRMED -> t("安装结果无法确认", "Installation outcome unconfirmed");
        }).append("\n").append(java.time.Instant.ofEpochMilli(receipt.started()))
            .append("\n").append(t("签名产物 SHA-256 ", "Signed APK SHA-256 ")).append(receipt.expected());
        if (!receipt.observed().isEmpty())
          text.append("\n").append(t("系统安装包 SHA-256 ", "Installed APK SHA-256 ")).append(receipt.observed());
        if ((receipt.outcome() == AppForgeHarnessInstall.Outcome.FAILED
            || receipt.outcome() == AppForgeHarnessInstall.Outcome.UNCONFIRMED) && !receipt.systemResult().isEmpty())
          text.append("\n").append(t("系统结果码 ", "System result code ")).append(receipt.systemResult());
      }
      if (receipts.isEmpty()) text.append("\n\n").append(t("尚无安装回执。", "No installation receipts yet."));
      if (!AppForgeAccess.allowsWorkbench())
        text.append("\n\n").append(t("开启完全访问后可请求安装。", "Enable full access to request installation."));
      details.setText(text.toString());
      launch.setEnabled(!busy && !pending && attempt == null && AppForgeAccess.allowsWorkbench());
    });
  }

  private void prepare() {
    if (busy || attempt != null || !AppForgeAccess.allowsWorkbench()) return;
    if (!getPackageManager().canRequestPackageInstalls()) {
      AppForgeSkillZipDialog.message(this, t("需要系统安装来源授权", "Installer source permission required"),
          t("请在系统设置允许本应用请求安装。", "Allow this app to request installation in Android settings."));
      return;
    }
    busy = true;
    launch.setEnabled(false);
    java.util.concurrent.CompletableFuture.supplyAsync(() -> {
      try {
        return install.prepare(task);
      } catch (Exception failure) {
        throw new java.util.concurrent.CompletionException(failure);
      }
    }).whenComplete((receipt, error) -> runOnUiThread(() -> {
      busy = false;
      if (isFinishing() || isDestroyed()) {
        if (receipt != null) settle(receipt.attempt(), null);
        return;
      }
      if (error != null) {
        failure(error.getCause() == null ? error : error.getCause());
        return;
      }
      attempt = receipt.attempt();
      try {
        installer.launch(new Intent(Intent.ACTION_INSTALL_PACKAGE).setData(uri(receipt))
            .addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION).putExtra(Intent.EXTRA_RETURN_RESULT, true));
      } catch (RuntimeException launchFailure) {
        DiagnosticLog.record(this, "APPFORGE_INSTALL_LAUNCH_FAILED", launchFailure.getClass().getSimpleName());
        finishAttempt(null);
      }
    }));
  }

  private void finishAttempt(Integer result) {
    if (attempt == null) return;
    UUID id = attempt;
    attempt = null;
    settle(id, result);
  }

  private void settle(UUID id, Integer result) {
    busy = true;
    java.util.concurrent.CompletableFuture.runAsync(() -> {
      try {
        var receipt = install.finish(task, id, result);
        revokeUriPermission(uri(receipt), Intent.FLAG_GRANT_READ_URI_PERMISSION);
        Files.deleteIfExists(install.staged(receipt));
      } catch (Exception failure) {
        throw new java.util.concurrent.CompletionException(failure);
      }
    }).whenComplete((unused, error) -> runOnUiThread(() -> {
      busy = false;
      if (isFinishing() || isDestroyed()) return;
      if (error == null) refresh();
      else failure(error.getCause() == null ? error : error.getCause());
    }));
  }

  private android.net.Uri uri(AppForgeHarnessInstall.Receipt receipt) {
    return FileProvider.getUriForFile(this, getPackageName() + ".updates", install.staged(receipt).toFile());
  }

  private void failure(Throwable error) {
    String detail = error.getMessage();
    String code = detail != null && detail.matches("APPFORGE_[A-Z_]+") ? detail : "APPFORGE_INSTALL_RECEIPT";
    DiagnosticLog.record(this, code, error.getClass().getSimpleName());
    AppForgeSkillZipDialog.message(this, t("安装操作失败", "Installation operation failed"), code);
    refresh();
  }

  private static String t(String chinese, String english) {
    return UiText.choose(chinese, english);
  }
}
