package com.deepseekharness.app.ui;

import androidx.annotation.RequiresApi;
import androidx.appcompat.app.AppCompatActivity;
import android.text.InputType;
import android.widget.EditText;
import android.widget.LinearLayout;
import android.widget.ScrollView;
import android.widget.Spinner;
import android.widget.TextView;
import com.deepseekharness.app.appforge.AppForgeAppInventory;
import com.deepseekharness.app.appforge.AppForgeGeneralJob;
import com.deepseekharness.app.core.AppForgeAccess;
import com.deepseekharness.app.util.UiText;
import java.util.UUID;

/** 本地分析、实际发送内容审核和补丁审批分开，离开页面不会自动重发模型请求。 */
@RequiresApi(30)
final class AppForgeGeneralDialog {
  private static final int COMPACT_HEIGHT_DP = 600;
  private static final int COMPACT_INSET_DP = 12;
  private static final int MIN_TOUCH_TARGET_DP = 48;
  private AppForgeGeneralDialog() {}
  private static String t(String zh, String en) { return UiText.choose(zh, en); }

  static DshaDialogBuilder builder(AppCompatActivity activity) {
    var builder = new DshaDialogBuilder(activity);
    // Material 默认上下各 80 dp 留白，短屏需要把空间留给输入和审核内容。
    if (activity.getResources().getConfiguration().screenHeightDp < COMPACT_HEIGHT_DP) {
      int inset = Math.round(COMPACT_INSET_DP * activity.getResources().getDisplayMetrics().density);
      builder.setBackgroundInsetTop(inset);
      builder.setBackgroundInsetBottom(inset);
    }
    return builder;
  }

  static void request(AppCompatActivity activity, AppForgeAppInventory inventory, AppForgeAppInventory.Entry selected) {
    request(activity, inventory, selected, t("移除可见广告，保留正文和其他功能。", "Remove visible advertising and preserve the article and other features."));
  }

  static androidx.appcompat.app.AlertDialog request(AppCompatActivity activity, AppForgeAppInventory inventory, AppForgeAppInventory.Entry selected, String initialRequest) {
    if (!AppForgeAccess.allowsManagedApkTasks(activity)) return null;
    if (selected.splitCount() != 0) {
      AppForgeHarnessDialog.message(activity, selected.label(), t("通用改造仅接受单 APK；请先查看拆分信息。", "General modification requires a single APK. Review split information first."));
      return null;
    }
    return requestForm(activity, selected.label() + "\n" + selected.packageName() + " · " + selected.versionCode(), initialRequest,
        (text, replans) -> {
          var job = new AppForgeGeneralJob(activity);
          AppForgeHarnessDialog.runTask(activity, t("正在本地分析", "Analyzing locally"),
              cancellation -> job.analyze(inventory, selected, text, replans, true, cancellation),
              analysis -> reviewPayload(activity, job, analysis));
        });
  }

  static androidx.appcompat.app.AlertDialog requestDocument(AppCompatActivity activity, android.net.Uri uri) {
    if (!AppForgeAccess.allowsManagedApkTasks(activity)) return null;
    return requestForm(activity,
        t("系统选择的本地文件。最多 64 MiB；读取后核验单 APK、包名、版本和签名，并保留只读副本。",
            "The local file selected in Android. Up to 64 MiB; verify the single APK, package, version and signature, and retain a read-only copy."),
        t("移除可见广告，保留正文和其他功能。", "Remove visible advertising and preserve the article and other features."),
        (text, replans) -> {
          var job = new AppForgeGeneralJob(activity);
          AppForgeHarnessDialog.runTask(activity, t("正在本地分析", "Analyzing locally"),
              cancellation -> job.analyzeDocument(uri, text, replans, true, cancellation),
              analysis -> reviewPayload(activity, job, analysis));
        });
  }

  @FunctionalInterface
  private interface RequestAction { void analyze(String text, int replans); }

