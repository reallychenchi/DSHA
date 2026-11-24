package com.deepseekharness.app.ui;

import android.app.Activity;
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
  private static final String EXPORT_SHA = "export-sha";
  // AOSP ACTION_INSTALL_PACKAGE 在 RESULT_FIRST_USER 回调中附带 PackageManager 状态码。
  private static final String EXTRA_INSTALL_RESULT = "android.intent.extra.INSTALL_RESULT";
  private static final String INSTALL_RETURN_EVENT = "APPFORGE_INSTALL_RETURN";
  private UUID task;
  private UUID attempt;
  private AppForgeHarnessInstall install;
  private String approvedExport;
  private Button launch;
  private Button saveApk;
  private Button reconcile;
  private Button openVariant;
  private Button recordRuntime;
  private TextView details;
  private boolean busy;
  private int refreshGeneration;

  private final androidx.activity.result.ActivityResultLauncher<Intent> installer =
      registerForActivityResult(new ActivityResultContracts.StartActivityForResult(),
          result -> finishAttempt(result.getResultCode(),
              installerStatus(result.getResultCode(), result.getData())));
  private final androidx.activity.result.ActivityResultLauncher<String> apkExporter =
      registerForActivityResult(new ActivityResultContracts.CreateDocument("application/vnd.android.package-archive"),
          uri -> {
            String expected = approvedExport;
            approvedExport = null;
            if (uri != null && expected != null) exportApk(uri, expected);
            else if (saveApk != null) refresh();
          });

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
    if (state != null) approvedExport = state.getString(EXPORT_SHA);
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
    saveApk = new Button(this);
    saveApk.setText(t("仅保存 APK", "Save APK only"));
    saveApk.setOnClickListener(v -> reviewApkExport());
    body.addView(saveApk);
    reconcile = new Button(this);
    reconcile.setText(t("核对待确认安装", "Check pending installation"));
    reconcile.setVisibility(android.view.View.GONE);
    body.addView(reconcile);
    openVariant = new Button(this);
    openVariant.setText(t("打开改造包", "Open modified app"));
    openVariant.setVisibility(android.view.View.GONE);
    body.addView(openVariant);
    recordRuntime = new Button(this);
    recordRuntime.setText(t("记录人工验证", "Record manual verification"));
    recordRuntime.setVisibility(android.view.View.GONE);
    body.addView(recordRuntime);
  }

  @Override
  protected void onResume() {
    super.onResume();
    if (install != null && !busy) refresh();
  }

  @Override
  protected void onSaveInstanceState(Bundle state) {
    super.onSaveInstanceState(state);
    if (attempt != null) state.putString(ATTEMPT, attempt.toString());
    if (approvedExport != null) state.putString(EXPORT_SHA, approvedExport);
  }

  private record InstallView(String targetPackage, java.util.List<AppForgeHarnessInstall.Receipt> receipts,
      AppForgeHarnessInstall.Receipt current) {}

  private void refresh() {
    int generation = ++refreshGeneration;
    launch.setEnabled(false);
    saveApk.setEnabled(false);
    reconcile.setEnabled(false);
    openVariant.setEnabled(false);
    recordRuntime.setEnabled(false);
    AppForgeSkillZipDialog.work(this, () -> {
      var receipts = install.list(task);
      String target = receipts.isEmpty() ? install.targetPackage(task) : receipts.get(0).targetPackage();
      return new InstallView(target, receipts, install.currentForRuntime(task));
    }, view -> {
      if (generation != refreshGeneration) return;
      var receipts = view.receipts();
      var text = new StringBuilder(t("Harness 安装回执", "Harness installation receipts"))
          .append("\n").append(view.targetPackage()).append("\n").append(task)
          .append("\n\n").append(t("静态构建：通过", "Static build: passed"))
          .append("\n").append(t("签名校验：通过", "Signature verification: passed"))
          .append("\n").append(t("最近一次安装：", "Latest installation attempt: "))
          .append(receipts.isEmpty()
              ? t("未测试", "not tested") : outcomeText(receipts.get(receipts.size() - 1)))
          .append("\n").append(runtimeSummary(view.current()));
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
          text.append("\n").append(t("系统界面结果码 ", "System activity result code ")).append(receipt.systemResult());
        if (receipt.outcome() == AppForgeHarnessInstall.Outcome.UNCONFIRMED
            && Integer.toString(Activity.RESULT_CANCELED).equals(receipt.systemResult()))
          text.append("\n").append(t("系统返回信息不足，无法可靠区分取消或失败；也未能确认本次安装已完成。请查看系统安装器提示。",
              "The system response is insufficient to distinguish cancellation from failure or verify completion "
                  + "of this installation. Check the system installer message."));
        if (receipt.outcome() == AppForgeHarnessInstall.Outcome.FAILED) {
          if (receipt.installerStatus() != null)
            text.append("\n").append(t("安装状态码 ", "Installer status code ")).append(receipt.installerStatus());
          text.append("\n").append(installerFailureReason(receipt));
        }
      }
      if (receipts.isEmpty()) text.append("\n\n").append(t("尚无安装回执。", "No installation receipts yet."));
      if (!AppForgeAccess.allowsManagedApkTasks(this))
        text.append("\n\n").append(t("上次权限退出尚未完成，请先返回权限页。", "Return to access settings to finish the previous session."));
      details.setText(text.toString());
      launch.setEnabled(!busy && approvedExport == null && pending == null && attempt == null
          && AppForgeAccess.allowsManagedApkTasks(this));
      saveApk.setEnabled(!busy && approvedExport == null && attempt == null);
      UUID pendingId = pending == null ? null : pending.attempt();
      reconcile.setVisibility(pendingId != null && attempt == null ? android.view.View.VISIBLE : android.view.View.GONE);
      reconcile.setEnabled(!busy && pendingId != null && attempt == null);
      reconcile.setOnClickListener(v -> reviewReconcile(pendingId));
      var current = view.current();
      boolean canCheck = current != null && !busy && approvedExport == null && attempt == null
          && AppForgeAccess.allowsManagedApkTasks(this);
      openVariant.setVisibility(canCheck ? android.view.View.VISIBLE : android.view.View.GONE);
      openVariant.setEnabled(canCheck);
      openVariant.setOnClickListener(canCheck ? v -> openVariant(current.attempt()) : null);
      recordRuntime.setVisibility(canCheck ? android.view.View.VISIBLE : android.view.View.GONE);
      recordRuntime.setEnabled(canCheck);
      recordRuntime.setOnClickListener(canCheck ? v -> reviewRuntime(current.attempt(),
          AppForgeHarnessJob.LABEL_TARGET.equals(current.targetPackage()),
          current.targetPackage().endsWith(com.deepseekharness.app.util.AppForgePackageIdentity.SUFFIX)) : null);
    });
  }

  private void reviewApkExport() {
    if (busy || approvedExport != null || attempt != null) return;
    var job = new AppForgeHarnessJob(this);
    AppForgeSkillZipDialog.work(this, () -> job.signedArtifact(task), artifact ->
        new DshaDialogBuilder(this).setTitle(t("审核保存签名 APK", "Review signed APK export"))
            .setMessage(t("只保存此任务的共存包。", "Save only this task's side-by-side APK.")
                + "\n" + artifact.targetPackage() + "\nSHA-256 " + artifact.sha())
            .setNegativeButton(android.R.string.cancel, null)
            .setPositiveButton(t("选择保存位置", "Choose save location"), (dialog, which) -> {
              if (busy || approvedExport != null || attempt != null) return;
              approvedExport = artifact.sha();
              saveApk.setEnabled(false);
              try {
                apkExporter.launch("AppForge-" + artifact.taskId() + ".apk");
              } catch (android.content.ActivityNotFoundException error) {
                approvedExport = null;
                failure(new java.io.IOException("APPFORGE_APK_EXPORT_UNAVAILABLE", error));
              }
            }).show());
  }

  private void exportApk(android.net.Uri uri, String expected) {
    busy = true;
    var job = new AppForgeHarnessJob(this);
    AppForgeSkillZipDialog.work(this, () -> {
      try {
        return job.exportSignedArtifact(task, expected, uri);
      } finally {
        runOnUiThread(() -> {
          busy = false;
          if (!isFinishing() && !isDestroyed()) refresh();
        });
      }
    }, sha -> AppForgeSkillZipDialog.message(this, t("签名 APK 已保存", "Signed APK saved"), "SHA-256 " + sha));
  }

  private String runtimeSummary(AppForgeHarnessInstall.Receipt receipt) {
    String notTested = t("未测试", "not tested");
    String passed = t("人工确认通过", "manually confirmed");
    String failed = t("人工确认未通过", "manually reported as failed");
    var check = receipt == null ? null : receipt.runtimeCheck();
    String started = notTested;
    String effect = notTested;
    if (check != null) {
      started = check.result() == AppForgeHarnessInstall.RuntimeResult.START_FAILED ? failed : passed;
      effect = switch (check.result()) {
        case EFFECT_PASSED -> passed;
        case EFFECT_FAILED -> failed;
        default -> notTested;
      };
    }
    return t("启动验证：", "Launch verification: ") + started + "\n"
        + t("目标效果：", "Target effect: ") + effect;
  }

  private void openVariant(UUID id) {
    if (busy || approvedExport != null || attempt != null || !AppForgeAccess.allowsManagedApkTasks(this)) return;
    AppForgeSkillZipDialog.work(this, () -> install.runtimeLaunchIntent(task, id), intent -> {
      if (busy || attempt != null || !AppForgeAccess.allowsManagedApkTasks(this)) return;
      try {
        startActivity(intent);
      } catch (android.content.ActivityNotFoundException | SecurityException error) {
        failure(new java.io.IOException("APPFORGE_RUNTIME_LAUNCH_UNAVAILABLE", error));
      }
    });
  }

  private void reviewRuntime(UUID id, boolean label, boolean general) {
    if (busy || attempt != null || !AppForgeAccess.allowsManagedApkTasks(this)) return;
    var results = AppForgeHarnessInstall.RuntimeResult.values();
    String[] labels = java.util.Arrays.stream(results).map(result -> runtimeLabel(result, label, general)).toArray(String[]::new);
    new DshaDialogBuilder(this).setTitle(t("你实际观察到的结果", "What did you observe?"))
        .setItems(labels, (dialog, which) -> confirmRuntime(id, results[which], labels[which]))
        .setNegativeButton(android.R.string.cancel, null).show();
  }

  private String runtimeLabel(AppForgeHarnessInstall.RuntimeResult result, boolean label, boolean general) {
    return switch (result) {
      case START_FAILED -> t("无法启动", "Could not open the app");
      case STARTED -> t("能启动，尚未核对效果", "Opened, effect not checked");
      case EFFECT_PASSED -> general
          ? t("修改效果符合批准的计划", "Changes match the approved plan")
          : label
          ? t("显示新名称，正文和广告横幅保留", "New label, article and banner visible")
          : t("正文正常，广告横幅消失", "Article visible, banner gone");
      case EFFECT_FAILED -> t("能启动，效果未达预期", "Opened, expected effect was not observed");
    };
  }

  private void confirmRuntime(UUID id, AppForgeHarnessInstall.RuntimeResult result, String label) {
    new DshaDialogBuilder(this).setTitle(t("保存人工验证？", "Save manual verification?"))
        .setMessage(label).setNegativeButton(android.R.string.cancel, null)
        .setPositiveButton(t("保存", "Save"), (dialog, which) -> {
          if (busy || attempt != null || !AppForgeAccess.allowsManagedApkTasks(this)) return;
          AppForgeSkillZipDialog.work(this, () -> {
            install.recordRuntimeCheck(task, id, result);
            return result;
          }, saved -> refresh());
        }).show();
  }

  private String outcomeText(AppForgeHarnessInstall.Receipt receipt) {
    return switch (receipt.outcome()) {
      case PENDING -> t("安装结果待确认", "Installation outcome pending");
      case INSTALLED -> receipt.systemResult().isEmpty()
          ? t("已从系统核对，安装包摘要一致", "Installed APK verified from system state")
          : t("已安装，摘要一致", "Installed, digest verified");
      case CANCELLED -> t("原回执记录为取消", "Original receipt recorded cancellation");
      case FAILED -> t("安装失败", "Installation failed");
      case UNCONFIRMED -> t("安装结果无法确认", "Installation outcome unconfirmed");
    };
  }

  private String installerFailureReason(AppForgeHarnessInstall.Receipt receipt) {
    if (receipt.systemResult().isEmpty())
      return t("未能完成系统安装请求。", "The system installation request could not be completed.");
    if (receipt.installerStatus() == null)
      return t("系统安装器未提供具体原因。", "The system installer did not provide a specific reason.");
    // PackageManager.INSTALL_FAILED_* 是系统状态，SDK 不公开这些常量。
    return switch (receipt.installerStatus()) {
      case -2 -> t("APK 无效。", "The APK is invalid.");
      case -4 -> t("设备存储空间不足。", "The device has insufficient storage.");
      case -7 -> t("已安装同包名应用的签名与此包不兼容。", "The installed app with the same package name has an incompatible signature.");
      case -12 -> t("此包需要更高版本的 Android。", "This APK requires a newer Android version.");
      case -16, -113 -> t("此包与设备的 CPU 架构不兼容。", "This APK is incompatible with the device CPU architecture.");
      case -25 -> t("此包版本低于设备上的已安装版本。", "The APK is older than the installed version.");
      case -28 -> t("此包缺少必需的拆分 APK。", "A required split APK is missing.");
      case -111 -> t("系统限制了当前用户安装应用。", "System policy restricts installation for this user.");
      case -115 -> t("系统中止了安装。", "The system aborted the installation.");
      default -> t("系统拒绝了安装。可按安装状态码查询原因。", "The system rejected installation. Use the installer status code to look up the reason.");
    };
  }

  private Integer installerStatus(int result, Intent data) {
    try {
      boolean hasStatus = data != null && data.hasExtra(EXTRA_INSTALL_RESULT);
      int status = hasStatus ? data.getIntExtra(EXTRA_INSTALL_RESULT, 0) : 0;
      // 仅记录系统返回的整数和字段存在性，不读取其他 extras、URI 或包内内容。
      String summary = "result=" + result + ";hasData=" + (data != null)
          + ";hasStatus=" + hasStatus + ";status=" + status;
      DiagnosticLog.record(this, INSTALL_RETURN_EVENT, summary);
      android.util.Log.i(INSTALL_RETURN_EVENT, summary);
      return result == Activity.RESULT_FIRST_USER && data != null ? status : null;
    } catch (RuntimeException invalid) {
      DiagnosticLog.record(this, "APPFORGE_INSTALL_STATUS_INVALID", invalid.getClass().getSimpleName());
      return null;
    }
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
    if (busy || approvedExport != null || attempt != null || !AppForgeAccess.allowsManagedApkTasks(this)) return;
    boolean canInstall = getPackageManager().canRequestPackageInstalls();
    busy = true;
    launch.setEnabled(false);
    java.util.concurrent.CompletableFuture.supplyAsync(() -> {
      try {
        if (canInstall) return install.prepare(task);
        install.checkInstall(task);
        return null;
      } catch (Exception failure) {
        throw new java.util.concurrent.CompletionException(failure);
      }
    }).whenComplete((receipt, error) -> runOnUiThread(() -> {
      busy = false;
      if (isFinishing() || isDestroyed()) {
        if (receipt != null) settle(receipt.attempt(), null, null);
        return;
      }
      if (error != null) {
        failure(error.getCause() == null ? error : error.getCause());
        return;
      }
      if (receipt == null) {
        refresh();
        if (AppForgeAccess.allowsManagedApkTasks(this)) AppForgeInstallFlow.requestSourcePermission(this);
        return;
      }
      attempt = receipt.attempt();
      try {
        installer.launch(new Intent(Intent.ACTION_INSTALL_PACKAGE).setData(uri(receipt))
            .addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION).putExtra(Intent.EXTRA_RETURN_RESULT, true));
      } catch (RuntimeException launchFailure) {
        DiagnosticLog.record(this, "APPFORGE_INSTALL_LAUNCH_FAILED", launchFailure.getClass().getSimpleName());
        finishAttempt(null, null);
      }
    }));
  }

  private void finishAttempt(Integer result, Integer status) {
    if (attempt == null) return;
    UUID id = attempt;
    attempt = null;
    settle(id, result, status);
  }

  private void settle(UUID id, Integer result, Integer status) {
    settle(() -> install.finish(task, id, result, status));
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
    String message = code;
    if ("APPFORGE_HARNESS_TARGET_CONFLICT".equals(code))
      message = t("目标包名已被签名或版本不同的应用占用，无法覆盖。卸载现有应用可能永久丢失应用数据、登录状态和下载内容。",
          "An app with a different signer or version already uses this package name and cannot be replaced. "
              + "Uninstalling it may permanently delete its data, sign-in state, and downloads.") + "\n\n" + code;
    AppForgeSkillZipDialog.message(this, t("安装操作失败", "Installation operation failed"), message);
    refresh();
  }

  private static String t(String chinese, String english) {
    return UiText.choose(chinese, english);
  }
}
