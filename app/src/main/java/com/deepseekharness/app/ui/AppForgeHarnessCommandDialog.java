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

  static void open(AppCompatActivity activity, boolean modelTurn) {
    var command = new EditText(activity);
    command.setInputType(InputType.TYPE_CLASS_TEXT | InputType.TYPE_TEXT_FLAG_MULTI_LINE
        | InputType.TYPE_TEXT_FLAG_NO_SUGGESTIONS);
    command.setTypeface(Typeface.MONOSPACE);
    command.setMaxLines(8);
    command.setHint(modelTurn ? UiText.choose("输入本次模型请求", "Enter a prompt")
        : UiText.choose("输入要交给 Harness 的 Shell 命令", "Enter a shell command for Harness"));
    var builder = new DshaDialogBuilder(activity)
        .setTitle(modelTurn ? UiText.choose("监督模型请求", "Supervised model request")
            : UiText.choose("Harness 扩展命令", "Harness extension command"))
        .setView(command)
        .setNegativeButton(android.R.string.cancel, null)
        .setPositiveButton(modelTurn ? UiText.choose("发送给 DeepSeek", "Send to DeepSeek")
            : UiText.choose("发起工具请求", "Request tool call"), null);
    if (modelTurn) builder.setMessage(UiText.choose(
        "本次提示词将发送给 DeepSeek。每次请求最多批准一条隔离 Shell 命令。批准时将单独说明结果发送范围。",
        "This prompt is sent to DeepSeek. Each request can approve one isolated shell command. The approval shows where the result is sent."));
    var dialog = builder.show();
    dialog.getButton(DialogInterface.BUTTON_POSITIVE).setOnClickListener(v -> {
      try {
        String text = command.getText().toString();
        var run = modelTurn ? AppForgeHarnessCommand.startModelTurn(activity, text)
            : AppForgeHarnessCommand.start(activity, text);
        dialog.dismiss();
        load(activity, run);
      } catch (IOException failure) {
        command.setError(AppForgeHarnessCommand.code(failure, "APPFORGE_COMMAND_FAILED"));
      }
    });
  }

  private static void load(AppCompatActivity activity, AppForgeHarnessCommand run) {
    var loading = new DshaDialogBuilder(activity)
        .setTitle(run.modelTurn() ? UiText.choose("正在等待模型回复或工具请求", "Waiting for model reply or tool request")
            : UiText.choose("正在等待 Harness 工具请求", "Waiting for Harness tool call"))
        .setNegativeButton(android.R.string.cancel, null).show();
    loading.setOnDismissListener(ignored -> run.cancel());
    run.review().whenComplete((review, failure) -> activity.runOnUiThread(() -> {
      if (activity.isFinishing() || activity.isDestroyed() || !loading.isShowing()) {
        run.cancel();
        return;
      }
      loading.setOnDismissListener(null);
      loading.dismiss();
      if (failure != null) failure(activity, failure);
      else if (review == null) awaitResult(activity, run);
      else review(activity, run, review);
    }));
  }

  private static void review(AppCompatActivity activity, AppForgeHarnessCommand run,
      AppForgeHarnessCommand.Review request) {
    var body = new TextView(activity);
    int padding = Math.round(24 * activity.getResources().getDisplayMetrics().density);
    body.setPadding(padding, padding, padding, padding);
    body.setTypeface(Typeface.MONOSPACE);
    String modelScope = request.modelTurn() ? UiText.choose(
        "来源：本次 DeepSeek 模型请求。批准后，退出码和脱敏输出会发送给 DeepSeek。\n",
        "Source: current DeepSeek model request. Approval sends the exit code and redacted output to DeepSeek.\n") : "";
    body.setText(modelScope + UiText.choose("来源：Harness ToolRuntime\n访问范围：隔离 Android UID，无网络权限或宿主文件。\n目标：本次命令请求 ",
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
    run.result().whenComplete((completion, error) -> activity.runOnUiThread(() -> {
      if (activity.isFinishing() || activity.isDestroyed() || !progress.isShowing()) return;
      progress.setOnDismissListener(null);
      progress.dismiss();
      if (error != null) {
        failure(activity, error);
      } else {
        showCompletion(activity, completion);
      }
    }));
  }

  private static void showCompletion(AppCompatActivity activity, AppForgeHarnessCommand.Completion completion) {
    var receipt = completion.receipt();
    String answer = display(completion.answer());
    String title = UiText.choose("模型回复", "Model reply");
    String summary = "";
    if (receipt != null) {
      if ("completed".equals(receipt.state())) {
        title = UiText.choose("Harness 已收到命令结果", "Harness received command result");
        summary = UiText.choose("退出码 ", "Exit code ") + receipt.exit() + "\n\n" + display(receipt.output());
      } else {
        title = UiText.choose("Harness 已收到拒绝或失败", "Harness received denial or failure");
        summary = receipt.code();
      }
    }
    String message = summary.isEmpty() || answer.isEmpty() ? summary + answer : summary + "\n\n" + answer;
    AppForgeSkillZipDialog.message(activity, title, message);
  }

  private static String display(String text) {
    return SensitiveData.redact(text).replaceAll("[\\p{Cc}&&[^\\n\\t]]|\\p{Cf}", " ");
  }

  private static void failure(AppCompatActivity activity, Throwable error) {
    String code = AppForgeHarnessCommand.code(error, "APPFORGE_COMMAND_FAILED");
    DiagnosticLog.record(activity, code, "operation=harness-command");
    String message = switch (code) {
      case "APPFORGE_MODEL_KEY_REQUIRED" -> UiText.choose("请先配置 DeepSeek API Key，再重新发送。",
          "Configure a DeepSeek API key before sending again.");
      case "APPFORGE_MODEL_INCOMPLETE" -> UiText.choose("模型会话未完成。若已批准命令，请先核对其结果。需要时可发起新请求。",
          "The model turn did not finish. Check the result of any command you approved before sending a new request.");
      case "APPFORGE_MODEL_KEY_UNAVAILABLE" -> UiText.choose("暂时无法读取 DeepSeek API Key。",
          "The DeepSeek API key could not be read.");
      default -> code;
    };
    AppForgeSkillZipDialog.message(activity,
        UiText.choose("Harness 请求未完成", "Harness request incomplete"), message);
  }
}
