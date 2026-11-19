package com.deepseekharness.app.ui;

import android.content.Intent;
import android.net.Uri;
import android.os.Bundle;
import android.text.InputType;
import android.view.View;
import android.view.WindowManager;
import android.widget.Button;
import android.widget.EditText;
import android.widget.LinearLayout;
import android.widget.ScrollView;
import android.widget.TextView;
import androidx.activity.result.contract.ActivityResultContracts;
import androidx.annotation.RequiresApi;
import androidx.appcompat.app.AppCompatActivity;
import com.deepseekharness.app.appforge.AppForgeSigningIdentity;
import com.deepseekharness.app.core.AppForgeAccess;
import com.deepseekharness.app.core.DiagnosticLog;
import com.deepseekharness.app.util.UiText;
import java.util.Arrays;
import java.util.concurrent.Callable;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.CompletionException;
import java.util.function.Consumer;

/** 签名备份独立于系统备份、任务日志和 Skill 发布。 */
@RequiresApi(30)
public final class AppForgeSigningIdentityActivity extends AppCompatActivity {
  private static final String APPROVED_SHA = "approved-sha";
  private AppForgeSigningIdentity identity;
  private LinearLayout body;
  private String approved;
  private boolean busy;

  private final androidx.activity.result.ActivityResultLauncher<String[]> opener =
      registerForActivityResult(new ActivityResultContracts.OpenDocument(), uri -> {
        if (uri != null && AppForgeAccess.allowsWorkbench()) password(false, uri);
      });
  private final androidx.activity.result.ActivityResultLauncher<String> saver =
      registerForActivityResult(new ActivityResultContracts.CreateDocument("application/octet-stream"), uri -> {
        String expected = approved;
        approved = null;
        if (uri != null && expected != null) {
          work(() -> identity.exportBackup(uri, expected), sha ->
              message(t("已读回核对签名备份", "Signing backup readback verified"), "SHA-256 " + sha));
        }
      });

  static void open(AppCompatActivity activity) {
    activity.startActivity(new Intent(activity, AppForgeSigningIdentityActivity.class));
  }

  @Override protected void onCreate(Bundle saved) {
    super.onCreate(saved);
    if (!AppForgeAccess.enabled() || !AppForgeAccess.allowsWorkbench()
        || android.os.Build.VERSION.SDK_INT < 30) {
      finish();
      return;
    }
    getWindow().addFlags(WindowManager.LayoutParams.FLAG_SECURE);
    identity = new AppForgeSigningIdentity(this);
    approved = saved == null ? null : saved.getString(APPROVED_SHA);
    var scroll = new ScrollView(this);
    body = new LinearLayout(this);
    body.setOrientation(LinearLayout.VERTICAL);
    int pad = Math.round(24 * getResources().getDisplayMetrics().density);
    body.setPadding(pad, pad, pad, pad);
    scroll.addView(body);
    setContentView(scroll);
    work(identity::status, this::render);
  }

  @Override protected void onResume() {
    super.onResume();
    if (identity != null && !AppForgeAccess.allowsWorkbench()) finish();
  }

  @Override protected void onSaveInstanceState(Bundle state) {
    super.onSaveInstanceState(state);
    if (approved != null) state.putString(APPROVED_SHA, approved);
  }

  private void render(AppForgeSigningIdentity.Status status) {
    body.removeAllViews();
    var details = new TextView(this);
    details.setTextIsSelectable(true);
    details.setText(switch (status.mode()) {
      case EMPTY -> t("尚未创建签名。可在首次签名前创建可备份身份，或恢复已有备份。",
          "Create a backup-capable identity or restore an existing backup before the first signing.");
      case DEVICE_ONLY -> t("当前签名仅保存在本机。Android Keystore 不允许导出其私钥。",
          "This device-only identity is stored in Android Keystore, which prevents private key export.");
      case PORTABLE -> t("当前签名支持密码加密备份。请把备份和密码分开保管。",
          "This signing identity has a password-encrypted backup. Keep the backup and password separate.");
      case RESTORE_PENDING -> t("已保存加密备份。完成恢复后可以继续签名。",
          "An encrypted backup is saved. Finish restoring it to resume signing.");
    } + (status.certificate().isEmpty() ? "" : "\n\n" + t("证书 SHA-256 ", "Certificate SHA-256 ")
        + status.certificate()));
    body.addView(details);
    if (status.mode() == AppForgeSigningIdentity.Mode.EMPTY) {
      button(t("创建可备份签名", "Create backup-capable identity"), () -> password(true, null));
      button(t("选择已有签名备份", "Choose a signing backup"), () -> opener.launch(new String[]{"*/*"}));
    }
    if (status.mode() == AppForgeSigningIdentity.Mode.RESTORE_PENDING)
      button(t("继续恢复本机备份", "Resume local backup restore"), () -> password(false, null));
    if (status.mode() == AppForgeSigningIdentity.Mode.PORTABLE
        || status.mode() == AppForgeSigningIdentity.Mode.RESTORE_PENDING)
      button(t("保存加密签名备份", "Save encrypted signing backup"), this::reviewExport);
  }

  private void button(String title, Runnable action) {
    var button = new Button(this);
    button.setText(title);
    button.setOnClickListener(v -> {
      if (!busy && approved == null && AppForgeAccess.allowsWorkbench()) action.run();
    });
    body.addView(button);
  }

