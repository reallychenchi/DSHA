package com.deepseekharness.app.ui;

import android.content.ActivityNotFoundException;
import android.content.Intent;
import android.net.Uri;
import android.text.InputFilter;
import android.text.InputType;
import android.view.View;
import android.view.inputmethod.EditorInfo;
import android.widget.EditText;
import androidx.annotation.RequiresApi;
import androidx.appcompat.app.AppCompatActivity;
import com.deepseekharness.app.appforge.AppForgeClawHubDeviceLogin;
import com.deepseekharness.app.appforge.AppForgePublishPlan;
import com.deepseekharness.app.appforge.AppForgePublishStore;
import com.deepseekharness.app.appforge.AppForgeSkillComposer;
import com.deepseekharness.app.core.DiagnosticLog;
import com.deepseekharness.app.util.UiText;

/** 发布前预检、账号绑定、公开确认与回执查询各自独立。 */
@RequiresApi(30)
final class AppForgePublishDialog {
  private final AppCompatActivity activity;
  private final AppForgeSkillComposer.Draft draft;
  private final AppForgeClawHubDeviceLogin deviceLogin = new AppForgeClawHubDeviceLogin();

  private AppForgePublishDialog(AppCompatActivity activity, AppForgeSkillComposer.Draft draft) {
    this.activity = activity;
    this.draft = draft;
  }

  static void open(AppCompatActivity activity, AppForgeSkillComposer.Draft draft) {
    new AppForgePublishDialog(activity, draft).selectScope();
  }

  static void history(AppCompatActivity activity) {
    AppForgeSkillZipDialog.work(activity, () -> store(activity).receipts(), receipts -> {
      String title = t("ClawHub 发布记录", "ClawHub publication history");
      if (receipts.isEmpty()) {
        AppForgeSkillZipDialog.message(activity, title,
            t("本机暂无发布记录。", "No publication records on this device."));
        return;
      }
      String[] items = receipts.stream().map(AppForgePublishDialog::releaseName).toArray(String[]::new);
      new DshaDialogBuilder(activity).setTitle(title)
          .setItems(items, (dialog, index) -> result(activity, receipts.get(index)))
          .setNegativeButton(android.R.string.cancel, null).show();
    });
  }

  private void selectScope() {
    new DshaDialogBuilder(activity).setTitle(t("ClawHub 发布预检", "ClawHub publish dry run"))
        .setItems(new String[] {t("仅 Skill", "Skill only"), t("Skill 和 Recipe", "Skill and Recipe")},
            (dialog, index) -> version(index == 0 ? AppForgeSkillComposer.Format.SKILL : AppForgeSkillComposer.Format.COMBINED))
        .setNegativeButton(android.R.string.cancel, null).show();
  }

  private void version(AppForgeSkillComposer.Format format) {
    var field = new EditText(activity);
    field.setSingleLine(true);
    field.setInputType(InputType.TYPE_CLASS_TEXT | InputType.TYPE_TEXT_VARIATION_URI | InputType.TYPE_TEXT_FLAG_NO_SUGGESTIONS);
    field.setFilters(new InputFilter[] {new InputFilter.LengthFilter(64)});
    field.setText("1.0.0");
    new DshaDialogBuilder(activity).setTitle(t("发布版本", "Release version")).setView(field)
        .setNegativeButton(android.R.string.cancel, null)
        .setPositiveButton(t("运行本地预检", "Run local dry run"), (dialog, which) -> {
          String version = field.getText().toString().trim();
          AppForgeSkillZipDialog.work(activity, () -> {
            var plan = AppForgePublishPlan.dryRun(draft, format, version);
            DiagnosticLog.record(activity.getApplicationContext(), "APPFORGE_PUBLISH_DRY_RUN_PASSED", "");
            return plan;
          }, this::preview);
        }).show();
  }

