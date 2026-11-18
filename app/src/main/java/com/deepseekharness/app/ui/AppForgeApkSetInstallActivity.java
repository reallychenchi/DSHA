package com.deepseekharness.app.ui;

import android.content.Intent;
import android.content.pm.PackageInstaller;
import android.net.Uri;
import android.os.Bundle;
import android.os.Handler;
import android.os.Looper;
import android.widget.Button;
import android.widget.LinearLayout;
import android.widget.ScrollView;
import android.widget.TextView;
import androidx.activity.result.contract.ActivityResultContracts;
import androidx.annotation.RequiresApi;
import androidx.appcompat.app.AppCompatActivity;
import com.deepseekharness.app.appforge.AppForgeApkSetInstaller;
import com.deepseekharness.app.appforge.AppForgeApkStore;
import com.deepseekharness.app.core.AppForgeAccess;
import com.deepseekharness.app.core.DiagnosticLog;
import com.deepseekharness.app.util.UiText;
import com.deepseekharness.app.util.AppForgeApkSetCompatibility;
import java.util.concurrent.Callable;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.CompletionException;
import java.util.function.Consumer;

@RequiresApi(30)
public class AppForgeApkSetInstallActivity extends AppCompatActivity {
  private final Handler handler = new Handler(Looper.getMainLooper());
  private final Runnable poll = this::refresh;
  private AppForgeApkSetInstaller installer;
  private AppForgeApkSetInstaller.State state;
  private AppForgeApkSetInstaller.Preview preview;
  private Uri selected;
  private TextView details;
  private Button choose, submit, confirm, abandon;
  private boolean resumed, busy;

  private final androidx.activity.result.ActivityResultLauncher<String[]> picker =
      registerForActivityResult(new ActivityResultContracts.OpenDocument(), uri -> {
        if (uri == null || !AppForgeAccess.allowsWorkbench()) return;
        selected = null;
        preview = null;
        work(() -> installer.preview(uri), result -> {
          selected = uri;
          preview = result;
          render(state);
        });
      });

  static void open(AppCompatActivity activity) {
    activity.startActivity(new Intent(activity, AppForgeApkSetInstallActivity.class));
  }

  @Override protected void onCreate(Bundle saved) {
    super.onCreate(saved);
    if (!AppForgeAccess.enabled() || android.os.Build.VERSION.SDK_INT < 30) {
      finish();
      return;
    }
    installer = new AppForgeApkSetInstaller(this);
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
    choose = button(body, t("选择已配好的 APK 集合", "Choose a prepared APK set"), () -> picker.launch(new String[]{"*/*"}));
    submit = button(body, t("审核并提交安装", "Review and request installation"), this::review);
    confirm = button(body, t("打开系统安装器", "Open system installer"), () -> work(installer::takeConfirmation, this::openInstaller));
    abandon = button(body, t("结束待确认安装", "End pending installation"), this::reviewAbandon);
    render(null);
  }

  @Override protected void onResume() {
    super.onResume();
    resumed = true;
    refresh();
  }

  @Override protected void onPause() {
    resumed = false;
    handler.removeCallbacks(poll);
    super.onPause();
  }

  private Button button(LinearLayout body, String text, Runnable action) {
    var button = new Button(this);
    button.setText(text);
    button.setOnClickListener(v -> {
      if (!busy) action.run();
    });
    body.addView(button);
    return button;
  }

  private void refresh() {
    if (installer != null && resumed && !busy) work(installer::state, this::render);
  }

  private void render(AppForgeApkSetInstaller.State value) {
    state = value;
    boolean pending = value != null && (value.outcome() == AppForgeApkSetInstaller.Outcome.WAITING
        || value.outcome() == AppForgeApkSetInstaller.Outcome.PENDING);
    boolean full = AppForgeAccess.allowsWorkbench();
    var limit = installer.installationLimit();
    var text = new StringBuilder(t("APK 集合安装", "APK set installation"));
    if (limit != AppForgeApkSetCompatibility.Limit.NONE) {
      text.append("\n\n").append(limit == AppForgeApkSetCompatibility.Limit.COLOROS_BASE_ONLY
          ? t("当前 ColorOS 安装器版本会把集合改成仅安装基础包，本版本在此设备上禁止集合安装。仍可预览集合；已安装应用可从应用列表只读提取。单 APK 安装不受影响。",
              "This ColorOS installer version replaces a set with a base-only installation. APK set installation is blocked on this device. Set preview, extraction of installed apps and single APK installation remain available.")
          : t("当前 MIUI 安装器版本拒绝此 Android 版本的集合安装，本版本在此设备上禁止提交集合。仍可预览集合；已安装应用可从应用列表只读提取。单 APK 安装不受影响。",
              "This MIUI installer version rejects APK set sessions on this Android version. Set submission is blocked on this device. Set preview, extraction of installed apps and single APK installation remain available."));
    }
    if (preview != null) {
      var identity = preview.identity();
      text.append("\n\n").append(identity.packageName()).append(" · ").append(identity.versionCode())
          .append("\n").append(t("拆分 ", "Splits ")).append(String.join(", ", identity.splits()))
          .append("\n").append(t("证书 SHA-256 ", "Certificate SHA-256 "))
          .append(String.join("\n", identity.signerSha256()))
          .append("\n").append(t("集合 SHA-256 ", "Archive SHA-256 ")).append(preview.archiveSha());
    }
    if (value != null) {
      text.append("\n\n").append(value.packageName()).append("\n").append(outcome(value));
      if (value.systemStatus() != null)
        text.append("\n").append(t("系统状态码 ", "System status code ")).append(value.systemStatus());
    }
    if (!android.text.TextUtils.equals(details.getText(), text)) details.setText(text);
    choose.setEnabled(full && !pending);
    submit.setEnabled(full && limit == AppForgeApkSetCompatibility.Limit.NONE && !pending && preview != null);
    confirm.setEnabled(full && limit == AppForgeApkSetCompatibility.Limit.NONE && pending && value.canConfirm());
    abandon.setEnabled(pending);
    handler.removeCallbacks(poll);
    if (resumed && pending) handler.postDelayed(poll, 800);
  }

