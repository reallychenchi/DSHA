package com.deepseekharness.app.ui;

import android.content.DialogInterface;
import android.graphics.Typeface;
import android.text.InputType;
import android.widget.EditText;
import android.widget.ScrollView;
import android.widget.TextView;
import androidx.annotation.RequiresApi;
import androidx.appcompat.app.AppCompatActivity;
import com.deepseekharness.app.core.AppForgeHarnessCommand;
import com.deepseekharness.app.core.DiagnosticLog;
import com.deepseekharness.app.util.SensitiveData;
import com.deepseekharness.app.util.UiText;
import java.io.IOException;

@RequiresApi(30)
final class AppForgeHarnessCommandDialog {
  private AppForgeHarnessCommandDialog() {}

  static void open(AppCompatActivity activity) {
    var command = new EditText(activity);
    command.setInputType(InputType.TYPE_CLASS_TEXT | InputType.TYPE_TEXT_FLAG_MULTI_LINE
        | InputType.TYPE_TEXT_FLAG_NO_SUGGESTIONS);
    command.setTypeface(Typeface.MONOSPACE);
    command.setMaxLines(8);
    command.setHint(UiText.choose("输入要交给 Harness 的 Shell 命令", "Enter a shell command for Harness"));
    var dialog = new DshaDialogBuilder(activity)
        .setTitle(UiText.choose("Harness 扩展命令", "Harness extension command"))
        .setView(command)
        .setNegativeButton(android.R.string.cancel, null)
        .setPositiveButton(UiText.choose("发起工具请求", "Request tool call"), null).show();
    dialog.getButton(DialogInterface.BUTTON_POSITIVE).setOnClickListener(v -> {
      try {
        var run = AppForgeHarnessCommand.start(activity, command.getText().toString());
        dialog.dismiss();
        load(activity, run);
      } catch (IOException failure) {
        command.setError(AppForgeHarnessCommand.code(failure, "APPFORGE_COMMAND_FAILED"));
      }
    });
  }

  private static void load(AppCompatActivity activity, AppForgeHarnessCommand run) {
    var loading = new DshaDialogBuilder(activity)
        .setTitle(UiText.choose("正在等待 Harness 工具请求", "Waiting for Harness tool call"))
        .setNegativeButton(android.R.string.cancel, null).show();
    loading.setOnDismissListener(ignored -> run.cancel());
    run.review().whenComplete((review, failure) -> activity.runOnUiThread(() -> {
      if (activity.isFinishing() || activity.isDestroyed() || !loading.isShowing()) {
        run.cancel();
        return;
      }
      loading.setOnDismissListener(null);
      loading.dismiss();
      if (failure == null) review(activity, run, review);
      else failure(activity, failure);
    }));
  }

  private static void review(AppCompatActivity activity, AppForgeHarnessCommand run,
      AppForgeHarnessCommand.Review request) {
    var body = new TextView(activity);
    int padding = Math.round(24 * activity.getResources().getDisplayMetrics().density);
    body.setPadding(padding, padding, padding, padding);
    body.setTypeface(Typeface.MONOSPACE);
    body.setText(UiText.choose("来源：Harness ToolRuntime\n访问范围：隔离 Android UID，无网络权限或宿主文件。\n目标：本次命令请求 ",
        "Source: Harness ToolRuntime\nScope: isolated Android UID with no network permission or host files.\nTarget: current command request ")
        + request.id() + "\n" + request.tool() + "\nSHA-256 " + request.sha() + "\n\n" + request.command());
    var scroll = new ScrollView(activity);
    scroll.addView(body);
    var dialog = new DshaDialogBuilder(activity)
        .setTitle(UiText.choose("审核 Harness 命令", "Review Harness command"))
        .setView(scroll)
        .setNegativeButton(UiText.choose("拒绝", "Deny"), null)
        .setPositiveButton(UiText.choose("仅批准本次", "Approve once"), null).show();
    dialog.setOnDismissListener(ignored -> {
      run.deny();
      if (!activity.isFinishing() && !activity.isDestroyed()) awaitResult(activity, run);
    });
    dialog.getButton(DialogInterface.BUTTON_POSITIVE).setOnClickListener(v -> {
      dialog.setOnDismissListener(null);
      dialog.dismiss();
      run.approve();
      awaitResult(activity, run);
    });
  }

  private static void awaitResult(AppCompatActivity activity, AppForgeHarnessCommand run) {
    var progress = new DshaDialogBuilder(activity)
        .setTitle(UiText.choose("等待 Harness 工具结果", "Waiting for Harness tool result"))
        .setNegativeButton(UiText.choose("取消命令", "Cancel command"), null).show();
    progress.setOnDismissListener(ignored -> run.cancel());
    run.result().whenComplete((receipt, error) -> activity.runOnUiThread(() -> {
      if (activity.isFinishing() || activity.isDestroyed() || !progress.isShowing()) return;
      progress.setOnDismissListener(null);
      progress.dismiss();
      if (error != null) {
        failure(activity, error);
      } else if (!"completed".equals(receipt.state())) {
        AppForgeSkillZipDialog.message(activity,
            UiText.choose("Harness 已收到拒绝或失败", "Harness received denial or failure"), receipt.code());
      } else {
        String output = SensitiveData.redact(receipt.output()).replaceAll("[\\p{Cc}&&[^\\n\\t]]|\\p{Cf}", " ");
        AppForgeSkillZipDialog.message(activity,
            UiText.choose("Harness 已收到命令结果", "Harness received command result"),
            UiText.choose("退出码 ", "Exit code ") + receipt.exit() + "\n\n" + output);
      }
    }));
  }

  private static void failure(AppCompatActivity activity, Throwable error) {
    String code = AppForgeHarnessCommand.code(error, "APPFORGE_COMMAND_FAILED");
    DiagnosticLog.record(activity, code, "operation=harness-command");
    AppForgeSkillZipDialog.message(activity,
        UiText.choose("Harness 命令未完成", "Harness command incomplete"), code);
  }
}