  private void preview(AppForgePublishPlan plan) {
    var details = new StringBuilder(releaseDetails(plan, ""))
        .append("\n").append("ClawHub · MIT-0\n\n")
        .append(t("仅本地检查，未向平台上传。", "Local validation only. Nothing was uploaded."))
        .append("\n\nZIP SHA-256 ").append(plan.zipSha());
    plan.digests().forEach((name, hash) -> details.append("\n\n").append(name).append("\nSHA-256 ").append(hash));
    var page = publicationPage(activity, t("ClawHub 本地预检通过", "ClawHub local dry run passed"), details.toString());
    var dialog = CardSheet.create(activity, page);
    action(page, dialog, t("逐文件审核", "Review files"), false,
        () -> reviewFiles(plan, () -> preview(plan)));
    action(page, dialog, t("查看作者与发布状态", "View author and publication state"), true,
        () -> AppForgeSkillZipDialog.work(activity, () -> store().owner(), owner -> {
          if (owner.isEmpty()) connectOptions(plan);
          else author(plan, owner);
        }));
    showSheet(activity, page, dialog);
  }

  private void reviewFiles(AppForgePublishPlan plan, Runnable goBack) {
    String[] names = plan.digests().keySet().toArray(new String[0]);
    new DshaDialogBuilder(activity).setTitle(t("待发布文件", "Files to publish"))
        .setItems(names, (dialog, index) -> {
          String name = names[index];
          AppForgeDraftActivity.preview(activity, name, plan.fileText(name), () -> reviewFiles(plan, goBack));
        })
        .setNegativeButton(t("返回", "Back"), (dialog, which) -> goBack.run()).show();
  }

  private void connectOptions(AppForgePublishPlan plan) {
    new DshaDialogBuilder(activity).setTitle(t("连接 ClawHub 作者账号", "Connect ClawHub author account"))
        .setItems(new String[] {t("使用设备码授权", "Authorize with a device code"),
            t("输入 API Token", "Enter an API token")}, (dialog, index) -> {
              if (index == 0) AppForgeSkillZipDialog.work(activity, deviceLogin::start,
                  challenge -> deviceCode(plan, challenge, ""));
              else connect(plan);
            }).setNegativeButton(android.R.string.cancel, null).show();
  }

  private void deviceCode(AppForgePublishPlan plan, AppForgeClawHubDeviceLogin.Challenge challenge,
      String status) {
    var page = publicationPage(activity, t("ClawHub 设备码授权", "ClawHub device authorization"),
        challenge.verification() + "\n\n"
            + t("在 ClawHub 网页登录，核对授权码并授权。返回后点击「检查授权」。",
                "Sign in on the ClawHub website, verify the code, then authorize. Return here to check approval."));
    var dialog = CardSheet.create(activity, page);
    var code = page.text(challenge.userCode(), 16, com.deepseekharness.app.R.color.text);
    code.setTextIsSelectable(true);
    page.footer.addView(code);
    if (!status.isEmpty()) page.footer.addView(page.text(status, 13, com.deepseekharness.app.R.color.text_secondary));
    page.button(page.footer, t("打开授权网页", "Open authorization page"), false, () -> {
      try {
        activity.startActivity(new Intent(Intent.ACTION_VIEW, Uri.parse(challenge.verification().toString()))
            .addCategory(Intent.CATEGORY_BROWSABLE));
      } catch (ActivityNotFoundException missing) {
        AppForgeSkillZipDialog.message(activity, t("无法打开浏览器", "Could not open a browser"),
            t("可在其他设备打开授权网址。", "Open the authorization URL on another device."));
      }
    });
    action(page, dialog, t("检查授权", "Check approval"), true,
        () -> AppForgeSkillZipDialog.work(activity, () -> deviceLogin.check(challenge, store()), result -> {
          switch (result.state()) {
            case AUTHORIZED -> author(plan, result.owner());
            case PENDING -> deviceCode(plan, challenge,
                t("等待网页授权。", "Waiting for website approval."));
            case TOO_SOON -> deviceCode(plan, challenge,
                t("请等待后再检查。", "Wait before checking again."));
          }
        }));
    showSheet(activity, page, dialog);
  }

