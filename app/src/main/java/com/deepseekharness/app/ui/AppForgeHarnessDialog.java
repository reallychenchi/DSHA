package com.deepseekharness.app.ui;

import androidx.annotation.RequiresApi;
import androidx.appcompat.app.AppCompatActivity;
import com.deepseekharness.app.appforge.AppForgeApkStore;
import com.deepseekharness.app.appforge.AppForgeAppInventory;
import com.deepseekharness.app.appforge.AppForgeHarnessJob;
import com.deepseekharness.app.appforge.AppForgeRecipe;
import com.deepseekharness.app.appforge.AppForgeRecipeDiscovery;
import com.deepseekharness.app.core.AppForgeAccess;
import com.deepseekharness.app.core.DiagnosticLog;
import com.deepseekharness.app.util.UiText;
import java.io.IOException;
import java.util.concurrent.Callable;
import java.util.concurrent.CompletableFuture;
import java.util.function.Consumer;

/** Harness 计划显示和批准由 Android 负责。 */
@RequiresApi(30)
final class AppForgeHarnessDialog {
  static void history(AppCompatActivity activity) {
    var job = new AppForgeHarnessJob(activity);
    work(activity, job::listHistory, tasks -> {
      if (tasks.isEmpty()) {
        message(activity, UiText.choose("Harness 任务记录", "Harness task history"),
            UiText.choose("暂无包含阶段记录的任务。", "No tasks with recorded stages."));
        return;
      }
      new DshaDialogBuilder(activity).setTitle(UiText.choose("Harness 任务记录", "Harness task history"))
          .setItems(tasks.stream().map(task -> state(task) + "\n" + task.taskId()).toArray(String[]::new),
              (dialog, which) -> showHistory(activity, tasks.get(which)))
          .setNegativeButton(android.R.string.cancel, null).show();
    });
  }

  private static String state(AppForgeHarnessJob.TaskStatus task) {
    return switch (task.phase()) {
      case "REVIEW" -> UiText.choose("待审批", "Awaiting approval");
      case "INTERRUPTED" -> UiText.choose("任务已中断", "Task interrupted");
      case "FAILED" -> UiText.choose("任务失败", "Task failed");
      case "CANCELLED" -> UiText.choose("已取消", "Cancelled");
      case "READY_TO_INSTALL" -> UiText.choose("已签名", "Signed");
      case "ANALYZING" -> UiText.choose("正在分析", "Analyzing");
      case "ANALYSIS_READY" -> UiText.choose("待审核发送内容", "Model input awaiting review");
      case "PLANNING" -> UiText.choose("正在规划", "Planning");
      case "BUILDING" -> UiText.choose("正在构建", "Building");
      case "CREATED", "EXTRACTED" -> UiText.choose("输入已提取", "Input extracted");
      case "PLAN_READY" -> UiText.choose("计划待审批", "Plan awaiting approval");
      case "APPROVED", "PATCHING" -> UiText.choose("正在修改", "Patching");
      case "SIGNING" -> UiText.choose("正在签名", "Signing");
      case "VERIFIED" -> UiText.choose("产物已校验", "Artifact verified");
      default -> task.phase();
    };
  }

  private static void showHistory(AppCompatActivity activity, AppForgeHarnessJob.TaskStatus task) {
    String restart = "INTERRUPTED".equals(task.phase())
        ? "\n\n" + UiText.choose("可从应用清单重新分析并审批。", "Analyze again from the app list and approve a new plan.") : "";
    var dialog = new DshaDialogBuilder(activity).setTitle(state(task)).setMessage(task.taskId() + "\n" + task.skill()
        + (task.skillVersion().isEmpty() ? "" : "\n" + UiText.choose("Skill 版本 ", "Skill version ") + task.skillVersion())
        + "\n\n" + String.join("\n", task.timeline())
        + "\n\n" + UiText.choose("输入 SHA-256 ", "Input SHA-256 ") + task.inputSha()
        + (task.outputSha().isEmpty() ? "" : "\n" + UiText.choose("产物 SHA-256 ", "Output SHA-256 ") + task.outputSha())
        + (task.error().isEmpty() ? "" : "\n" + task.error()) + restart);
    boolean offerRecovery = task.buildStarted()
        && ("FAILED".equals(task.phase()) || "INTERRUPTED".equals(task.phase()));
    dialog.setNegativeButton(offerRecovery ? UiText.choose("导出日志或重建资料", "Export log or rebuild material")
        : UiText.choose("导出任务日志", "Export task log"),
        (ignored, which) -> AppForgeTaskLogActivity.open(activity, task.taskId(), offerRecovery));
    if ("READY_TO_INSTALL".equals(task.phase())) {
      dialog.setPositiveButton(UiText.choose("查看安装回执", "View installation receipts"),
          (ignored, which) -> AppForgeHarnessInstallActivity.open(activity, task.taskId()));
    } else if ("ANALYSIS_READY".equals(task.phase()) && AppForgeAccess.allowsManagedApkTasks(activity)) {
      dialog.setPositiveButton(UiText.choose("审核发送内容", "Review model input"),
          (ignored, which) -> AppForgeGeneralDialog.resume(activity, task.taskId()));
    } else {
      dialog.setPositiveButton(android.R.string.ok, null);
    }
    dialog.show();
  }
  private AppForgeHarnessDialog() {}

