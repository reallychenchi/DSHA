package com.deepseekharness.app.ui;

import android.widget.Button;
import android.widget.LinearLayout;
import android.widget.ScrollView;
import android.widget.TextView;
import androidx.annotation.RequiresApi;
import androidx.appcompat.app.AlertDialog;
import androidx.appcompat.app.AppCompatActivity;
import com.deepseekharness.app.ForegroundActivity;
import com.deepseekharness.app.R;
import com.deepseekharness.app.appforge.AppForgeSkillComposer;
import com.deepseekharness.app.appforge.AppForgeSkillSynthesis;
import com.deepseekharness.app.core.AppForgeAccess;
import com.deepseekharness.app.core.DiagnosticLog;
import com.deepseekharness.app.util.UiText;
import java.util.UUID;
import java.util.concurrent.CompletableFuture;
import java.util.function.BiConsumer;
import java.util.function.BooleanSupplier;
import java.util.function.Consumer;

/** AI 文档候选的发送、取消、预览与保存，不拥有 Recipe 执行权限。 */
@RequiresApi(30)
final class AppForgeDraftModelDialog {
  private final AppCompatActivity activity;
  private final BiConsumer<UUID, AppForgeSkillComposer.Draft> saved;
  private final Consumer<Boolean> busyChanged;
  private final BooleanSupplier canBegin;
  private AlertDialog shown;
  private AppForgeSkillSynthesis running;
  private Button trigger;
  private boolean busy, saving;
  private long generation;

  AppForgeDraftModelDialog(AppCompatActivity activity,
      BiConsumer<UUID, AppForgeSkillComposer.Draft> saved, Consumer<Boolean> busyChanged, BooleanSupplier canBegin) {
    this.activity = activity;
    this.saved = saved;
    this.busyChanged = busyChanged;
    this.canBegin = canBegin;
  }

  void addButton(LinearLayout body, UUID task) {
    trigger = new Button(activity);
    trigger.setText(t("用 DeepSeek 提炼说明", "Draft notes with DeepSeek"));
    trigger.setEnabled(!busy && AppForgeAccess.allowsManagedApkTasks(activity));
    trigger.setOnClickListener(view -> prepare(task));
    body.addView(trigger);
    if (!AppForgeAccess.allowsManagedApkTasks(activity)) {
      var reason = new TextView(activity);
      reason.setText(t("权限退出尚未完成，请先返回权限页。",
          "Return to access settings to finish the previous session."));
      body.addView(reason);
    }
  }

  private void busy(boolean value) {
    busy = value;
    busyChanged.accept(value);
    if (trigger != null) trigger.setEnabled(!value && AppForgeAccess.allowsManagedApkTasks(activity));
  }

  private boolean current(long stamp) {
    return stamp == generation && !activity.isFinishing() && !activity.isDestroyed()
        && ForegroundActivity.isResumed(activity) && AppForgeAccess.allowsManagedApkTasks(activity);
  }

  void cancel() {
    generation++;
    if (running != null) running.cancel();
    if (shown != null) shown.dismiss();
    shown = null;
    if (running == null && !saving) busy(false);
  }

  private void prepare(UUID task) {
    if (busy || !canBegin.getAsBoolean() || !AppForgeAccess.allowsManagedApkTasks(activity) || !ForegroundActivity.isResumed(activity)) return;
    busy(true);
    long stamp = ++generation;
    AppForgeSkillZipDialog.work(activity, () -> {
      try { return new AppForgeSkillComposer(activity).prepareModelSeed(task); }
      finally { activity.runOnUiThread(() -> { if (stamp == generation) busy(false); }); }
    }, seed -> {
      if (!current(stamp)) { if (stamp == generation) busy(false); return; }
      busy(true);
      shown = scope(activity, seed, () -> start(seed, stamp), this::cancel);
    });
  }

  static AlertDialog scope(AppCompatActivity activity, AppForgeSkillComposer.ModelSeed seed,
      Runnable send, Runnable cancel) {
    var content = content(activity);
    text(content, t("只发送下列已核验任务的操作与验证事实。工具版本来自 Recipe 的版本声明，历史执行未附加独立版本回执。"
            + "不发送 APK、密钥、任务 ID、个人路径、原始日志或已有笔记。仅请求一次无工具模型回合，返回后仍需审查并单独保存。",
        "Send only the verified task operation and validation facts below. Tool versions are Recipe requirements, not independent historical execution receipts. "
            + "APKs, keys, task IDs, private paths, raw logs and existing notes are excluded. One model turn has no tools; review and saving are separate."));
    var facts = text(content, seed.factsJson());
    facts.setId(R.id.appforge_draft_model_facts);
    var confirm = new Button(activity);
    confirm.setId(R.id.appforge_draft_model_send);
    confirm.setText(t("发送并提炼", "Send and draft"));
    content.addView(confirm);
    var dialog = new DshaDialogBuilder(activity).setTitle(t("核对 AI 发送范围", "Review AI request data"))
        .setView(scroll(content)).setNegativeButton(android.R.string.cancel, (d, w) -> cancel.run())
        .setOnCancelListener(d -> cancel.run()).show();
    confirm.setOnClickListener(view -> { confirm.setEnabled(false); dialog.dismiss(); send.run(); });
    return dialog;
  }