  private void connect(AppForgePublishPlan plan) {
    var field = new EditText(activity);
    field.setSingleLine(true);
    field.setHint("ClawHub API Token");
    field.setInputType(InputType.TYPE_CLASS_TEXT | InputType.TYPE_TEXT_VARIATION_PASSWORD);
    field.setSaveEnabled(false);
    field.setImportantForAutofill(View.IMPORTANT_FOR_AUTOFILL_NO_EXCLUDE_DESCENDANTS);
    field.setImeOptions(EditorInfo.IME_FLAG_NO_PERSONALIZED_LEARNING);
    field.setFilters(new InputFilter[] {new InputFilter.LengthFilter(260)});
    new DshaDialogBuilder(activity).setTitle(t("连接 ClawHub 作者账号", "Connect ClawHub author account"))
        .setMessage(t("在 ClawHub 设置中创建 API Token。验证后加密保存在本机。", "Create an API token in ClawHub settings. The app verifies and encrypts it on this device."))
        .setView(field).setNegativeButton(android.R.string.cancel, null)
        .setPositiveButton(t("验证并保存 Token", "Verify and save token"), (dialog, which) -> {
          String token = field.getText().toString().trim();
          field.setText("");
          AppForgeSkillZipDialog.work(activity, () -> store().connect(token), owner -> author(plan, owner));
        }).show();
  }

  private void author(AppForgePublishPlan plan, String owner) {
    var page = publicationPage(activity, t("ClawHub 作者", "ClawHub author"),
        owner + "\n" + plan.slug() + "@" + plan.version());
    var dialog = CardSheet.create(activity, page);
    var author = page.text(owner, 14, com.deepseekharness.app.R.color.text);
    author.setMaxLines(1);
    author.setEllipsize(android.text.TextUtils.TruncateAt.END);
    page.footer.addView(author);
    action(page, dialog, t("断开本机账号", "Disconnect local account"), false,
        () -> AppForgeSkillZipDialog.work(activity, () -> {
          store().disconnect();
          return "";
        }, ignored -> AppForgeSkillZipDialog.message(activity, t("已断开账号", "Account disconnected"), owner)));
    action(page, dialog, t("继续", "Continue"), true,
        () -> AppForgeSkillZipDialog.work(activity, () -> store().inspect(owner, plan), receipt -> {
          if (receipt == null) confirm(plan, owner);
          else result(activity, receipt);
        }));
    showSheet(activity, page, dialog);
  }

  private void confirm(AppForgePublishPlan plan, String owner) {
    var page = publicationPage(activity, t("确认公开发布到 ClawHub？", "Publish publicly to ClawHub?"),
        t("一旦公开，即使下架，已被下载或再分发的副本也无法收回。MIT-0 允许他人使用、修改和再分发。提交后需等平台审核。",
            "Once public, downloaded or redistributed copies cannot be recalled by removing the listing. MIT-0 permits use, modification and redistribution. Submission is subject to platform review.")
            + "\n\n" + releaseDetails(plan, owner + "/") + "\n\n"
            + String.join("\n", plan.digests().keySet()) + "\n\nZIP SHA-256 " + plan.zipSha());
    var dialog = CardSheet.create(activity, page);
    page.footer.addView(page.text(t("已传播副本无法收回。", "Shared copies cannot be recalled."),
        13, com.deepseekharness.app.R.color.text_secondary));
    action(page, dialog, t("逐文件审核", "Review files"), false,
        () -> reviewFiles(plan, () -> confirm(plan, owner)));
    action(page, dialog, t("接受 MIT-0 并公开提交", "Accept MIT-0 and submit"), true,
        () -> AppForgeSkillZipDialog.work(activity, () -> store().submit(owner, plan, true),
            receipt -> result(activity, receipt)));
    showSheet(activity, page, dialog);
  }

  private static String releaseName(AppForgePublishStore.Receipt receipt) {
    return receipt.owner() + "/" + receipt.slug() + "@" + receipt.version();
  }

  private static String releaseDetails(AppForgePublishPlan plan, String ownerPrefix) {
    return ownerPrefix + plan.slug() + "@" + plan.version() + "\n" + plan.displayName() + "\n" + plan.changelog();
  }