  static androidx.appcompat.app.AlertDialog analyzeDocument(AppCompatActivity activity, android.net.Uri uri) {
    if (!AppForgeAccess.allowsManagedApkTasks(activity)) return null;
    return AppForgeGeneralDialog.builder(activity).setTitle(UiText.choose("分析本地文件", "Analyze local file"))
        .setMessage(UiText.choose("单 APK 可进入去广告或文字改造：先本地分析，发送内容和构建计划分别审核。"
                + "自有广告夹具的快速验证及 APK 集合信息检查仍可单独选择。原文件不会被覆盖。",
            "Analyze a single APK for ad or text changes; review model input and the build plan separately. "
                + "Owned ad fixture quick checks and APK collection inspection are also available. The source file is retained."))
        .setNegativeButton(android.R.string.cancel, null)
        .setNeutralButton(UiText.choose("夹具或集合检查", "Fixture or collection check"),
            (ignored, which) -> analyzeFixtureDocument(activity, uri))
        .setPositiveButton(UiText.choose("通用 APK 分析", "General APK analysis"),
            (ignored, which) -> AppForgeGeneralDialog.requestDocument(activity, uri)).show();
  }

  private static void analyzeFixtureDocument(AppCompatActivity activity, android.net.Uri uri) {
    var job = new AppForgeHarnessJob(activity);
    runTask(activity, UiText.choose("正在分析 APK", "Analyzing APK"),
        cancellation -> job.analyzeDocument(uri, cancellation), plan -> review(activity, job, plan));
  }

  static void open(AppCompatActivity activity, AppForgeAppInventory inventory,
      AppForgeAppInventory.Entry selected) {
    if (!AppForgeHarnessJob.SOURCE.equals(selected.packageName()) || selected.versionCode() != AppForgeHarnessJob.FIXTURE_VERSION) {
      AppForgeGeneralDialog.request(activity, inventory, selected);
      return;
    }
    if (selected.splitCount() != 0) {
      new DshaDialogBuilder(activity).setTitle(selected.label()).setMessage(UiText.choose(
              "此改造入口仅接受单 APK，不能只修改拆分集合的基础包。",
              "This modification entry requires a single APK; modifying only a split set's base APK is unsupported."))
          .setNegativeButton(android.R.string.cancel, null)
          .setPositiveButton(UiText.choose("发现适用 Skill", "Find compatible skills"),
              (dialog, which) -> discover(activity, inventory, selected)).show();
      return;
    }
    var job = new AppForgeHarnessJob(activity);
    new DshaDialogBuilder(activity)
        .setTitle("Harness · apk-ad-removal")
        .setMessage(selected.label() + "\n" + selected.packageName() + "\n"
            + UiText.choose("分析并生成待审核计划。", "Analyze and prepare a plan for review."))
        .setNegativeButton(android.R.string.cancel, null)
        .setNeutralButton(UiText.choose("发现适用 Skill", "Find compatible skills"),
            (dialog, which) -> discover(activity, inventory, selected))
        .setPositiveButton(UiText.choose("分析广告夹具", "Analyze ad fixture"),
            (dialog, which) -> runTask(activity, UiText.choose("正在分析 APK", "Analyzing APK"),
                cancellation -> job.analyze(inventory, selected, null, cancellation),
                plan -> review(activity, job, plan)))
        .show();
  }

  static void discover(AppCompatActivity activity, AppForgeAppInventory inventory,
      AppForgeAppInventory.Entry selected) {
    work(activity, () -> new AppForgeRecipeDiscovery(activity).find(inventory, selected), result -> {
      String title = UiText.choose("应用详情 · 适用 Skill", "App details · Compatible skills");
      String notes = result.invalidCount() == 0 ? "" : "\n"
          + UiText.choose("不支持的 Recipe 格式数 ", "Unsupported Recipe formats ") + result.invalidCount();
      if (result.choices().isEmpty()) {
        var empty = new DshaDialogBuilder(activity).setTitle(title)
            .setMessage(selected.packageName() + "\n"
                + UiText.choose("暂无已启用的适用 Recipe。", "No matching enabled Recipe.") + notes)
            .setNegativeButton(android.R.string.cancel, null);
        if (supportsFreshAnalysis(selected) && AppForgeAccess.allowsManagedApkTasks(activity))
          empty.setPositiveButton(UiText.choose("用 DeepSeek 分析当前 APK", "Analyze current APK with DeepSeek"),
              (dialog, which) -> requestModelPlan(activity, inventory, selected));
        empty.show();
        return;
      }
      new DshaDialogBuilder(activity).setTitle(title + notes)
          .setItems(result.choices().stream().map(choice -> choice.recipe().title() + "\n"
              + choice.version().name() + " · " + status(choice.status())).toArray(String[]::new),
              (dialog, which) -> recipeDetails(activity, inventory, selected, result.choices().get(which)))
          .setNegativeButton(android.R.string.cancel, null).show();
    });
  }

  static void renameFixture(AppCompatActivity activity, AppForgeAppInventory inventory,
      AppForgeAppInventory.Entry selected) {
    if (!AppForgeHarnessJob.SOURCE.equals(selected.packageName()) || selected.versionCode() != AppForgeHarnessJob.FIXTURE_VERSION) {
      AppForgeGeneralDialog.request(activity, inventory, selected, "");
      return;
    }
    var job = new AppForgeHarnessJob(activity);
    runTask(activity, UiText.choose("正在分析应用名称", "Analyzing application label"),
        cancellation -> job.analyzeLabel(inventory, selected, cancellation), plan -> review(activity, job, plan));
  }

