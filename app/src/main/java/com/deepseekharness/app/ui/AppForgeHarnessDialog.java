package com.deepseekharness.app.ui;

import android.content.Intent;
import androidx.annotation.RequiresApi;
import androidx.appcompat.app.AppCompatActivity;
import androidx.core.content.FileProvider;
import com.deepseekharness.app.appforge.AppForgeAppInventory;
import com.deepseekharness.app.appforge.AppForgeHarnessJob;
import com.deepseekharness.app.core.DiagnosticLog;
import com.deepseekharness.app.util.UiText;
import java.io.IOException;
import java.util.concurrent.Callable;
import java.util.concurrent.CompletableFuture;
import java.util.function.Consumer;

/** Harness 计划显示和批准由 Android 负责。 */
@RequiresApi(30)
final class AppForgeHarnessDialog {
  private AppForgeHarnessDialog() {}

  static void open(AppCompatActivity activity, AppForgeAppInventory inventory,
      AppForgeAppInventory.Entry selected) {
    if (!AppForgeHarnessJob.SOURCE.equals(selected.packageName())) {
      message(activity, selected.label(), UiText.choose(
          "此版本的 apk-ad-removal 仅支持自有广告夹具。",
          "This version of apk-ad-removal supports the self-owned ad fixture only."));
      return;
    }
    var job = new AppForgeHarnessJob(activity);
    new DshaDialogBuilder(activity)
        .setTitle("Harness · apk-ad-removal")
        .setMessage(selected.label() + "\n" + selected.packageName() + "\n"
            + UiText.choose("分析并生成待审核计划。", "Analyze and prepare a plan for review."))
        .setNegativeButton(android.R.string.cancel, null)
        .setPositiveButton(UiText.choose("分析广告夹具", "Analyze ad fixture"),
            (dialog, which) -> work(activity, () -> job.analyze(inventory, selected),
                plan -> review(activity, job, plan)))
        .show();
  }

  private static void review(AppCompatActivity activity, AppForgeHarnessJob job, AppForgeHarnessJob.Plan plan) {
    Runnable cancel = () -> work(activity, () -> {
      job.cancel(plan);
      return plan.taskId();
    }, id -> message(activity, UiText.choose("已取消广告改造", "Ad modification cancelled"), id.toString()));
    new DshaDialogBuilder(activity)
        .setTitle(UiText.choose("审核 Harness 去广告计划", "Review Harness ad-removal plan"))
        .setMessage("apk-ad-removal\n" + AppForgeHarnessJob.SOURCE + "\n"
            + "fixture_ad_enabled: true → false\n" + AppForgeHarnessJob.TARGET + "\n"
            + UiText.choose("原版保留，安装由系统确认。", "The original is retained. Android confirms installation.") + "\n"
            + plan.taskId() + "\nSHA-256 " + plan.digest())
        .setNegativeButton(android.R.string.cancel, (dialog, which) -> cancel.run())
        .setOnCancelListener(dialog -> cancel.run())
        .setPositiveButton(UiText.choose("批准 Harness 构建", "Approve Harness build"), (dialog, which) ->
            work(activity, () -> job.approveAndBuild(plan), artifact -> ready(activity, job, artifact)))
        .show();
  }

  private static void ready(AppCompatActivity activity, AppForgeHarnessJob job, AppForgeHarnessJob.Artifact artifact) {
    new DshaDialogBuilder(activity)
        .setTitle(UiText.choose("Harness 改造包已签名", "Harness APK signed"))
        .setMessage("READY_TO_INSTALL\n" + AppForgeHarnessJob.TARGET + "\n"
            + UiText.choose("共存版已安装时，仅允许同签名、同版本更新。\n",
                "An installed variant can only be updated with the same signer and version.\n")
            + artifact.taskId() + "\nSHA-256 " + artifact.sha())
        .setNegativeButton(android.R.string.cancel, null)
        .setPositiveButton(UiText.choose("安装去广告共存版", "Install side-by-side variant"), (dialog, which) -> {
          if (!activity.getPackageManager().canRequestPackageInstalls()) {
            message(activity, UiText.choose("需要系统安装来源授权", "Installer source permission required"),
                UiText.choose("请在系统设置允许本应用请求安装。", "Allow this app to request installation in Android settings."));
            return;
          }
          work(activity, () -> job.stageInstall(artifact), path -> {
            try {
              var uri = FileProvider.getUriForFile(activity, activity.getPackageName() + ".updates", path.toFile());
              activity.startActivity(new Intent(Intent.ACTION_VIEW)
                  .setDataAndType(uri, "application/vnd.android.package-archive")
                  .addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION));
            } catch (RuntimeException error) {
              failure(activity, error);
            }
          });
        })
        .show();
  }

  private static <T> void work(AppCompatActivity activity, Callable<T> action, Consumer<T> done) {
    CompletableFuture.supplyAsync(() -> {
      try {
        return action.call();
      } catch (InterruptedException interrupted) {
        Thread.currentThread().interrupt();
        throw new java.util.concurrent.CompletionException(interrupted);
      } catch (Exception error) {
        throw new java.util.concurrent.CompletionException(error);
      }
    }).whenComplete((value, error) -> activity.runOnUiThread(() -> {
      if (activity.isFinishing() || activity.isDestroyed()) return;
      if (error == null) done.accept(value);
      else failure(activity, error.getCause() == null ? error : error.getCause());
    }));
  }

  private static void failure(AppCompatActivity activity, Throwable error) {
    String detail = error.getMessage();
    String code = detail != null && detail.matches("APPFORGE_[A-Z_]+") ? detail : "APPFORGE_HARNESS_FAILED";
    DiagnosticLog.record(activity, code, error.getClass().getSimpleName());
    android.util.Log.e("AppForge", code, error);
    String description = switch (code) {
      case "APPFORGE_HARNESS_START_REQUIRED" ->
          UiText.choose("请先在「启动」页启动 DSHA，再返回此任务。",
              "Start DSHA on the Launch tab before returning to this task.");
      case "APPFORGE_HARNESS_TARGET_CONFLICT" ->
          UiText.choose("共存包名已被不同签名或版本占用，已停止安装。",
              "The variant package has a different signer or version. Installation was blocked.");
      default -> code;
    };
    message(activity, UiText.choose("Harness 任务失败", "Harness task failed"), description);
  }

  private static void message(AppCompatActivity activity, String title, String content) {
    new DshaDialogBuilder(activity).setTitle(title).setMessage(content)
        .setPositiveButton(android.R.string.ok, null).show();
  }
}