  private static void result(AppCompatActivity activity, AppForgePublishStore.Receipt receipt) {
    String status = switch (receipt.state()) {
      case "PUBLISHED" -> t("平台报告已公开", "Registry reports published");
      case "REJECTED" -> t("平台拒绝或发布失效", "Rejected or expired");
      case "ACCEPTED" -> t("已受理，公开状态待查询", "Accepted; public status needs verification");
      case "PENDING" -> t("平台审核中", "Platform checks pending");
      case "CHECKS_RETRYING" -> t("平台将重试检查，请稍后查询同一版本", "Platform will retry checks. Check this version again later.");
      case "CHECKS_FAILED" -> t("平台检查未能成功完成", "Platform checks failed to complete");
      case "CHECKS_INCOMPLETE" -> t("平台检查未完成", "Platform checks incomplete");
      case "CHECKS_EVIDENCE_MISSING" -> t("平台缺少完成检查所需的证据", "Platform checks are missing required evidence");
      case "UNAVAILABLE" -> t("平台找不到可核对的发布尝试", "Platform found no verifiable publication attempt");
      default -> t("提交结果待确认", "Submission outcome uncertain");
    };
    var page = publicationPage(activity, t("ClawHub 发布回执", "ClawHub publish receipt"),
        status + "\n" + releaseName(receipt)
            + "\n" + receipt.url() + "\n" + t("提交预检 ZIP SHA-256 ", "Reviewed ZIP SHA-256 ")
            + receipt.zipSha()
            + (receipt.publicZipSha().isEmpty() ? "" : "\n"
                + t("匿名下载文件已匹配，下载 ZIP SHA-256 ", "Public files matched, downloaded ZIP SHA-256 ")
                + receipt.publicZipSha())
            + (receipt.code().isEmpty() ? "" : "\n" + receipt.code()));
    var dialog = CardSheet.create(activity, page);
    action(page, dialog, t("查询平台状态", "Check registry status"), true,
        () -> AppForgeSkillZipDialog.work(activity, () -> {
          var store = store(activity);
          return receipt.owner().equals(store.owner()) ? store.refresh(receipt) : null;
        }, updated -> {
          if (updated != null) result(activity, updated);
          else new DshaDialogBuilder(activity).setTitle(t("需要原作者账号", "Original author account required"))
              .setMessage(t("请从发布预检连接原作者账号，再查询平台状态。",
                  "Connect the original author account from the publish dry run, then check the registry status."))
              .setPositiveButton(android.R.string.ok, (window, button) -> result(activity, receipt)).show();
        }));
    if ("PUBLISHED".equals(receipt.state()) && !receipt.digests().isEmpty())
      action(page, dialog, t("核验公开下载", "Verify public download"), false,
          () -> AppForgeSkillZipDialog.work(activity, () -> store(activity).verifyPublicArchive(receipt),
              updated -> result(activity, updated)));
    showSheet(activity, page, dialog);
  }

  private static CardPage publicationPage(AppCompatActivity activity, String title, String details) {
    var page = new CardPage(activity, title, "");
    var body = page.text(details, 14, com.deepseekharness.app.R.color.text_secondary);
    body.setPadding(0, page.dp(12), 0, 0);
    body.setTextIsSelectable(true);
    page.content.addView(body);
    return page;
  }

  private static void action(CardPage page, androidx.appcompat.app.AlertDialog dialog,
      String title, boolean primary, Runnable action) {
    page.button(page.footer, title, primary, () -> {
      dialog.dismiss();
      action.run();
    });
  }

  private static void showSheet(AppCompatActivity activity, CardPage page, androidx.appcompat.app.AlertDialog dialog) {
    page.button(page.footer, activity.getString(android.R.string.cancel), false, dialog::dismiss);
    CardSheet.show(dialog, activity);
  }

  private AppForgePublishStore store() throws java.io.IOException {
    return store(activity);
  }

  private static AppForgePublishStore store(AppCompatActivity activity) throws java.io.IOException {
    return new AppForgePublishStore(activity.getApplicationContext());
  }

  private static String t(String chinese, String english) {
    return UiText.choose(chinese, english);
  }
}
