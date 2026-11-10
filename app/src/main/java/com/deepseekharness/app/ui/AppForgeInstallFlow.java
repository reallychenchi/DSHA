package com.deepseekharness.app.ui;

import android.app.Activity;
import android.content.ActivityNotFoundException;
import android.content.Intent;
import android.net.Uri;
import android.os.Bundle;
import android.provider.Settings;
import androidx.activity.result.ActivityResultLauncher;
import androidx.activity.result.contract.ActivityResultContracts;
import androidx.annotation.RequiresApi;
import androidx.appcompat.app.AppCompatActivity;
import androidx.core.content.FileProvider;
import com.deepseekharness.app.appforge.AppForgeSigning;
import com.deepseekharness.app.core.DiagnosticLog;
import com.deepseekharness.app.util.AppForgeFixturePatch;
import com.deepseekharness.app.util.UiText;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.UUID;
import java.util.concurrent.Callable;
import java.util.concurrent.CompletableFuture;
import java.util.function.Consumer;

/** 安装器接力只读取一次性缓存副本。安装状态以系统包的实际摘要为准。 */
@RequiresApi(30)
final class AppForgeInstallFlow {
  private static final String TASK = "appforge.install.task";
  private static final String FILE = "appforge.install.file";
  private final AppCompatActivity activity;
  private final AppForgeSigning signing;
  private final ActivityResultLauncher<Intent> installer;
  private UUID pending;
  private Path staged;
  private boolean busy;

  AppForgeInstallFlow(AppCompatActivity activity) {
    this.activity = activity;
    signing = new AppForgeSigning(activity);
    installer = activity.registerForActivityResult(new ActivityResultContracts.StartActivityForResult(),
        result -> finishInstall(result.getResultCode()));
  }

  void restore(Bundle saved) {
    if (saved == null || saved.getString(TASK) == null) return;
    String name = saved.getString(FILE);
    if (name != null && name.matches("install-[0-9]+\\.apk")) {
      pending = UUID.fromString(saved.getString(TASK));
      staged = activity.getCacheDir().toPath().resolve("appforge-install").resolve(name);
    }
  }

  void save(Bundle state) {
    if (pending != null && staged != null) {
      state.putString(TASK, pending.toString());
      state.putString(FILE, staged.getFileName().toString());
    }
  }

  void prepare(UUID task) {
    if (busy || pending != null) return;
    background(() -> signing.prepare(task), this::review);
  }

  private void review(AppForgeSigning.Receipt receipt) {
    if (receipt.installed()) {
      message(UiText.choose("改造版已安装", "Modified app installed"), AppForgeFixturePatch.INSTALL_PACKAGE);
      return;
    }
    new DshaDialogBuilder(activity)
        .setTitle(UiText.choose("已对齐并通过签名校验", "Aligned and signature verified"))
        .setMessage("READY_TO_INSTALL\n"
            + UiText.choose("原包签名不同，禁止覆盖。", "The original has a different signer and cannot be replaced.") + "\n"
            + AppForgeFixturePatch.PACKAGE + "\n\n"
            + UiText.choose("系统安装器将安装共存版本。", "The system installer will install the side-by-side app.") + "\n"
            + AppForgeFixturePatch.INSTALL_PACKAGE + "\nSHA-256 " + receipt.installSha())
        .setNegativeButton(android.R.string.cancel, null)
        .setPositiveButton(UiText.choose("打开系统安装器", "Open system installer"),
            (dialog, which) -> install(receipt))
        .show();
  }

  private void install(AppForgeSigning.Receipt receipt) {
    if (busy || pending != null) return;
    if (!activity.getPackageManager().canRequestPackageInstalls()) {
      requestSourcePermission(activity);
      return;
    }
    background(() -> signing.stageInstall(receipt), path -> {
      pending = receipt.task();
      staged = path;
      try {
        installer.launch(new Intent(Intent.ACTION_INSTALL_PACKAGE)
            .setData(uri(path))
            .addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
            .putExtra(Intent.EXTRA_RETURN_RESULT, true));
      } catch (RuntimeException failure) {
        Path file = staged;
        staged = null;
        pending = null;
        release(file);
        error(failure);
      }
    });
  }