  private static androidx.appcompat.app.AlertDialog requestForm(AppCompatActivity activity, String source,
      String initialRequest, RequestAction action) {
    var builder = builder(activity);
    var body = new LinearLayout(builder.getContext());
    body.setOrientation(LinearLayout.VERTICAL);
    int padding = Math.round(20 * activity.getResources().getDisplayMetrics().density);
    body.setPadding(padding, 0, padding, 0);
    var notes = new TextView(builder.getContext());
    notes.setText(source + "\n\n"
        + t("先在本机分析 APK，审核实际发送内容后才请求 DeepSeek。格式纠错与重建失败的重新规划共用下方预算；修复时仅重复发送已审核内容、上次批准的选择和固定编译失败码，不发送原始错误日志。每份新计划仍须单独批准，原版保留。",
            "Analyze locally, then review actual data before sending it to DeepSeek. Plan corrections and rebuild replans share the limit below. Repairs resend only the reviewed data, previous approved selections and a fixed compilation error code, without raw diagnostics. Every new plan needs separate approval. The original is retained."));
    body.addView(notes);
    var request = new EditText(builder.getContext());
    request.setHint(t("描述去广告或文字修改需求", "Describe the ad or text change"));
    request.setInputType(InputType.TYPE_CLASS_TEXT | InputType.TYPE_TEXT_FLAG_MULTI_LINE);
    request.setMinimumHeight(Math.round(MIN_TOUCH_TARGET_DP * activity.getResources().getDisplayMetrics().density));
    // 短屏弹窗的可滚动正文空间有限，输入框自身滚动长需求，避免四行控件高于视口。
    request.setMaxLines(activity.getResources().getConfiguration().screenHeightDp < COMPACT_HEIGHT_DP ? 2 : 4);
    request.setText(initialRequest);
    body.addView(request);
    var limitLabel = new TextView(builder.getContext());
    var limit = new Spinner(builder.getContext());
    limit.setMinimumHeight(Math.round(MIN_TOUCH_TARGET_DP * activity.getResources().getDisplayMetrics().density));
    limit.setId(android.view.View.generateViewId());
    limitLabel.setText(t("最多重新规划次数", "Maximum replans"));
    limitLabel.setLabelFor(limit.getId());
    body.addView(limitLabel);
    var choices = new android.widget.ArrayAdapter<String>(builder.getContext(), android.R.layout.simple_spinner_item);
    for (int i = 0; i <= 2; i++) choices.add(Integer.toString(i));
    choices.setDropDownViewResource(android.R.layout.simple_spinner_dropdown_item);
    limit.setAdapter(choices);
    limit.setSelection(1);
    body.addView(limit);
    var scroll = new ScrollView(builder.getContext());
    scroll.addView(body);
    return builder.setTitle(t("分析单 APK", "Analyze single APK")).setView(scroll)
        .setNegativeButton(android.R.string.cancel, null)
        .setPositiveButton(t("开始本地分析", "Analyze locally"), (ignored, which) -> {
          String text = request.getText().toString();
          int replans = limit.getSelectedItemPosition();
          action.analyze(text, replans);
        }).show();
  }

  static void resume(AppCompatActivity activity, UUID task) {
    var job = new AppForgeGeneralJob(activity);
    AppForgeHarnessDialog.work(activity, () -> job.readAnalysis(task), analysis -> reviewPayload(activity, job, analysis));
  }

  static void analyzeRecipe(AppCompatActivity activity, AppForgeAppInventory inventory,
      AppForgeAppInventory.Entry selected, com.deepseekharness.app.appforge.AppForgeRecipeDiscovery.Choice choice) {
    var job = new AppForgeGeneralJob(activity);
    AppForgeHarnessDialog.runTask(activity, t("正在本地分析配方", "Analyzing local Recipe"),
        cancellation -> job.analyzeRecipe(inventory, selected, choice, cancellation), plan -> reviewPlan(activity, job, plan));
  }

  private static void reviewPayload(AppCompatActivity activity, AppForgeGeneralJob job, AppForgeGeneralJob.Analysis analysis) {
    AppForgeHarnessDialog.work(activity, () -> job.payload(analysis), payload -> payloadDialog(activity, analysis, payload,
        () -> AppForgeHarnessDialog.work(activity, () -> { job.cancelAnalysis(analysis); return analysis.task(); },
            task -> AppForgeHarnessDialog.message(activity, t("任务已取消", "Task cancelled"), task.toString())),
        () -> AppForgeHarnessDialog.runTask(activity, t("正在规划", "Planning"),
            cancellation -> job.plan(analysis, cancellation), plan -> reviewPlan(activity, job, plan))));
  }

