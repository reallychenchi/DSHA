package com.deepseekharness.app.ui;

import android.content.Intent;
import android.net.Uri;
import android.provider.Settings;
import android.widget.Button;
import androidx.annotation.RequiresApi;
import androidx.appcompat.app.AppCompatActivity;
import com.deepseekharness.app.appforge.AppForgeApkStore;
import com.deepseekharness.app.appforge.AppForgeAppInventory;
import com.deepseekharness.app.core.DiagnosticLog;
import com.deepseekharness.app.util.UiText;
import java.io.IOException;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.CompletionException;
import java.util.function.BiConsumer;

/** 从系统可见应用中选择单 APK，并由用户发起私有只读提取。 */
@RequiresApi(30)
final class AppForgeInstalledApkDialog {
  private AppForgeInstalledApkDialog() {}

  static void open(AppCompatActivity activity, Button entryButton) {
    select(activity, entryButton, (inventory, selected) ->
        confirm(activity, entryButton, inventory, selected));
  }

  static void select(AppCompatActivity activity, Button entryButton,
      BiConsumer<AppForgeAppInventory, AppForgeAppInventory.Entry> onSelected) {
    var inventory = new AppForgeAppInventory(activity.getApplicationContext());
    entryButton.setEnabled(false);
    CompletableFuture.supplyAsync(inventory::list).whenComplete((entries, failure) ->
        activity.runOnUiThread(() -> {
          if (!visible(activity)) return;
          entryButton.setEnabled(true);
          if (failure != null) {
            showFailure(activity, failure);
            return;
          }
          if (entries.isEmpty()) {
            noVisibleApps(activity);
            return;
          }
          String[] labels = entries.stream().map(entry -> entry.label() + "\n"
              + entry.packageName() + " · " + entry.versionCode() + " · "
              + (entry.splitCount() == 0 ? "APK" : "Split (" + entry.splitCount() + ")"))
              .toArray(String[]::new);
          new DshaDialogBuilder(activity)
              .setTitle(UiText.choose("选择已安装应用", "Select installed app"))
              .setItems(labels, (dialog, index) -> {
                var selected = entries.get(index);
                if (selected.splitCount() != 0) {
                  message(activity, selected.label(), UiText.choose(
                      "此应用包含拆分 APK，当前单 APK 流程不处理这类应用。",
                      "This app contains split APKs. The single APK flow does not support it."));
                  return;
                }
                onSelected.accept(inventory, selected);
              })
              .setNegativeButton(android.R.string.cancel, null)
              .show();
        }));
  }

  private static void noVisibleApps(AppCompatActivity activity) {
    new DshaDialogBuilder(activity)
        .setTitle(UiText.choose("没有可见的其他应用", "No other apps are visible"))
        .setMessage(UiText.choose(
            "如果系统限制读取应用列表，可在本应用的权限设置中允许后重试。",
            "If your system limits access to the app list, allow it in this app’s settings and try again."))
        .setPositiveButton(UiText.choose("应用权限设置", "App permission settings"),
            (dialog, which) -> openPermissionSettings(activity))
        .setNegativeButton(android.R.string.cancel, null)
        .show();
  }

  static void openPermissionSettings(AppCompatActivity activity) {
    try {
      activity.startActivity(new Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS,
          Uri.fromParts("package", activity.getPackageName(), null)));
    } catch (android.content.ActivityNotFoundException | SecurityException failure) {
      DiagnosticLog.record(activity, "APPFORGE_APP_SETTINGS_FAILED", failure.getClass().getSimpleName());
      message(activity, UiText.choose("无法打开应用权限设置", "Could not open app permission settings"),
          "APPFORGE_APP_SETTINGS_FAILED");
    }
  }

  private static void confirm(AppCompatActivity activity, Button entryButton,
      AppForgeAppInventory inventory, AppForgeAppInventory.Entry selected) {
    new DshaDialogBuilder(activity)
        .setTitle(UiText.choose("提取原始 APK？", "Extract original APK?"))
        .setMessage(selected.label() + "\n" + selected.packageName() + "\n"
            + UiText.choose("只读副本会保存到本应用的私有任务目录。", "A read-only copy will be stored in the private task directory."))
        .setNegativeButton(android.R.string.cancel, null)
        .setNeutralButton(UiText.choose("发现适用 Skill", "Find compatible skills"),
            (dialog, which) -> AppForgeHarnessDialog.discover(activity, inventory, selected))
        .setPositiveButton(UiText.choose("提取", "Extract"),
            (dialog, which) -> extract(activity, entryButton, inventory, selected))
        .show();
  }

  private static void extract(AppCompatActivity activity, Button entryButton,
      AppForgeAppInventory inventory, AppForgeAppInventory.Entry selected) {
    entryButton.setEnabled(false);
    var context = activity.getApplicationContext();
    CompletableFuture.supplyAsync(() -> {
      try {
        return new AppForgeApkStore(context).extract(inventory, selected);
      } catch (IOException failure) {
        throw new CompletionException(failure);
      }
    }).whenComplete((receipt, failure) -> activity.runOnUiThread(() -> {
      if (!visible(activity)) return;
      entryButton.setEnabled(true);
      if (failure != null) {
        showFailure(activity, failure);
        return;
      }
      message(activity, UiText.choose("原始 APK 已提取", "Original APK extracted"),
          receipt.packageName() + "\nEXTRACTED\n" + receipt.taskId()
              + "\nSHA-256 " + receipt.sha256() + "\n" + receipt.bytes() + " B");
    }));
  }

  private static boolean visible(AppCompatActivity activity) {
    return !activity.isFinishing() && !activity.isDestroyed();
  }

  private static void showFailure(AppCompatActivity activity, Throwable failure) {
    Throwable cause = failure instanceof CompletionException && failure.getCause() != null
        ? failure.getCause() : failure;
    String error = cause.getMessage();
    String code = error != null && error.matches("APPFORGE_[A-Z_]+") ? error : "APPFORGE_EXTRACTION_IO_FAILED";
    DiagnosticLog.record(activity, code, cause.getClass().getSimpleName());
    message(activity, UiText.choose("无法提取 APK", "Could not extract APK"), code);
  }

  private static void message(AppCompatActivity activity, String title, String text) {
    new DshaDialogBuilder(activity).setTitle(title).setMessage(text)
        .setPositiveButton(android.R.string.ok, null).show();
  }
}