  static void requestSourcePermission(AppCompatActivity activity) {
    new DshaDialogBuilder(activity)
        .setTitle(UiText.choose("需要系统安装来源授权", "Installer source permission required"))
        .setMessage(UiText.choose("允许本应用请求安装后，返回任务并重新打开系统安装器。",
            "Allow this app to request installation, then return to the task and open the installer again."))
        .setNegativeButton(android.R.string.cancel, null)
        .setPositiveButton(UiText.choose("打开系统设置", "Open settings"),
            (dialog, which) -> openSourceSettings(activity))
        .show();
  }

  static void openSourceSettings(AppCompatActivity activity) {
    try {
      activity.startActivity(new Intent(Settings.ACTION_MANAGE_UNKNOWN_APP_SOURCES,
          Uri.fromParts("package", activity.getPackageName(), null)));
    } catch (ActivityNotFoundException | SecurityException failure) {
      DiagnosticLog.record(activity, "APPFORGE_INSTALL_SETTINGS_FAILED", failure.getClass().getSimpleName());
      new DshaDialogBuilder(activity)
          .setMessage(UiText.choose("无法打开授权页面。请在系统设置中查找「安装未知应用」。",
              "Could not open the permission screen. Look for Install unknown apps in Android settings."))
          .setPositiveButton(android.R.string.ok, null).show();
    }
  }

  private void finishInstall(int result) {
    UUID task = pending;
    Path file = staged;
    pending = null;
    staged = null;
    if (task == null) return;
    release(file);
    background(() -> signing.inspect(task), receipt -> {
      if (receipt != null && receipt.installed()) review(receipt);
      else message(UiText.choose("安装未完成", "Installation did not complete"),
          (result == Activity.RESULT_CANCELED ? "INSTALL_RESULT_CANCELLED" : "INSTALL_RESULT_" + result)
              + "\n" + AppForgeFixturePatch.INSTALL_PACKAGE);
    });
  }

  private Uri uri(Path path) {
    return FileProvider.getUriForFile(activity, activity.getPackageName() + ".updates", path.toFile());
  }

  private void release(Path path) {
    try {
      activity.revokeUriPermission(uri(path), Intent.FLAG_GRANT_READ_URI_PERMISSION);
      Files.deleteIfExists(path);
    } catch (Exception failure) {
      DiagnosticLog.record(activity, "APPFORGE_INSTALL_CACHE_CLEANUP_FAILED", failure.getClass().getSimpleName());
    }
  }

  private <T> void background(Callable<T> action, Consumer<T> done) {
    busy = true;
    CompletableFuture.supplyAsync(() -> {
      try {
        return action.call();
      } catch (Exception failure) {
        throw new java.util.concurrent.CompletionException(failure);
      }
    }).whenComplete((value, failure) -> activity.runOnUiThread(() -> {
      busy = false;
      if (activity.isFinishing() || activity.isDestroyed()) {
        if (value instanceof Path path) release(path);
        return;
      }
      if (failure == null) done.accept(value);
      else error(failure.getCause() == null ? failure : failure.getCause());
    }));
  }

  private void error(Throwable failure) {
    String detail = failure.getMessage();
    String code = detail != null && detail.matches("APPFORGE_[A-Z_]+") ? detail : "APPFORGE_INSTALL_FAILED";
    DiagnosticLog.record(activity, code, failure.getClass().getSimpleName());
    android.util.Log.e("AppForge", code, failure);
    message(UiText.choose("签名或安装校验失败", "Signing or installation check failed"), code);
  }

  private void message(String title, String text) {
    new DshaDialogBuilder(activity).setTitle(title).setMessage(text)
        .setPositiveButton(android.R.string.ok, null).show();
  }
}