  private void password(boolean create, Uri source) {
    var box = new LinearLayout(this);
    box.setOrientation(LinearLayout.VERTICAL);
    int pad = Math.round(24 * getResources().getDisplayMetrics().density);
    box.setPadding(pad, 0, pad, 0);
    var note = new TextView(this);
    note.setText(t("持有备份和密码的人可以签发应用更新。请使用至少 12 个字符并单独保管密码。",
        "Anyone with the backup and password can sign app updates. Use at least 12 characters and store the password separately."));
    box.addView(note);
    EditText first = passwordField(box, t("备份密码", "Backup password"));
    EditText second = create ? passwordField(box, t("再次输入密码", "Repeat password")) : null;
    var scroll = new ScrollView(this);
    scroll.addView(box);
    var dialog = new DshaDialogBuilder(this)
        .setTitle(create ? t("创建可备份签名", "Create backup-capable identity")
            : t("恢复签名身份", "Restore signing identity"))
        .setView(scroll).setNegativeButton(android.R.string.cancel, null)
        .setPositiveButton(android.R.string.ok, null).create();
    var window = dialog.getWindow();
    if (window != null) window.addFlags(WindowManager.LayoutParams.FLAG_SECURE);
    dialog.show();
    dialog.setOnDismissListener(ignored -> {
      first.setText("");
      if (second != null) second.setText("");
    });
    dialog.getButton(android.content.DialogInterface.BUTTON_POSITIVE).setOnClickListener(v -> {
      char[] value = copyPassword(first);
      char[] confirmation = second == null ? null : copyPassword(second);
      boolean match = confirmation == null || Arrays.equals(value, confirmation);
      if (confirmation != null) Arrays.fill(confirmation, '\0');
      if (value.length < 12 || value.length > 128 || !match) {
        Arrays.fill(value, '\0');
        first.setError(t("请检查密码长度及两次输入。", "Check the password length and confirmation."));
        return;
      }
      dialog.dismiss();
      work(() -> {
        try {
          if (create) return identity.create(value);
          return source == null ? identity.resume(value) : identity.importBackup(source, value);
        } finally {
          Arrays.fill(value, '\0');
        }
      }, this::render, true);
    });
  }

  private EditText passwordField(LinearLayout box, String hint) {
    var field = new EditText(this);
    field.setHint(hint);
    field.setInputType(InputType.TYPE_CLASS_TEXT | InputType.TYPE_TEXT_VARIATION_PASSWORD);
    field.setSaveEnabled(false);
    field.setImportantForAutofill(View.IMPORTANT_FOR_AUTOFILL_NO);
    field.setFilters(new android.text.InputFilter[]{new android.text.InputFilter.LengthFilter(128)});
    box.addView(field);
    return field;
  }

  private static char[] copyPassword(EditText field) {
    var text = field.getText();
    char[] value = new char[text.length()];
    text.getChars(0, text.length(), value, 0);
    return value;
  }

  private void reviewExport() {
    work(identity::backupDigest, sha -> new DshaDialogBuilder(this)
        .setTitle(t("保存加密签名备份", "Save encrypted signing backup"))
        .setMessage(t("仅保存到你选择的位置。恢复签名时需要备份密码。",
            "Save to a location you choose. The password is required to restore the identity.") + "\nSHA-256 " + sha)
        .setNegativeButton(android.R.string.cancel, null)
        .setPositiveButton(t("选择保存位置", "Choose save location"), (dialog, which) -> {
          if (busy || approved != null || !AppForgeAccess.allowsWorkbench()) return;
          approved = sha;
          saver.launch("AppForge-signing-identity.dshasigner");
        }).show());
  }

  private <T> void work(Callable<T> action, Consumer<T> done) {
    work(action, done, false);
  }

  private <T> void work(Callable<T> action, Consumer<T> done, boolean refreshOnError) {
    busy = true;
    CompletableFuture.supplyAsync(() -> {
      try {
        return action.call();
      } catch (Exception error) {
        throw new CompletionException(error);
      }
    }).whenComplete((value, error) -> runOnUiThread(() -> {
      busy = false;
      if (isFinishing() || isDestroyed()) return;
      if (error == null) {
        done.accept(value);
        return;
      }
      var cause = error.getCause() == null ? error : error.getCause();
      String detail = cause.getMessage();
      String code = detail != null && detail.matches("APPFORGE_SIGNER_[A-Z_]+")
          ? detail : "APPFORGE_SIGNER_OPERATION_FAILED";
      DiagnosticLog.record(this, code, cause.getClass().getSimpleName());
      String reason = switch (code) {
        case "APPFORGE_SIGNER_BACKUP_INVALID" -> t("密码错误或备份文件无效。", "The password or backup file is invalid.");
        case AppForgeSigningIdentity.TASK_RECORDS_INVALID -> t(
            "无法核对本机任务中的签名产物，尚未导入密钥。请保留记录，导出诊断后修复任务记录。",
            "Signed outputs in local task records could not be checked. No key was imported. Preserve the records, export diagnostics, and repair them.");
        case "APPFORGE_SIGNER_DEVICE_ONLY", "APPFORGE_SIGNER_ALREADY_CONFIGURED",
             "APPFORGE_SIGNER_BACKUP_CONFLICT", "APPFORGE_SIGNER_INSTALLED_CONFLICT" ->
            t("此设备已保留另一签名身份或安装了证书不同的改造包。",
                "This device already holds another identity or a variant with a different certificate.");
        default -> t("请查看当前签名状态后再试。", "Check the current signing status and try again.");
      };
      message(t("签名身份操作失败", "Signing identity operation failed"), reason + "\n" + code);
      if (refreshOnError) work(identity::status, this::render);
    }));
  }

  private void message(String title, String content) {
    AppForgeSkillZipDialog.message(this, title, content);
  }

  private static String t(String chinese, String english) {
    return UiText.choose(chinese, english);
  }
}
