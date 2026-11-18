package com.deepseekharness.app.ui;

import android.text.InputType;
import android.view.View;
import android.view.WindowManager;
import android.view.inputmethod.EditorInfo;
import android.widget.EditText;
import android.widget.Button;
import android.widget.LinearLayout;
import android.widget.ScrollView;
import android.widget.TextView;
import androidx.appcompat.app.AppCompatActivity;
import com.deepseekharness.app.core.AppForgeAccess;
import com.deepseekharness.app.R;
import com.deepseekharness.app.core.ConfigStore;
import com.deepseekharness.app.util.CredentialRead;
import com.deepseekharness.app.util.UiText;
import java.io.IOException;

/** 原生模型凭据的显式配置入口，不读取网页凭据、不发起网络请求。 */
@androidx.annotation.RequiresApi(30)
final class AppForgeModelKeyDialog {
  private static final int MAX_KEY_CHARS = 16384;
  private AppForgeModelKeyDialog() {}

  interface Store {
    CredentialRead read();
    boolean save(String value);
  }

  static void open(AppCompatActivity activity) {
    var config = new ConfigStore(activity.getApplicationContext());
    open(activity, new Store() {
      @Override public CredentialRead read() { return config.readApiKey(); }
      @Override public boolean save(String value) { return config.saveApiKey(value); }
    });
  }

  static void open(AppCompatActivity activity, Store store) {
    if (!AppForgeAccess.enabled()) return;
    AppForgeSkillZipDialog.work(activity, store::read, status -> show(activity, store, status),
        t("模型凭据读取失败", "Model credential read failed"));
  }

  static androidx.appcompat.app.AlertDialog show(AppCompatActivity activity, Store store, CredentialRead status) {
    var builder = new DshaDialogBuilder(activity);
    var input = new EditText(builder.getContext());
    input.setSingleLine(true);
    input.setInputType(InputType.TYPE_CLASS_TEXT | InputType.TYPE_TEXT_VARIATION_PASSWORD);
    input.setImeOptions(EditorInfo.IME_FLAG_NO_PERSONALIZED_LEARNING);
    input.setImportantForAutofill(View.IMPORTANT_FOR_AUTOFILL_NO);
    input.setSaveEnabled(false);
    input.setHint(t("输入新的 DeepSeek API Key", "Enter a new DeepSeek API key"));
    String state = switch (status.state) {
      case NOT_CONFIGURED -> t("尚未配置原生模型凭据。", "No native model credential is configured.");
      case AVAILABLE -> t("已保存原生模型凭据，不显示原文。", "A native model credential is saved and hidden.");
      default -> ConfigStore.credentialMessage(status);
    };
    var content = new LinearLayout(builder.getContext());
    content.setOrientation(LinearLayout.VERTICAL);
    int padding = Math.round(24 * activity.getResources().getDisplayMetrics().density);
    content.setPadding(padding, 0, padding, 0);
    var description = new TextView(builder.getContext());
    description.setText(state + "\n\n" + t(
            "用于 AppForge 的模型规划和模型命令。凭据经 Android Keystore 加密后保存在本机，DSH 原生启动也会读取。网页内独立配置不会自动同步到这里。保存不会发送请求；运行模型任务仍需确认发送范围。",
            "Used by AppForge model planning and commands. Android Keystore encrypts the credential on this device; native DSH startup also reads it. Web model settings are separate. Saving sends no request; model tasks still require reviewing what is sent."));
    content.addView(description);
    content.addView(input);
    var actions = new LinearLayout(builder.getContext());
    var saveButton = new Button(builder.getContext());
    saveButton.setId(R.id.appforge_model_key_save);
    saveButton.setText(t("保存", "Save"));
    actions.addView(saveButton, new LinearLayout.LayoutParams(0, -2, 1));
    Button clearButton = null;
    if (status.state != CredentialRead.State.NOT_CONFIGURED) {
      clearButton = new Button(builder.getContext());
      clearButton.setId(R.id.appforge_model_key_clear);
      clearButton.setText(t("清除", "Clear"));
      actions.addView(clearButton, new LinearLayout.LayoutParams(0, -2, 1));
    }
    content.addView(actions);
    var scroll = new ScrollView(builder.getContext());
    scroll.addView(content);
    builder.setTitle(t("DeepSeek 模型凭据", "DeepSeek model credential"))
        .setView(scroll)
        .setNegativeButton(android.R.string.cancel, null);
    var dialog = builder.create();
    dialog.getWindow().addFlags(WindowManager.LayoutParams.FLAG_SECURE);
    dialog.setOnDismissListener(ignored -> input.setText(""));
    if (clearButton != null) clearButton.setOnClickListener(ignored -> {
      dialog.dismiss();
      clear(activity, store);
    });
    saveButton.setOnClickListener(ignored -> {
      String value = input.getText().toString().trim();
      if (value.isEmpty() || value.length() > MAX_KEY_CHARS
          || value.codePoints().anyMatch(c -> Character.isWhitespace(c) || Character.isISOControl(c))) {
        input.setError(t("请输入有效的 API Key；留空请取消，原凭据不会改变。",
            "Enter a valid API key, or cancel to keep the current credential."));
        return;
      }
      dialog.dismiss();
      save(activity, store, value, t("模型凭据已保存", "Model credential saved"));
    });
    dialog.show();
    return dialog;
  }

  private static void clear(AppCompatActivity activity, Store store) {
    var dialog = new DshaDialogBuilder(activity)
        .setTitle(t("清除原生模型凭据？", "Clear the native model credential?"))
        .setMessage(t(
            "后续 AppForge 模型任务和 DSH 原生启动将需要重新配置凭据。已启动会话不自动重启；此操作不清除网页内独立的模型配置。",
            "Future AppForge model tasks and native DSH startup will need a credential again. Existing sessions are not restarted, and separate web model settings are retained."))
        .setNegativeButton(android.R.string.cancel, null)
        .setPositiveButton(t("清除", "Clear"),
            (ignored, which) -> save(activity, store, "", t("原生模型凭据已清除", "Native model credential cleared")))
        .create();
    dialog.getWindow().addFlags(WindowManager.LayoutParams.FLAG_SECURE);
    dialog.show();
  }

  private static void save(AppCompatActivity activity, Store store, String value, String title) {
    AppForgeSkillZipDialog.work(activity, () -> {
      if (!AppForgeAccess.enabled() || !store.save(value))
        throw new IOException("APPFORGE_MODEL_CREDENTIAL_SAVE_FAILED");
      return "";
    }, ignored -> AppForgeSkillZipDialog.message(activity, title,
        t("未发送模型请求。", "No model request was sent.")),
        t("模型凭据保存失败", "Model credential save failed"));
  }

  private static String t(String zh, String en) { return UiText.choose(zh, en); }
}
