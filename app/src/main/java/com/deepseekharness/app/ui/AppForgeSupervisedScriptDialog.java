package com.deepseekharness.app.ui;

import android.graphics.Typeface;
import android.widget.ScrollView;
import android.widget.TextView;
import androidx.annotation.RequiresApi;
import androidx.appcompat.app.AppCompatActivity;
import com.deepseekharness.app.core.AppForgeSupervisedScripts;
import com.deepseekharness.app.core.DiagnosticLog;
import com.deepseekharness.app.skills.SkillZipInbox;
import com.deepseekharness.app.util.SensitiveData;
import com.deepseekharness.app.util.UiText;
import java.io.IOException;
import java.util.List;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.CompletionException;

@RequiresApi(30)
final class AppForgeSupervisedScriptDialog {
  private AppForgeSupervisedScriptDialog() {}

  static void open(AppCompatActivity activity) {
    AppForgeSkillZipDialog.work(activity, () -> new AppForgeSupervisedScripts(activity),
        scripts -> AppForgeSkillZipDialog.work(activity, scripts::enabledVersions,
            versions -> versions(activity, scripts, versions)));
  }

  private static void versions(AppCompatActivity activity, AppForgeSupervisedScripts scripts,
      List<SkillZipInbox.Version> versions) {
    String title = UiText.choose("选择已启用的 Skill", "Choose enabled skill");
    if (versions.isEmpty()) {
      AppForgeSkillZipDialog.message(activity, title,
          UiText.choose("暂无已启用的 ZIP Skill。", "No enabled ZIP skills."));
      return;
    }
    var labels = versions.stream().map(version ->
        version.name() + " · " + version.sha().substring(0, 12)).toArray(String[]::new);
    new DshaDialogBuilder(activity).setTitle(title).setItems(labels, (dialog, which) -> {
      var selected = versions.get(which);
      AppForgeSkillZipDialog.work(activity, () -> scripts.scriptPaths(selected),
          paths -> paths(activity, scripts, selected, paths));
    }).setNegativeButton(android.R.string.cancel, null).show();
  }

  private static void paths(AppCompatActivity activity, AppForgeSupervisedScripts scripts,
      SkillZipInbox.Version version, List<String> paths) {
    String title = UiText.choose("选择 Shell 脚本", "Choose shell script");
    if (paths.isEmpty()) {
      AppForgeSkillZipDialog.message(activity, title,
          UiText.choose("此版本的 scripts/ 目录中没有 .sh 脚本。",
              "This version has no .sh scripts under scripts/."));
      return;
    }
    new DshaDialogBuilder(activity).setTitle(title)
        .setItems(paths.toArray(new String[0]), (dialog, which) ->
            AppForgeSkillZipDialog.work(activity, () -> scripts.prepare(version, paths.get(which)),
                preview -> review(activity, scripts, preview)))
        .setNegativeButton(android.R.string.cancel, null).show();
  }

  private static void review(AppCompatActivity activity, AppForgeSupervisedScripts scripts,
      AppForgeSupervisedScripts.Preview preview) {
    var text = new TextView(activity);
    int pad = Math.round(24 * activity.getResources().getDisplayMetrics().density);
    text.setPadding(pad, pad, pad, pad);
    text.setTypeface(Typeface.MONOSPACE);
    text.setText(UiText.choose("命令：Android /system/bin/sh\n访问范围：隔离 Android UID，无网络权限，不传入宿主文件或 APK。\n目标：",
        "Command: Android /system/bin/sh\nScope: isolated Android UID with no network permission or host files/APK passed in.\nTarget: ")
        + preview.version().name() + "/" + preview.path()
        + "\n" + UiText.choose("请求：", "Request: ") + preview.id()
        + "\n" + UiText.choose("归档 SHA-256：", "Archive SHA-256: ") + preview.version().sha()
        + "\n" + UiText.choose("脚本 SHA-256：", "Script SHA-256: ") + preview.sha()
        + "\n\n" + preview.source());
    var scroll = new ScrollView(activity);
    scroll.addView(text);
    var dialog = new DshaDialogBuilder(activity)
        .setTitle(UiText.choose("审核 Skill 脚本", "Review skill script"))
        .setView(scroll)
        .setNegativeButton(android.R.string.cancel, null)
        .setPositiveButton(UiText.choose("仅批准本次", "Approve once"), null).show();
    dialog.setOnDismissListener(ignored -> scripts.cancel(preview));
    dialog.getButton(android.content.DialogInterface.BUTTON_POSITIVE).setOnClickListener(v -> {
      dialog.setOnDismissListener(null);
      dialog.dismiss();
      run(activity, scripts, preview);
    });
  }

  private static void run(AppCompatActivity activity, AppForgeSupervisedScripts scripts,
      AppForgeSupervisedScripts.Preview preview) {
    var progress = new DshaDialogBuilder(activity)
        .setTitle(UiText.choose("正在运行 Skill 脚本", "Running skill script"))
        .setMessage(UiText.choose("等待隔离进程完成。", "Waiting for the isolated process."))
        .setCancelable(false).setNegativeButton(UiText.choose("取消执行", "Cancel run"), null).show();
    progress.setOnDismissListener(ignored -> scripts.cancel(preview));
    var cancel = progress.getButton(android.content.DialogInterface.BUTTON_NEGATIVE);
    cancel.setOnClickListener(v -> {
      scripts.cancel(preview);
      cancel.setEnabled(false);
      progress.setMessage(UiText.choose("正在回收隔离进程。", "Stopping the isolated process."));
    });
    CompletableFuture.supplyAsync(() -> {
      try {
        return scripts.execute(preview);
      } catch (IOException error) {
        scripts.cancel(preview);
        throw new CompletionException(error);
      }
    }).thenCompose(result -> result).whenComplete((value, error) -> activity.runOnUiThread(() -> {
      if (activity.isFinishing() || activity.isDestroyed() || !progress.isShowing()) return;
      progress.setOnDismissListener(null);
      progress.dismiss();
      if (error == null) {
        String title = value.exit() == 0
            ? UiText.choose("Skill 脚本已完成", "Skill script completed")
            : UiText.choose("Skill 脚本执行失败", "Skill script failed");
        String output = SensitiveData.redact(value.output())
            .replaceAll("[\\p{Cc}&&[^\\n\\t]]|\\p{Cf}", " ");
        AppForgeSkillZipDialog.message(activity, title,
            UiText.choose("退出码 ", "Exit code ") + value.exit() + "\n\n" + output);
      } else {
        Throwable cause = error instanceof CompletionException ? error.getCause() : error;
        String detail = cause == null ? null : cause.getMessage();
        String code = detail != null && detail.matches("(?:APPFORGE|SKILL)_[A-Z_]+")
            ? detail : "APPFORGE_SCRIPT_EXECUTION_FAILED";
        DiagnosticLog.record(activity, code, "operation=skill-script");
        AppForgeSkillZipDialog.message(activity, UiText.choose("Skill 脚本已停止", "Skill script stopped"), code);
      }
    }));
  }
}