  static void requestModelPlan(AppCompatActivity activity, AppForgeAppInventory inventory,
      AppForgeAppInventory.Entry selected) {
    if (!AppForgeAccess.allowsManagedApkTasks(activity)) return;
    if (!supportsFreshAnalysis(selected)) {
      message(activity, selected.label(), UiText.choose("模型规划当前仅支持自有广告夹具的版本 1 单 APK。",
          "Model planning currently supports version 1 of the standalone self-owned ad fixture."));
      return;
    }
    if (!AppForgeHarnessJob.SOURCE.equals(selected.packageName()) || selected.versionCode() != AppForgeHarnessJob.FIXTURE_VERSION) {
      AppForgeGeneralDialog.request(activity, inventory, selected);
      return;
    }
    var builder = new DshaDialogBuilder(activity);
    var request = new android.widget.EditText(builder.getContext());
    request.setHint(UiText.choose("例如：隐藏广告横幅", "For example, hide the ad banner"));
    request.setInputType(android.text.InputType.TYPE_CLASS_TEXT
        | android.text.InputType.TYPE_TEXT_FLAG_MULTI_LINE);
    request.setMaxLines(4);
    var fields = new android.widget.LinearLayout(builder.getContext());
    fields.setOrientation(android.widget.LinearLayout.VERTICAL);
    int padding = Math.round(20 * activity.getResources().getDisplayMetrics().density);
    fields.setPadding(padding, 0, padding, 0);
    var disclosure = new android.widget.TextView(builder.getContext());
    disclosure.setText(UiText.choose(
        "向 DeepSeek 发送需求、资源名称、当前值和预期效果。计划校验失败与重建失败共用重新规划上限。重建失败后另发送固定错误码，返回的新计划须重新批准。APK 和反编译文件留在本机。",
        "Send the request, resource name, current value and expected effect to DeepSeek. Plan validation and rebuild failures share the replan limit. A rebuild retry also sends a fixed error code and requires approval of the new plan. APK and decompiled files stay on this device."));
    fields.addView(disclosure);
    fields.addView(request);
    var limit = new android.widget.Spinner(builder.getContext());
    limit.setId(android.view.View.generateViewId());
    var limitLabel = new android.widget.TextView(builder.getContext());
    limitLabel.setText(UiText.choose("最多重新规划次数", "Maximum replans"));
    limitLabel.setLabelFor(limit.getId());
    fields.addView(limitLabel);
    var choices = new android.widget.ArrayAdapter<String>(builder.getContext(),
        android.R.layout.simple_spinner_item);
    for (int count = 0; count <= AppForgeHarnessJob.MAX_MODEL_REPLANS; count++)
      choices.add(Integer.toString(count));
    choices.setDropDownViewResource(android.R.layout.simple_spinner_dropdown_item);
    limit.setAdapter(choices);
    limit.setSelection(1);
    fields.addView(limit);
    var scroll = new android.widget.ScrollView(builder.getContext());
    scroll.addView(fields);
    builder.setTitle(UiText.choose("用 DeepSeek 生成 APK 计划", "Plan APK changes with DeepSeek"))
        .setView(scroll)
        .setNegativeButton(android.R.string.cancel, null)
        .setPositiveButton(UiText.choose("发送并生成计划", "Send and generate plan"), (dialog, which) -> {
          if (!AppForgeAccess.allowsManagedApkTasks(activity)) return;
          var job = new AppForgeHarnessJob(activity);
          String text = request.getText().toString();
          int replans = limit.getSelectedItemPosition();
          runTask(activity, UiText.choose("正在分析并生成计划", "Analyzing and generating a plan"),
              cancellation -> job.analyzeWithModel(inventory, selected, text, replans, cancellation),
              plan -> review(activity, job, plan));
        }).show();
  }

  static void recipeDetails(AppCompatActivity activity, AppForgeAppInventory inventory,
      AppForgeAppInventory.Entry selected, AppForgeRecipeDiscovery.Choice choice) {
    var match = choice.status();
    boolean exact = match == AppForgeRecipe.Match.EXACT;
    boolean reanalyze = supportsFreshAnalysis(selected)
        && (match == AppForgeRecipe.Match.VERSION_REVIEW || match == AppForgeRecipe.Match.INPUT_MISMATCH
            || match == AppForgeRecipe.Match.VERSION_UNSUPPORTED);
    boolean managed = AppForgeAccess.allowsManagedApkTasks(activity);
    boolean label = choice.recipe().change() == AppForgeHarnessJob.Change.LABEL;
    String next = reanalyze ? "\n\n" + UiText.choose(
        "重新分析已安装的 APK，并生成一份需重新审批的计划。旧 Recipe 不会传入新任务。",
        "Analyze the installed APK and review a new plan. The old Recipe is excluded from the new task.") : "";
    var dialog = new DshaDialogBuilder(activity).setTitle(choice.recipe().title())
        .setMessage(status(match) + "\n" + choice.version().name() + "\n"
            + choice.version().origin().label() + "\n" + choice.recipe().id() + "\n" + selected.packageName()
            + "\n" + selected.versionCode() + "\nSkill ZIP SHA-256 " + choice.version().sha()
            + next
            + ((exact || reanalyze) && !managed ? "\n" + UiText.choose(
                "上次权限退出尚未完成，请先返回权限页。", "Return to access settings to finish the previous session.") : ""))
        .setNeutralButton(UiText.choose("查看归档规则", "Review archived rules"), (ignored, which) ->
            work(activity, () -> new AppForgeRecipeDiscovery(activity).review(choice),
                contents -> recipeFiles(activity, choice.path(), contents,
                    () -> recipeDetails(activity, inventory, selected, choice))))
        .setNegativeButton(android.R.string.cancel, null);
    if (managed && exact) dialog.setPositiveButton(UiText.choose("分析匹配 Recipe", "Analyze matched Recipe"),
        (ignored, which) -> {
          if (choice.recipe().structured() != null) {
            AppForgeGeneralDialog.analyzeRecipe(activity, inventory, selected, choice);
            return;
          }
          var job = new AppForgeHarnessJob(activity);
          runTask(activity, UiText.choose("正在分析 APK", "Analyzing APK"),
              cancellation -> job.analyze(inventory, selected, choice, cancellation), plan -> review(activity, job, plan));
        });
    if (managed && reanalyze) dialog.setPositiveButton(label
        ? UiText.choose("重新分析应用名称", "Analyze application label again")
        : UiText.choose("用 DeepSeek 分析当前 APK", "Analyze current APK with DeepSeek"), (ignored, which) -> {
          if (!AppForgeAccess.allowsManagedApkTasks(activity)) return;
          if (label) renameFixture(activity, inventory, selected);
          else if (choice.recipe().structured() != null) AppForgeGeneralDialog.request(activity, inventory, selected, "");
          else requestModelPlan(activity, inventory, selected);
        });
    dialog.show();
  }

