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
  private Button reconcile;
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
    reconcile = new Button(this);
    reconcile.setText(t("核对待确认安装", "Check pending installation"));
    reconcile.setVisibility(android.view.View.GONE);
    body.addView(reconcile);
    refresh();
  }

  @Override
  protected void onSaveInstanceState(Bundle state) {
    super.onSaveInstanceState(state);
    if (attempt != null) state.putString(ATTEMPT, attempt.toString());
  }

  private record InstallView(String targetPackage, java.util.List<AppForgeHarnessInstall.Receipt> receipts) {}

  private void refresh() {
    launch.setEnabled(false);
    reconcile.setEnabled(false);
    AppForgeSkillZipDialog.work(this, () -> {
      var receipts = install.list(task);
      String target = receipts.isEmpty() ? install.targetPackage(task) : receipts.get(0).targetPackage();
      return new InstallView(target, receipts);
    }, view -> {
      var receipts = view.receipts();
      var text = new StringBuilder(t("Harness 安装回执", "Harness installation receipts"))
          .append("\n").append(view.targetPackage()).append("\n").append(task)
          .append("\n\n").append(t("静态构建：通过", "Static build: passed"))
          .append("\n").append(t("签名校验：通过", "Signature verification: passed"))
          .append("\n").append(t("最近一次安装：", "Latest installation attempt: "))
          .append(receipts.isEmpty()
              ? t("未测试", "not tested") : outcomeText(receipts.get(receipts.size() - 1)))
          .append("\n").append(t("启动验证：未测试", "Launch verification: not tested"))
          .append("\n").append(t("目标效果：未测试", "Target effect: not tested"));
      AppForgeHarnessInstall.Receipt pending = null;
      for (var receipt : receipts) {
        if (receipt.outcome() == AppForgeHarnessInstall.Outcome.PENDING) pending = receipt;
        text.append("\n\n").append(outcomeText(receipt))
            .append("\n").append(java.time.Instant.ofEpochMilli(receipt.started()))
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
      launch.setEnabled(!busy && pending == null && attempt == null && AppForgeAccess.allowsWorkbench());
      UUID pendingId = pending == null ? null : pending.attempt();
      reconcile.setVisibility(pendingId != null && attempt == null ? android.view.View.VISIBLE : android.view.View.GONE);
      reconcile.setEnabled(!busy && pendingId != null && attempt == null);
      reconcile.setOnClickListener(v -> reviewReconcile(pendingId));
    });
  }

  private String outcomeText(AppForgeHarnessInstall.Receipt receipt) {
    return switch (receipt.outcome()) {
      case PENDING -> t("安装结果待确认", "Installation outcome pending");
      case INSTALLED -> receipt.systemResult().isEmpty()
          ? t("已从系统核对，安装包摘要一致", "Installed APK verified from system state")
          : t("已安装，摘要一致", "Installed, digest verified");
      case CANCELLED -> t("已取消安装", "Installation cancelled");
      case FAILED -> t("安装失败", "Installation failed");
      case UNCONFIRMED -> t("安装结果无法确认", "Installation outcome unconfirmed");
    };
  }

  private void reviewReconcile(UUID id) {
    if (busy || attempt != null || id == null) return;
    new DshaDialogBuilder(this).setTitle(t("系统安装器已关闭？", "Is the system installer closed?"))
        .setMessage(t("关闭系统安装页后，可从已安装应用核对结果。证据不足时，回执会保留为无法确认。",
            "Close the installer before checking the installed app. The receipt stays unconfirmed if the result cannot be verified."))
        .setNegativeButton(android.R.string.cancel, null)
        .setPositiveButton(t("核对结果", "Check result"), (dialog, which) -> settle(() -> install.reconcile(task, id)))
        .show();
  }

  private void prepare() {
    if (busy || attempt != null || !AppForgeAccess.allowsWorkbench()) return;
    if (!getPackageManager().canRequestPackageInstalls()) {
      AppForgeInstallFlow.requestSourcePermission(this);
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
    settle(() -> install.finish(task, id, result));
  }

  private void settle(java.util.concurrent.Callable<AppForgeHarnessInstall.Receipt> resolve) {
    busy = true;
    reconcile.setEnabled(false);
    java.util.concurrent.CompletableFuture.runAsync(() -> {
      try {
        var receipt = resolve.call();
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