  static androidx.appcompat.app.AlertDialog payloadDialog(AppCompatActivity activity, AppForgeGeneralJob.Analysis analysis,
      String payload, Runnable cancel, Runnable send) {
      var builder = builder(activity);
      var body = new LinearLayout(builder.getContext());
      body.setOrientation(LinearLayout.VERTICAL);
      int padding = Math.round(20 * activity.getResources().getDisplayMetrics().density);
      body.setPadding(padding, 0, padding, 0);
      var message = new TextView(builder.getContext());
      message.setTextAppearance(com.deepseekharness.app.R.style.TextAppearance_DSHA_DialogBody);
      message.setText(t("仅发送查看页中的需求、包名和候选摘要；APK 原件、完整反编译目录及本机凭据留在设备。代码中的文字仍可能包含私密内容，请核对后再发送。取消不发送请求。",
              "Send only the request, package and candidate summary shown in the preview. APKs, full decompiled files and local credentials stay on the device. Review excerpts for private content before sending. Cancel sends no request.")
              + (analysis.buildReplanAllowed() ? "\n\n" + t("格式纠错与重建修复共用预算：", "Shared correction/rebuild budget: ") + analysis.maxReplans()
                  + t("。修复可重复发送本页内容、上次批准的结构化选择和固定编译失败码；新计划仍须单独批准。", ". Repairs may resend this data, previous approved selections and a fixed compilation error code. New plans still need approval.") : "")
              + "\n\n" + analysis.task() + "\nSHA-256 " + analysis.payloadSha());
      body.addView(message);
      var preview = new android.widget.Button(builder.getContext());
      preview.setId(com.deepseekharness.app.R.id.appforge_general_payload_preview);
      preview.setText(t("查看实际发送内容", "Preview actual data"));
      body.addView(preview);
      var scroll = new ScrollView(builder.getContext());
      scroll.addView(body);
      var dialog = builder.setTitle(t("审核模型发送内容", "Review model input")).setView(scroll)
          .setNegativeButton(t("取消任务", "Cancel task"), (ignored, which) -> cancel.run())
          .setOnCancelListener(ignored -> cancel.run())
          .setPositiveButton(t("发送并规划", "Send and plan"), (ignored, which) -> send.run())
          .show();
      preview.setOnClickListener(ignored -> {
        dialog.dismiss();
        AppForgeDraftActivity.preview(activity, "model-input.json", payload,
            () -> payloadDialog(activity, analysis, payload, cancel, send));
      });
      return dialog;
  }

  static androidx.appcompat.app.AlertDialog reviewPlan(AppCompatActivity activity, AppForgeGeneralJob job, AppForgeGeneralJob.Plan plan) {
    var detail = plan.details();
    var summary = new StringBuilder(detail.sourcePackage()).append("\n→ ").append(detail.targetPackage())
        .append("\n").append(t("版本码 ", "Version code ")).append(detail.versionCode())
        .append("\n\n").append(detail.provenance().fromRecipe()
            ? t("计划来源：本地 Recipe（不请求模型）\n", "Plan source: local Recipe (no model request)\n")
                + detail.provenance().skillName() + "\nSkill ZIP SHA-256 " + detail.provenance().archiveSha() + "\n"
            : t("计划来源：DeepSeek\n", "Plan source: DeepSeek\n"))
        .append(t("修改范围\n", "Changes\n"));
    for (var change : detail.changes()) summary.append(change.kind()).append(" · ").append(change.subject())
        .append("\n").append(change.before()).append(" → ").append(change.after()).append("\n\n");
    summary.append(t("另将安装包身份改为共存版，组件类仍指向原类。只修改工作副本。构建后进行对齐、本机签名及校验；系统安装和效果验证另行确认。",
        "Also derive a side-by-side package identity while preserving original component classes. Modify only the work copy, then align, sign locally and verify. Installation and runtime checks require separate confirmation."))
        .append(plan.analysis().buildReplanAllowed() ? "\n\n" + t("剩余重新规划次数 ", "Remaining replans ")
            + (plan.analysis().maxReplans() - detail.replansUsed()) : "")
        .append(detail.repair() == null ? "" : "\n" + t("重建失败后的新计划，上一任务 ", "New plan after rebuild failure. Previous task ") + detail.repair().previousTask())
        .append("\n\n").append(plan.analysis().task()).append("\nSHA-256 ").append(detail.digest());
    Runnable cancel = () -> AppForgeHarnessDialog.work(activity, () -> { job.cancel(plan); return plan.analysis().task(); },
        task -> AppForgeHarnessDialog.message(activity, t("任务已取消", "Task cancelled"), task.toString()));
    return builder(activity).setTitle(t("审核 APK 改造计划", "Review APK change plan"))
        .setMessage(summary)
        .setNegativeButton(t("取消任务", "Cancel task"), (ignored, which) -> cancel.run())
        .setOnCancelListener(ignored -> cancel.run())
        .setPositiveButton(t("批准并构建", "Approve and build"), (ignored, which) ->
            AppForgeHarnessDialog.runTask(activity, plan.analysis().buildReplanAllowed() && plan.analysis().maxReplans() > detail.replansUsed()
                ? t("正在构建，编译失败时可重新规划", "Building; eligible compile failures may replan") : t("正在构建", "Building"), cancellation -> job.approveOrReplan(plan, cancellation), result -> {
                if (result.replan() != null) { reviewPlan(activity, job, result.replan()); return; }
                var artifact = result.artifact();
                new DshaDialogBuilder(activity).setTitle(t("改造包已签名", "Modified APK signed"))
                    .setMessage(artifact.targetPackage() + "\n" + artifact.taskId() + "\nSHA-256 " + artifact.sha())
                    .setNegativeButton(android.R.string.ok, null)
                    .setPositiveButton(t("查看安装与验证", "Installation and checks"), (dialog, button) ->
                        AppForgeHarnessInstallActivity.open(activity, artifact.taskId())).show(); }))
        .show();
  }
}