  private static void recipeFiles(AppCompatActivity activity, String path,
      AppForgeRecipeDiscovery.Review contents, Runnable goBack) {
    new DshaDialogBuilder(activity).setTitle(UiText.choose("归档规则", "Archived rules"))
        .setItems(new String[]{path, "SKILL.md"}, (dialog, index) ->
            AppForgeDraftActivity.preview(activity, index == 0 ? path : "SKILL.md",
                index == 0 ? contents.recipe() : contents.skill(),
                () -> recipeFiles(activity, path, contents, goBack)))
        .setNegativeButton(UiText.choose("返回", "Back"), (dialog, which) -> goBack.run())
        .setOnCancelListener(dialog -> goBack.run())
        .show();
  }

  private static boolean supportsFreshAnalysis(AppForgeAppInventory.Entry selected) {
    return selected.splitCount() == 0;
  }

  private static String status(AppForgeRecipe.Match status) {
    return switch (status) {
      case EXACT -> UiText.choose("精确匹配", "Exact match");
      case VERSION_REVIEW -> UiText.choose("版本不同，需重新分析", "Version changed; reanalysis required");
      case SIGNER_MISMATCH -> UiText.choose("原签名不匹配", "Original signer mismatch");
      case INPUT_MISMATCH -> UiText.choose("APK 摘要不匹配", "APK digest mismatch");
      case VERSION_UNSUPPORTED -> UiText.choose("当前执行器不支持已安装的版本",
          "The executor does not support the installed version");
      case UNSUPPORTED -> UiText.choose("此执行器不支持", "Unsupported by this executor");
    };
  }

  private static void review(AppCompatActivity activity, AppForgeHarnessJob job, AppForgeHarnessJob.Plan plan) {
    boolean label = plan.change() == AppForgeHarnessJob.Change.LABEL;
    Runnable cancel = () -> work(activity, () -> {
      job.cancel(plan);
      return plan.taskId();
    }, id -> message(activity, label ? UiText.choose("已取消改名", "Rename cancelled")
        : UiText.choose("已取消广告改造", "Ad modification cancelled"), id.toString()));
    new DshaDialogBuilder(activity)
        .setTitle(label ? UiText.choose("审核应用名称修改", "Review application label change")
            : UiText.choose("审核 Harness 去广告计划", "Review Harness ad-removal plan"))
        .setMessage(planSummary(plan))
        .setNegativeButton(android.R.string.cancel, (dialog, which) -> cancel.run())
        .setOnCancelListener(dialog -> cancel.run())
        .setPositiveButton(UiText.choose("批准 Harness 构建", "Approve Harness build"), (dialog, which) ->
            runTask(activity, plan.remainingReplans() > 0
                    ? UiText.choose("正在构建 APK，重建失败时可重新规划", "Building APK with replanning available")
                    : UiText.choose("正在构建 APK", "Building APK"),
                cancellation -> job.approveOrReplan(plan, cancellation), result -> {
                  if (result.replan() != null) review(activity, job, result.replan());
                  else ready(activity, result.artifact());
                }))
        .show();
  }