  private void start(AppForgeSkillComposer.ModelSeed seed, long stamp) {
    if (!current(stamp)) { cancel(); return; }
    var request = new AppForgeSkillSynthesis(activity, seed);
    running = request;
    shown = new DshaDialogBuilder(activity).setTitle(t("正在提炼 Skill 说明", "Drafting Skill notes"))
        .setMessage(t("正在请求 DeepSeek。当前草稿尚未改变。", "Requesting DeepSeek. The current draft is unchanged."))
        .setCancelable(false).setNegativeButton(t("取消请求", "Cancel request"), null).show();
    var progress = shown;
    progress.getButton(android.content.DialogInterface.BUTTON_NEGATIVE).setOnClickListener(view -> {
      request.cancel();
      view.setEnabled(false);
      progress.setMessage(t("正在停止请求并清理临时文件。", "Stopping the request and removing temporary files."));
    });
    CompletableFuture.supplyAsync(() -> {
      try { return request.generate(); }
      catch (Exception error) { throw new java.util.concurrent.CompletionException(error); }
    }).whenComplete((proposal, error) -> activity.runOnUiThread(() -> {
      if (running == request) running = null;
      progress.dismiss();
      if (!current(stamp)) { busy(false); log(error); return; }
      if (error != null) {
        busy(false);
        if (!"APPFORGE_DRAFT_MODEL_CANCELLED".equals(code(error))) failure(error);
        return;
      }
      if (request.cancelled()) { busy(false); return; }
      shown = proposal(activity, proposal, () -> save(proposal, stamp), this::cancel);
    }));
  }

  static AlertDialog proposal(AppCompatActivity activity, AppForgeSkillSynthesis.Proposal proposal,
      Runnable save, Runnable cancel) {
    var content = content(activity);
    text(content, t("DeepSeek 仅生成说明和标题；Recipe 的身份、操作与验证事实保持本机记录。"
            + "确认保存将替换现有补充说明与标题，不会执行 Recipe 或公开发布。请先查看两份完整文件。",
        "DeepSeek supplies notes and a title. Recipe identity, operations and verification remain host controlled. "
            + "Saving replaces existing notes and title; it executes no Recipe and publishes nothing. Review both complete files."));
    for (var file : proposal.draft().files(AppForgeSkillComposer.Format.COMBINED).entrySet()) {
      var preview = new Button(activity);
      preview.setId(file.getKey().equals("SKILL.md") ? R.id.appforge_draft_preview_skill : R.id.appforge_draft_preview_recipe);
      preview.setText(file.getKey());
      preview.setOnClickListener(view -> AppForgeDraftActivity.preview(activity, file.getKey(), file.getValue(), null));
      content.addView(preview);
    }
    text(content, proposal.title() + "\n\n" + proposal.notes());
    var confirm = new Button(activity);
    confirm.setId(R.id.appforge_draft_model_save);
    confirm.setText(t("确认保存候选", "Save reviewed candidate"));
    content.addView(confirm);
    var dialog = new DshaDialogBuilder(activity).setTitle(t("审查 AI 草稿候选", "Review AI draft candidate"))
        .setView(scroll(content)).setNegativeButton(android.R.string.cancel, (d, w) -> cancel.run())
        .setOnCancelListener(d -> cancel.run()).show();
    confirm.setOnClickListener(view -> { confirm.setEnabled(false); dialog.dismiss(); save.run(); });
    return dialog;
  }

  private void save(AppForgeSkillSynthesis.Proposal proposal, long stamp) {
    if (!current(stamp)) { cancel(); return; }
    saving = true;
    AppForgeSkillZipDialog.work(activity, () -> {
      try { return new AppForgeSkillComposer(activity).saveModel(proposal.seed(), proposal.notes(), proposal.title()); }
      finally { activity.runOnUiThread(() -> { saving = false; busy(false); }); }
    }, changed -> {
      saved.accept(proposal.seed().task(), changed);
    }, t("AI 草稿保存失败", "AI draft could not be saved"));
  }

  private void failure(Throwable error) {
    log(error);
    new DshaDialogBuilder(activity).setTitle(t("AI 提炼失败", "AI drafting failed"))
        .setMessage(t("当前草稿未被替换。请检查凭据、网络和任务状态后重新发起。", "The draft was not replaced. Check credentials, network and task state before retrying.")
            + "\n" + code(error)).setPositiveButton(android.R.string.ok, null).show();
  }

  private void log(Throwable error) {
    if (error != null) DiagnosticLog.record(activity, code(error), "draft-synthesis");
  }

  private static String code(Throwable error) {
    Throwable cause = error instanceof java.util.concurrent.CompletionException ? error.getCause() : error;
    String message = cause == null ? null : cause.getMessage();
    return message != null && message.matches("APPFORGE_[A-Z_]+") ? message : "APPFORGE_DRAFT_MODEL_FAILED";
  }

  private static LinearLayout content(AppCompatActivity activity) {
    var result = new LinearLayout(activity);
    result.setOrientation(LinearLayout.VERTICAL);
    int pad = Math.round(20 * activity.getResources().getDisplayMetrics().density);
    result.setPadding(pad, 0, pad, 0);
    return result;
  }

  private static TextView text(LinearLayout content, String value) {
    var text = new TextView(content.getContext());
    text.setText(value);
    text.setTextIsSelectable(true);
    content.addView(text);
    return text;
  }

  private static ScrollView scroll(LinearLayout content) {
    var result = new ScrollView(content.getContext());
    result.addView(content);
    return result;
  }

  private static String t(String zh, String en) { return UiText.choose(zh, en); }
}
