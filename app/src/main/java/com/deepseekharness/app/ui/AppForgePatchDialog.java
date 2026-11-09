package com.deepseekharness.app.ui;

import android.widget.Button;
import androidx.annotation.RequiresApi;
import androidx.appcompat.app.AppCompatActivity;
import com.deepseekharness.app.appforge.AppForgePatchStore;
import com.deepseekharness.app.core.DiagnosticLog;
import com.deepseekharness.app.util.AppForgeFixturePatch;
import com.deepseekharness.app.util.UiText;
import java.io.IOException;
import java.util.UUID;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.CompletionException;
import java.util.function.Consumer;

/** 只显示固定补丁的实际内容，执行只能来自这一轮明确的批准。 */
@RequiresApi(30)
final class AppForgePatchDialog {
  @FunctionalInterface
  private interface Action<T> {
    T run(AppForgePatchStore store) throws IOException;
  }

  private AppForgePatchDialog() {}

  static void open(AppCompatActivity activity, Button button, AppForgeInstallFlow install) {
    work(activity, button, AppForgePatchStore::eligibleTasks, tasks -> {
      if (tasks.isEmpty()) {
        message(activity, UiText.choose("没有可改造的任务", "No supported tasks"),
            UiText.choose("请先从应用清单提取 AppForge Sprint 0 Closeout 测试夹具。",
                "Extract the AppForge Sprint 0 Closeout fixture from the installed apps first."));
        return;
      }
      String[] labels = tasks.stream().map(UUID::toString).toArray(String[]::new);
      new DshaDialogBuilder(activity)
          .setTitle(UiText.choose("选择改造任务", "Select modification task"))
          .setItems(labels, (dialog, index) -> work(activity, button,
              store -> store.prepare(tasks.get(index)), plan -> review(activity, button, plan, install)))
          .setNegativeButton(android.R.string.cancel, null)
          .show();
    });
  }

  private static void review(AppCompatActivity activity, Button button, AppForgePatchStore.Plan plan,
      AppForgeInstallFlow install) {
    if (plan.outputSha() != null) {
      receipt(activity, plan, install);
      return;
    }
    Runnable cancel = () -> work(activity, button, store -> {
      store.cancel(plan);
      return plan.taskId();
    }, id -> message(activity, UiText.choose("已取消改造", "Modification cancelled"), id.toString()));
    new DshaDialogBuilder(activity)
        .setTitle(UiText.choose("审核资源文字替换", "Review resource text replacement"))
        .setMessage(AppForgeFixturePatch.PACKAGE + "\n" + AppForgeFixturePatch.RESOURCE + "\n"
            + AppForgeFixturePatch.BEFORE + "\n→ " + AppForgeFixturePatch.AFTER + "\n\n"
            + UiText.choose("仅生成未签名工作产物。", "Creates an unsigned work artifact.") + "\n"
            + plan.taskId() + "\nSHA-256 " + plan.digest())
        .setPositiveButton(UiText.choose("批准并修改", "Approve and patch"),
            (dialog, which) -> work(activity, button,
                store -> store.approveAndApply(plan), result -> receipt(activity, result, install)))
        .setNegativeButton(android.R.string.cancel, (dialog, which) -> cancel.run())
        .setOnCancelListener(dialog -> cancel.run())
        .show();
  }

  private static void receipt(AppCompatActivity activity, AppForgePatchStore.Plan plan,
      AppForgeInstallFlow install) {
    new DshaDialogBuilder(activity)
        .setTitle(UiText.choose("资源文字已修改", "Resource text patched"))
        .setMessage(plan.state() + "\n" + plan.taskId() + "\nSHA-256 " + plan.outputSha())
        .setNegativeButton(android.R.string.cancel, null)
        .setPositiveButton(UiText.choose("签名并校验", "Sign and verify"),
            (dialog, which) -> install.prepare(plan.taskId()))
        .show();
  }

  private static <T> void work(AppCompatActivity activity, Button button, Action<T> action,
      Consumer<T> success) {
    button.setEnabled(false);
    var context = activity.getApplicationContext();
    CompletableFuture.supplyAsync(() -> {
      try (var store = new AppForgePatchStore(context)) {
        return action.run(store);
      } catch (IOException failure) {
        throw new CompletionException(failure);
      }
    }).whenComplete((value, failure) -> activity.runOnUiThread(() -> {
      if (activity.isFinishing() || activity.isDestroyed()) return;
      button.setEnabled(true);
      if (failure == null) {
        success.accept(value);
        return;
      }
      Throwable cause = failure instanceof CompletionException && failure.getCause() != null
          ? failure.getCause() : failure;
      String error = cause.getMessage();
      String code = error != null && error.matches("APPFORGE_[A-Z_]+") ? error : "APPFORGE_PATCH_FAILED";
      DiagnosticLog.record(context, code, cause.getClass().getSimpleName());
      message(activity, UiText.choose("改造失败", "Modification failed"), code);
    }));
  }

  private static void message(AppCompatActivity activity, String title, String text) {
    new DshaDialogBuilder(activity).setTitle(title).setMessage(text)
        .setPositiveButton(android.R.string.ok, null).show();
  }
}