  private static String planSummary(AppForgeHarnessJob.Plan plan) {
    var change = plan.change();
    boolean label = change == AppForgeHarnessJob.Change.LABEL;
    String file = label ? "AndroidManifest.xml · " : "res/values/bools.xml · ";
    return plan.skillName() + "\n"
        + (plan.modelPlanned() ? UiText.choose("计划来源：DeepSeek\n", "Plan source: DeepSeek\n") : "")
        + (plan.modelPlanned() ? UiText.choose("剩余重新规划次数 ", "Remaining replans ")
            + plan.remainingReplans() + "\n" : "")
        + (plan.replannedFrom() == null ? "" : UiText.choose("重建失败后的新计划，上一任务 ", "New plan after rebuild failure. Previous task ")
            + plan.replannedFrom() + "\n")
        + (plan.choice() == null ? "" : plan.choice().recipe().id() + "\n")
        + AppForgeHarnessJob.SOURCE + "\n→ " + change.target() + "\n\n"
        + UiText.choose("修改范围\n", "Changes\n")
        + file + change.resource + " · " + change.before + " → " + change.after + "\n"
        + UiText.choose("AndroidManifest.xml · 改为共存包名。只改工作副本，原版保留。\n\n",
            "AndroidManifest.xml · Set a side-by-side package name. Changes are limited to the working copy.\n\n")
        + UiText.choose("工具与权限\n已用 JADX、Apktool 和 AAPT2 分析。批准后本机用 Apktool 和 AAPT2 重建，再由 AppForge 对齐、签名并校验。"
                + "构建无需联网或 Root，安装需要另行授权和系统确认。\n\n",
            "Tools and permissions\nJADX, Apktool, and AAPT2 checked the input. After approval, Apktool and AAPT2 rebuild it locally, "
                + "then AppForge aligns, signs, and verifies it. Building needs no network or root. Installation requires separate authorization and Android confirmation.\n\n")
        + (label ? UiText.choose("预期效果\n应用列表显示新名称，正文和广告横幅保留。请安装后对照。\n\n",
            "Expected result\nThe launcher shows the new label. Check that the article and banner remain visible after installation.\n\n")
            : UiText.choose("预期与失败处理\n改造包应保留正文并隐藏广告横幅，效果需安装后对照。资源或包身份不匹配时停止，未通过校验的产物不能安装。\n\n",
            "Expected result and failures\nThe variant should keep the article and hide the ad banner. Compare both apps after installation. "
                + "A resource or package mismatch stops the task. An unverified APK cannot be installed.\n\n"))
        + plan.taskId() + "\n" + UiText.choose("输入 SHA-256 ", "Input SHA-256 ") + plan.inputSha()
        + "\n" + UiText.choose("计划 SHA-256 ", "Plan SHA-256 ") + plan.digest();
  }

  private static void ready(AppCompatActivity activity, AppForgeHarnessJob.Artifact artifact) {
    boolean label = AppForgeHarnessJob.LABEL_TARGET.equals(artifact.targetPackage());
    var dialog = new DshaDialogBuilder(activity)
        .setTitle(UiText.choose("Harness 改造包已签名", "Harness APK signed"))
        .setMessage("READY_TO_INSTALL\n" + artifact.targetPackage() + "\n"
            + UiText.choose("共存版已安装时，仅允许同签名、同版本更新。\n",
                "An installed variant can only be updated with the same signer and version.\n")
            + artifact.taskId() + "\nSHA-256 " + artifact.sha())
        .setPositiveButton(label ? UiText.choose("安装改名共存版", "Install renamed variant")
            : UiText.choose("安装去广告共存版", "Install side-by-side variant"),
            (ignored, which) -> AppForgeHarnessInstallActivity.open(activity, artifact.taskId()));
    dialog.setNegativeButton(UiText.choose("生成 Skill 草稿", "Compose Skill draft"),
        (ignored, which) -> AppForgeDraftActivity.open(activity, artifact.taskId()));
    dialog.show();
  }

  static <T> void work(AppCompatActivity activity, Callable<T> action, Consumer<T> done) {
    work(activity, action, done, () -> {});
  }

  @FunctionalInterface
  interface TaskAction<T> {
    T run(AppForgeHarnessJob.Cancellation cancellation) throws Exception;
  }

  static <T> void runTask(AppCompatActivity activity, String title, TaskAction<T> action, Consumer<T> done) {
    var cancellation = new AppForgeHarnessJob.Cancellation();
    var progress = new DshaDialogBuilder(activity).setTitle(title)
        .setMessage(UiText.choose("正在检查任务能否开始。", "Checking whether the task can start."))
        .setCancelable(false)
        .setNegativeButton(UiText.choose("取消运行", "Cancel running task"), null).show();
    var cancel = progress.getButton(android.content.DialogInterface.BUTTON_NEGATIVE);
    var update = new Runnable() {
      private AppForgeHarnessJob.Step displayed;

      @Override public void run() {
        if (!progress.isShowing() || !cancel.isEnabled() || activity.isFinishing() || activity.isDestroyed()) return;
        var step = cancellation.step();
        if (step != null && step != displayed) {
          progress.setMessage(progressText(step));
          displayed = step;
        }
        cancel.postDelayed(this, 200);
      }
    };
    progress.setOnDismissListener(ignored -> cancel.removeCallbacks(update));
    cancel.setOnClickListener(button -> {
      cancel.setEnabled(false);
      cancel.removeCallbacks(update);
      progress.setMessage(cancellation.request()
          ? UiText.choose("正在停止任务。", "Stopping the task.")
          : UiText.choose("任务正在提交结果。", "The task is saving its result."));
    });
    update.run();
    work(activity, () -> action.run(cancellation), done, progress::dismiss);
  }

  private static String progressText(AppForgeHarnessJob.Step step) {
    return switch (step) {
      case READ_INPUT -> UiText.choose("正在保存原 APK 的只读副本并准备分析。", "Saving a read-only APK copy and preparing analysis.");
      case ANALYZE -> UiText.choose("Harness 正在分析 APK。接下来会核对计划，再交给你审批。",
          "Harness is analyzing the APK. The plan will be checked before you review it.");
      case PLAN_WITH_MODEL -> UiText.choose("Harness 正在分析 APK 并请求 DeepSeek 生成计划。接下来会核对计划。",
          "Harness is analyzing the APK and requesting a DeepSeek plan. The plan will be checked next.");
      case VERIFY_PLAN -> UiText.choose("正在核对并保存待审批计划。", "Checking and saving the plan for review.");
      case VERIFY_APPROVAL -> UiText.choose("正在核对已批准的计划、原 APK 和 Skill 版本。通过后重建 APK。",
          "Checking the approved plan, source APK and Skill version before rebuilding.");
      case REBUILD -> UiText.choose("Harness 正在按批准的计划重建 APK。通过后对齐、签名并校验。",
          "Harness is rebuilding the APK from the approved plan. Alignment, signing and verification follow.");
      case SIGN_AND_VERIFY -> UiText.choose("正在对齐、签名并校验 APK。校验通过后保存结果。",
          "Aligning, signing and verifying the APK before saving the result.");
    };
  }