  private String outcome(AppForgeApkSetInstaller.State value) {
    return switch (value.outcome()) {
      case WAITING -> t("等待系统安装结果。", "Waiting for Android to report the installation result.");
      case PENDING -> t("等待系统确认。", "Waiting for system confirmation.");
      case INSTALLED -> t("已安装，基础包和拆分包摘要一致。", "Installed, with matching base and split digests.");
      case CANCELLED -> t("安装已取消。", "Installation cancelled.");
      case FAILED -> switch (value.systemStatus()) {
        case PackageInstaller.STATUS_FAILURE_CONFLICT ->
            t("系统检测到包名、签名或权限冲突。", "Android detected a package, signing or permission conflict.");
        case PackageInstaller.STATUS_FAILURE_INCOMPATIBLE ->
            t("APK 集合与设备不兼容。", "The APK set is incompatible with this device.");
        case PackageInstaller.STATUS_FAILURE_STORAGE ->
            t("设备存储不足或不可用。", "Device storage is insufficient or unavailable.");
        case PackageInstaller.STATUS_FAILURE_BLOCKED ->
            t("系统策略阻止了集合安装。", "Android policy blocked this installation.");
        case PackageInstaller.STATUS_FAILURE_INVALID ->
            t("系统判定 APK 集合无效。", "Android found the APK set invalid.");
        default -> t("系统拒绝了集合安装。", "Android rejected the APK set installation.");
      };
      case UNCONFIRMED -> t("未能核对设备上的完整安装结果。", "The complete installed APK set could not be verified.");
    };
  }

  private void review() {
    var approved = preview;
    var source = selected;
    if (approved == null || source == null || !AppForgeAccess.allowsWorkbench()) return;
    if (!getPackageManager().canRequestPackageInstalls()) {
      AppForgeInstallFlow.requestSourcePermission(this);
      return;
    }
    new DshaDialogBuilder(this).setTitle(t("提交 APK 集合安装？", "Request APK set installation?"))
        .setMessage(approved.identity().packageName() + "\nSHA-256 " + approved.archiveSha() + "\n\n"
            + t("仅用于首次安装。请在 Android 界面核对目标；若提示更新，选择取消。",
                "This flow is for a first installation. Check the target in Android and cancel if prompted to update."))
        .setNegativeButton(android.R.string.cancel, null)
        .setPositiveButton(t("提交给系统", "Submit to Android"), (dialog, which) -> {
          if (busy || preview != approved) return;
          work(() -> {
            installer.submit(source, approved);
            return installer.state();
          }, result -> {
            preview = null;
            selected = null;
            render(result);
          });
        }).show();
  }

  private void reviewAbandon() {
    new DshaDialogBuilder(this).setTitle(t("结束待确认安装？", "End the pending installation?"))
        .setNegativeButton(android.R.string.cancel, null)
        .setPositiveButton(t("结束", "End installation"), (dialog, which) -> {
          if (busy) return;
          work(() -> {
            installer.abandon();
            return installer.state();
          }, this::render);
        }).show();
  }

  private void openInstaller(Intent action) {
    if (!resumed || !AppForgeAccess.allowsWorkbench()) return;
    try {
      startActivity(action);
    } catch (RuntimeException failure) {
      error("APPFORGE_APKSET_CONFIRM_UNAVAILABLE");
      refresh();
    }
  }

  private <T> void work(Callable<T> operation, Consumer<T> complete) {
    busy = true;
    CompletableFuture.supplyAsync(() -> {
      try {
        return operation.call();
      } catch (Exception failure) {
        throw new CompletionException(failure);
      }
    }).whenComplete((value, failure) -> runOnUiThread(() -> {
      busy = false;
      if (isFinishing() || isDestroyed()) return;
      if (failure == null) complete.accept(value);
      else {
        String code = failure.getCause() == null ? "" : failure.getCause().getMessage();
        error(code != null && code.matches("APPFORGE_[A-Z_]{1,80}") ? code : "APPFORGE_APKSET_INSTALL_FAILED");
      }
    }));
  }

  private void error(String code) {
    DiagnosticLog.record(this, code, "APK set installation");
    String reason = switch (code) {
      case "APPFORGE_APKSET_TARGET_PRESENT" ->
          t("此设备已有同包名应用。集合安装已拦截。", "An app with this package name is installed. The request was blocked.");
      case "APPFORGE_APKSET_CHANGED" ->
          t("所选文件已变化，请重新选择并审核。", "The selected file changed. Select and review it again.");
      case "APPFORGE_APKSET_CONFIRM_UNAVAILABLE" ->
          t("系统确认已不可用。可结束待确认会话后重试。", "System confirmation is unavailable. End the pending session before trying again.");
      case AppForgeApkStore.STORAGE_INSUFFICIENT ->
          t("设备剩余空间不足，无法暂存 APK 集合。释放空间后可重试。",
              "There is not enough free space to stage the APK set. Free up space and try again.");
      default -> t("请核对集合、安装来源授权及系统状态。", "Check the APK set, installer source permission and system status.");
    };
    AppForgeSkillZipDialog.message(this, t("APK 集合安装操作失败", "APK set installation operation failed"),
        reason + "\n" + code);
  }

  private static String t(String chinese, String english) { return UiText.choose(chinese, english); }
}