  private static <T> void work(AppCompatActivity activity, Callable<T> action, Consumer<T> done, Runnable finished) {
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
      finished.run();
      if (error == null) done.accept(value);
      else if (error.getCause() instanceof AppForgeHarnessJob.Cancelled)
        message(activity, UiText.choose("任务已取消", "Task cancelled"),
            UiText.choose("可从 Harness 任务记录查看结果。", "View the result in Harness task history."));
      else failure(activity, error.getCause() == null ? error : error.getCause());
    }));
  }

  private static void failure(AppCompatActivity activity, Throwable error) {
    String detail = error.getMessage();
    String code = detail != null && detail.matches("APPFORGE_[A-Z_]+") ? detail : "APPFORGE_HARNESS_FAILED";
    DiagnosticLog.record(activity, code, error.getClass().getSimpleName());
    if (error instanceof AppForgeApkStore.UnsupportedApkSet unsupported) {
      var archive = unsupported.archive();
      var inspection = unsupported.inspection();
      String contents = archive.hasTableOfContents()
          ? UiText.choose("发现 APK 集合索引（toc.pb）。", "APK set index (toc.pb) found.")
          : UiText.choose("集合没有 toc.pb 索引。", "This collection has no toc.pb index.");
      String identity;
      if (inspection.identity() != null) {
        var verified = inspection.identity();
        identity = UiText.choose("已核对包名、版本、签名和声明的拆分依赖。", "Package, version, signer and declared split dependencies verified.")
            + "\n" + verified.packageName() + " · " + verified.versionCode()
            + "\n" + UiText.choose("拆分名称 ", "Split names ") + String.join(", ", verified.splits())
            + "\n" + UiText.choose("证书 SHA-256 ", "Certificate SHA-256 ")
            + String.join("\n", verified.signerSha256());
      } else {
        String failure = inspection.errorCode();
        DiagnosticLog.record(activity, failure, "APK set");
        identity = apkSetFailure(failure) + "\n" + failure;
      }
      message(activity, UiText.choose("检测到 APK 集合", "APK collection detected"),
          UiText.choose("APK 条目数 ", "APK entries ") + archive.apkEntries().size() + "\n"
              + contents + "\n\n" + identity + "\n\n" + UiText.choose(
                  "当前改造入口需要独立 APK。若集合已为本机选好拆分包，请返回并选择「安装已配好的 APK 集合」。App 不会自动选片。",
                  "This modification workflow requires a standalone APK. If the set already contains the splits for this device, go back and choose “Install a prepared APK set”. AppForge does not select splits automatically."));
      return;
    }
    android.util.Log.e("AppForge", code, error);
    String description = switch (code) {
      case "APPFORGE_HARNESS_ENVIRONMENT_REQUIRED" -> UiText.choose(
          "请从「应用 → 准备 APK 工具环境」完成环境检查和准备。无需开启完全访问或启动 DSH。",
          "Use Apps → Prepare APK tool environment. Full access and a running DSH session are not required.");
      case "APPFORGE_HARNESS_START_REQUIRED" ->
          UiText.choose("请先在「启动」页启动 DSHA，再返回此任务。",
              "Start DSHA on the Launch tab before returning to this task.");
      case "APPFORGE_HARNESS_TOOLCHAIN_INVALID" ->
          UiText.choose("包内 APK 工具链未通过校验，任务已停止。",
              "The bundled APK tools failed verification. The task stopped.");
      case "APPFORGE_MODEL_KEY_REQUIRED", "APPFORGE_MODEL_KEY_UNAVAILABLE" ->
          UiText.choose("请检查 DeepSeek API Key 后重新生成计划。",
              "Check the DeepSeek API key and try generating the plan again.");
      case "APPFORGE_MODEL_AUTH" -> UiText.choose(
          "模型服务拒绝了凭据或访问权限。请在「我的 → DeepSeek 模型凭据」检查 API Key。",
          "The model service rejected the credential or access. Check the API key under Profile → DeepSeek model credential.");
      case "APPFORGE_MODEL_QUOTA" -> UiText.choose(
          "模型服务报告余额或额度不足，任务尚未进入修改阶段。",
          "The model service reported insufficient balance or quota. No patch was applied.");
      case "APPFORGE_MODEL_RATE_LIMIT" -> UiText.choose(
          "模型服务请求受限，请稍后重新发起任务。",
          "The model service rate limit was reached. Try the task again later.");
      case "APPFORGE_MODEL_SERVER" -> UiText.choose(
          "模型服务发生错误，请稍后重新发起任务。",
          "The model service failed. Try the task again later.");
      case "APPFORGE_MODEL_INVALID_REQUEST" -> UiText.choose(
          "模型服务拒绝了请求参数，任务尚未进入修改阶段。请导出任务错误码以便排查。",
          "The model service rejected the request parameters. No patch was applied. Export the task error code for investigation.");
      case "APPFORGE_MODEL_OUTPUT_LIMIT" -> UiText.choose(
          "模型达到输出上限，未生成完整计划；任务尚未进入修改阶段。",
          "The model reached its output limit without a complete plan. No patch was applied.");
      case "APPFORGE_MODEL_CONTEXT_WINDOW_EXCEEDED" -> UiText.choose(
          "模型上下文超过服务限制，请缩短需求后重新发起。",
          "The model context exceeded the service limit. Shorten the request and try again.");
      case "APPFORGE_MODEL_TIMEOUT", "APPFORGE_MODEL_NETWORK" -> UiText.choose(
          "模型连接失败或超时，请检查网络后重新发起任务。",
          "The model connection failed or timed out. Check the network and try again.");
      case "APPFORGE_MODEL_PLAN_INPUT" ->
          UiText.choose("请输入简短的改造需求。", "Enter a short description of the change.");
      case "APPFORGE_MODEL_PLAN_UNSUPPORTED" ->
          UiText.choose("模型没有返回当前任务可执行的改造操作。原 APK 已保留，可修改需求后重新分析。",
              "The model found no executable change for this task. The original APK is preserved; revise the request and analyze again.");
      case "APPFORGE_RECIPE_INPUT_CHANGED", "APPFORGE_RECIPE_CANDIDATE_MISMATCH" -> UiText.choose(
          "当前 APK 的身份、候选或原值与配方不匹配，已停止。请重新分析并审核计划。",
          "The APK identity, candidate or original value does not match the Recipe. Processing stopped; analyze again and review a new plan.");
      case "APPFORGE_RECIPE_SKILL_CHANGED" -> UiText.choose(
          "Skill 已停用、换版或归档内容发生变化，原审批不再有效。请重新选择并审核。",
          "The Skill was disabled, switched or changed. The prior approval is no longer valid; select and review it again.");
      case "APPFORGE_COEXIST_STRUCTURE_UNSUPPORTED" -> UiText.choose(
          "此 APK 使用共享 UID、Provider、自定义权限或 Instrumentation。当前无法完整核对这些引用的共存改写，已停止，原版未改。",
          "This APK uses shared UID, providers, custom permissions or instrumentation. Their side-by-side references cannot yet be fully verified. Processing stopped and the original is unchanged.");
      case "APPFORGE_COEXIST_PACKAGE_UNSUPPORTED" -> UiText.choose(
          "无法为原包计算合法的共存包名，可能超过包名长度上限；未执行修改。",
          "A valid side-by-side package name cannot be derived, possibly due to its length. No patch was applied.");
      case "APPFORGE_COEXIST_VERSION_UNSUPPORTED" -> UiText.choose(
          "原 APK 的版本码超过当前任务合同支持的范围，已停止；未猜测或替换版本。",
          "The source version code exceeds this task contract's supported range. Processing stopped without guessing or replacing the version.");
      case "APPFORGE_COEXIST_COMPONENT_UNSUPPORTED", "APPFORGE_COEXIST_NAMESPACE_UNSUPPORTED", "APPFORGE_COEXIST_MANIFEST_INVALID" -> UiText.choose(
          "Manifest 的组件名或命名空间无法按当前规则完整改为共存身份，已停止，原版保留。",
          "Manifest component names or namespaces cannot be completely mapped to a side-by-side identity by the current rules. Processing stopped and the original is preserved.");
      case "APPFORGE_PATCH_PRECONDITION_FAILED" -> UiText.choose(
          "分析后工作副本的文件清单或内容发生变化，原计划已失效，已停止重建。请重新分析。",
          "Files or their contents changed after analysis, invalidating the plan. Rebuilding stopped. Analyze again.");
      case "APPFORGE_ANALYSIS_LIMIT" -> UiText.choose(
          "静态分析超过当前文件数量或读取大小上限，未执行修改。",
          "Static analysis exceeded a file-count or read-size limit. No patch was applied.");
      case "APPFORGE_GENERAL_APK_LIMIT" -> UiText.choose(
          "所选 APK 超过通用任务的 64 MiB 上限，未创建改造副本。",
          "The APK exceeds the general task's 64 MiB limit. No work copy was created.");
      case "APPFORGE_HARNESS_TOOL_FAILED" -> UiText.choose(
          "本地 APK 工具执行失败，未形成通过校验的安装产物；原 APK 保留。",
          "A local APK tool failed. No verified installation artifact was produced; the original APK is preserved.");
      case "APPFORGE_GENERAL_REPLAN_ALREADY_STARTED" -> UiText.choose(
          "此失败已有一次重规划尝试，不重复发送模型请求。请查看任务记录；如需再次处理，请明确新建任务。",
          "A replan was already attempted for this failure. No model request was repeated. Review task history or explicitly start a new task.");
      case "APPFORGE_GENERAL_REPLAN_INVALID" -> UiText.choose(
          "重规划的原输入、批准计划、扫描结果或预算不再匹配，已停止。原失败记录和原 APK 保留。",
          "The replan input, approved plan, scan or budget no longer matches. Processing stopped; the failed record and original APK are preserved.");
      case "APPFORGE_MODEL_PLAN_INVALID", "APPFORGE_MODEL_PLAN_FAILED", "APPFORGE_MODEL_INCOMPLETE" ->
          UiText.choose("模型计划未通过校验或生成失败，可重新发起请求。",
              "The model plan failed generation or validation. You can try again.");
      case "APPFORGE_HARNESS_TARGET_CONFLICT" ->
          UiText.choose("共存包名已被不同签名或版本占用，已停止安装。",
              "The variant package has a different signer or version. Installation was blocked.");
      case "APPFORGE_SIGNER_RESTORE_PENDING" ->
          UiText.choose("签名恢复尚未完成。请在「我的 → 本地签名身份」继续恢复。",
              "Finish restoring the signing identity under Profile → Local signing identity.");
      case AppForgeHarnessJob.ANALYZE_RESOURCE_MISMATCH ->
          UiText.choose("分析已停止。目标资源缺失或与配方不匹配。",
              "Analysis stopped. A target resource is missing or does not match the recipe.");
      case AppForgeHarnessJob.BUILD_RESOURCE_MISMATCH ->
          UiText.choose("构建已停止。重新检查发现目标资源与配方不匹配。",
              "Build stopped. A target resource failed the recipe check.");
      case AppForgeHarnessJob.BUILD_AAPT2_UNAVAILABLE ->
          UiText.choose("此设备未能运行包内 AAPT2。构建已停止，可从任务记录导出日志。",
              "The bundled AAPT2 could not run on this device. Build stopped. Export the log from task history.");
      case AppForgeHarnessJob.BUILD_DECODE_FAILED ->
          UiText.choose("构建前重新解包失败。请从任务记录查看失败信息。",
              "APK decoding failed before rebuilding. See the failure in task history.");
      case AppForgeHarnessJob.BUILD_PATCH_WRITE_FAILED ->
          UiText.choose("无法保存工作副本中的改动。请从任务记录查看失败信息。",
              "Could not save changes to the working copy. See the failure in task history.");
      case AppForgeHarnessJob.BUILD_STORAGE_INSUFFICIENT ->
          UiText.choose("构建空间不足。原始 APK 已保留。释放空间后可发起新任务。",
              "There is not enough space to build the APK. The original is preserved. Free up space and start a new task.");
      case AppForgeHarnessJob.BUILD_REBUILD_FAILED, com.deepseekharness.app.util.AppForgeBuildReplan.FAILURE ->
          UiText.choose("Apktool 未能重新打包 APK。请从任务记录查看失败信息。",
              "Apktool could not rebuild the APK. See the failure in task history.");
      case AppForgeHarnessJob.BUILD_OUTPUT_CHECK_FAILED ->
          UiText.choose("重建包未通过包身份或资源校验，未进入签名阶段。",
              "The rebuilt APK failed package identity or resource verification. Signing did not start.");
      case "APPFORGE_SPLIT_UNSUPPORTED" ->
          UiText.choose("此改造入口支持单个 APK。检测到拆分 APK 或 APK 集合。",
              "This workflow supports one APK. A split APK or APK set was detected.");
      case "APPFORGE_IMPORT_LIMIT" -> UiText.choose("所选 APK 超过当前入口允许的大小上限。", "The selected APK exceeds this import option's size limit.");
      case AppForgeApkStore.STORAGE_INSUFFICIENT ->
          UiText.choose("设备剩余空间不足，无法暂存 APK。释放空间后可重试。",
              "There is not enough free space to stage the APK. Free up space and try again.");
      case "APPFORGE_IMPORT_ARCHIVE_LIMIT" ->
          UiText.choose("所选文件的归档规模超出限制。", "The selected file exceeds the archive limits.");
      case "APPFORGE_IMPORT_APK_INVALID" ->
          UiText.choose("所选文件无法识别为有效 APK 或 APK 集合。",
              "The selected file could not be recognized as a valid APK or APK collection.");
      case "APPFORGE_IMPORT_SIGNATURE" ->
          UiText.choose("所选 APK 未通过签名校验。", "The selected APK failed signature verification.");
      default -> code;
    };
    message(activity, UiText.choose("Harness 任务失败", "Harness task failed"), description);
  }

  private static String apkSetFailure(String code) {
    return switch (code) {
      case "APPFORGE_APKSET_BASE_OR_SPLIT_MISSING" ->
          UiText.choose("集合缺少基础包或拆分包。", "The base APK or its splits are missing.");
      case "APPFORGE_APKSET_DUPLICATE" ->
          UiText.choose("集合含重复基础包或拆分名。", "The set contains duplicate base APKs or split names.");
      case "APPFORGE_APKSET_SIGNATURE" ->
          UiText.choose("集合内 APK 未通过签名校验。", "An APK in the set failed signature verification.");
      case "APPFORGE_APKSET_IDENTITY_MISMATCH" ->
          UiText.choose("集合内 APK 的包名、版本或证书不一致。", "The APKs have different package names, versions or certificates.");
      case "APPFORGE_APKSET_DEPENDENCY" ->
          UiText.choose("集合缺少拆分依赖或依赖成环。", "The set has a missing split dependency or a dependency cycle.");
      case "APPFORGE_APKSET_TARGETING_UNSUPPORTED" ->
          UiText.choose("集合声明了当前尚不支持的拆分类型。", "The set declares split types that this version cannot check.");
      case "APPFORGE_APKSET_SDK" ->
          UiText.choose("集合内 APK 要求更高版本的 Android。", "An APK in the set requires a newer Android version.");
      case "APPFORGE_APKSET_LIMIT" ->
          UiText.choose("集合的 APK 数量或大小超过限制。", "The set exceeds the component count or size limit.");
      default -> UiText.choose("集合内 APK 或清单无法读取。", "An APK or manifest in the set could not be read.");
    };
  }

  static void message(AppCompatActivity activity, String title, String content) {
    new DshaDialogBuilder(activity).setTitle(title).setMessage(content)
        .setPositiveButton(android.R.string.ok, null).show();
  }
}
