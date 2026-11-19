package com.deepseekharness.app.ui;

import android.content.Context;
import android.content.Intent;
import android.net.Uri;
import android.os.Bundle;
import android.provider.DocumentsContract;
import android.text.InputFilter;
import android.text.InputType;
import android.view.View;
import android.view.inputmethod.EditorInfo;
import android.widget.Button;
import android.widget.EditText;
import android.widget.LinearLayout;
import android.widget.ScrollView;
import android.widget.TextView;
import androidx.activity.result.contract.ActivityResultContracts;
import androidx.annotation.RequiresApi;
import androidx.appcompat.app.AppCompatActivity;
import com.deepseekharness.app.appforge.AppForgeHarnessJob.Change;
import com.deepseekharness.app.appforge.AppForgeSkillComposer;
import com.deepseekharness.app.backup.BackupControl;
import com.deepseekharness.app.backup.DocumentStreams;
import com.deepseekharness.app.core.AppForgeAccess;
import com.deepseekharness.app.util.AppForgeFixturePatch;
import com.deepseekharness.app.util.UiText;
import java.io.IOException;
import java.util.Arrays;
import java.util.UUID;

/** 展示本机草稿，只有选定导出范围并确认后才通过系统保存。 */
@RequiresApi(30)
public final class AppForgeDraftActivity extends AppCompatActivity {
  private record Pending(UUID task, AppForgeSkillComposer.Format format, String sha) {}
  private Pending pending;
  private LinearLayout body;
  private boolean savingEdits;
  private AppForgeDraftModelDialog modelDraft;

  private final androidx.activity.result.ActivityResultLauncher<String> exporter =
      registerForActivityResult(new ActivityResultContracts.CreateDocument("application/zip"), uri -> {
        Pending approved = pending;
        pending = null;
        if (uri != null && approved != null) export(uri, approved);
      });

  static void open(Context context, UUID task) {
    var intent = new Intent(context, AppForgeDraftActivity.class);
    if (task != null) intent.putExtra("task", task.toString());
    context.startActivity(intent);
  }

  @Override
  protected void onCreate(Bundle state) {
    super.onCreate(state);
    if (!AppForgeAccess.enabled() || android.os.Build.VERSION.SDK_INT < 30) {
      finish();
      return;
    }
    modelDraft = new AppForgeDraftModelDialog(this, this::showDraft, value -> savingEdits = value,
        () -> !savingEdits && pending == null);
    if (state != null && state.getString("export-task") != null) {
      pending = new Pending(UUID.fromString(state.getString("export-task")),
          AppForgeSkillComposer.Format.valueOf(state.getString("export-format")), state.getString("export-sha"));
    }
    body = new LinearLayout(this);
    body.setOrientation(LinearLayout.VERTICAL);
    int padding = Math.round(24 * getResources().getDisplayMetrics().density);
    body.setPadding(padding, padding, padding, padding);
    var scroll = new ScrollView(this);
    scroll.addView(body);
    setContentView(scroll);
    String id = state == null ? getIntent().getStringExtra("task") : state.getString("task");
    if (id == null) selectTask();
    else openDraft(UUID.fromString(id));
  }

  @Override
  protected void onPause() {
    if (modelDraft != null) modelDraft.cancel();
    super.onPause();
  }

  @Override
  public void onTopResumedActivityChanged(boolean top) {
    super.onTopResumedActivityChanged(top);
    if (!top && modelDraft != null) modelDraft.cancel();
  }

  @Override
  protected void onDestroy() {
    if (modelDraft != null) modelDraft.cancel();
    super.onDestroy();
  }

  @Override
  protected void onSaveInstanceState(Bundle state) {
    super.onSaveInstanceState(state);
    state.putString("task", getIntent().getStringExtra("task"));
    if (pending == null) return;
    state.putString("export-task", pending.task.toString());
    state.putString("export-format", pending.format.name());
    state.putString("export-sha", pending.sha);
  }

  private void selectTask() {
    header(t("选择已签名任务", "Select signed task"));
    AppForgeSkillZipDialog.work(this, () -> new AppForgeSkillComposer(this).completedTasks(), tasks -> {
      if (tasks.isEmpty()) text(t("暂无包含审批记录的已签名任务。", "No signed tasks with approval records."));
      for (UUID task : tasks) button(task.toString(), () -> openDraft(task));
    });
  }

  private void openDraft(UUID task) {
    getIntent().putExtra("task", task.toString());
    header(t("Skill / Recipe 草稿", "Skill / Recipe draft"));
    AppForgeSkillZipDialog.work(this, () -> new AppForgeSkillComposer(this).compose(task),
        draft -> showDraft(task, draft));
  }

  private void showDraft(UUID task, AppForgeSkillComposer.Draft draft) {
    header(t("Skill / Recipe 草稿", "Skill / Recipe draft"));
    text(validationSummary(draft));
    if (draft.edits().fromModel()) text(t("补充说明由 DeepSeek 提炼并经确认保存。手工编辑后会标为用户说明。",
        "Additional notes were drafted with DeepSeek and saved after confirmation. Manual edits become user notes."));
    for (var file : draft.files(AppForgeSkillComposer.Format.COMBINED).entrySet())
      button(file.getKey(), () -> preview(this, file.getKey(), file.getValue(), null));
    button(t("编辑草稿", "Edit draft"), () -> editDraft(task, draft));
    modelDraft.addButton(body, task);
    button(t("选择 ZIP 导出范围", "Choose ZIP export contents"), () -> selectFormat(task, draft));
    button(t("ClawHub 发布预检", "ClawHub publish dry run"), () -> AppForgePublishDialog.open(this, draft));
  }

  private void editDraft(UUID task, AppForgeSkillComposer.Draft draft) {
    if (pending != null) return;
    var form = new LinearLayout(this);
    form.setOrientation(LinearLayout.VERTICAL);
    int padding = Math.round(24 * getResources().getDisplayMetrics().density);
    form.setPadding(padding, 0, padding, 0);
    var title = new EditText(this);
    title.setSingleLine(true);
    title.setHint(t("Recipe 标题（留空用默认标题）", "Recipe title (blank uses default)"));
    title.setInputType(InputType.TYPE_CLASS_TEXT | InputType.TYPE_TEXT_FLAG_NO_SUGGESTIONS);
    title.setFilters(new InputFilter[] {new InputFilter.LengthFilter(AppForgeSkillComposer.MAX_RECIPE_TITLE)});
    title.setText(draft.edits().recipeTitle());
    var notes = new EditText(this);
    notes.setHint(t("Skill 补充说明", "Additional Skill notes"));
    notes.setInputType(InputType.TYPE_CLASS_TEXT | InputType.TYPE_TEXT_FLAG_MULTI_LINE
        | InputType.TYPE_TEXT_FLAG_NO_SUGGESTIONS);
    notes.setMinLines(3);
    notes.setMaxLines(6);
    notes.setFilters(new InputFilter[] {new InputFilter.LengthFilter(AppForgeSkillComposer.MAX_NOTES_BYTES)});
    notes.setText(draft.edits().notes());
    for (var field : new EditText[] {title, notes}) {
      field.setSaveEnabled(false);
      field.setImportantForAutofill(View.IMPORTANT_FOR_AUTOFILL_NO_EXCLUDE_DESCENDANTS);
      field.setImeOptions(EditorInfo.IME_FLAG_NO_PERSONALIZED_LEARNING);
      form.addView(field);
    }
    var scroll = new ScrollView(this);
    scroll.addView(form);
    new DshaDialogBuilder(this).setTitle(t("编辑草稿", "Edit draft"))
        .setView(scroll).setNegativeButton(android.R.string.cancel, null)
        .setPositiveButton(t("保存编辑", "Save edits"), (dialog, which) -> {
          var value = new AppForgeSkillComposer.Edits(notes.getText().toString(), title.getText().toString());
          savingEdits = true;
          AppForgeSkillZipDialog.work(this, () -> {
            try {
              return new AppForgeSkillComposer(this).saveEdits(task, draft.edits(), value);
            } finally {
              runOnUiThread(() -> savingEdits = false);
            }
          }, changed -> showDraft(task, changed));
        }).show();
  }

  private String validationSummary(AppForgeSkillComposer.Draft draft) {
    var observation = draft.manualObservation();
    if (observation == null)
      return t("签名校验通过。运行效果待单独验证。", "Signature verified. Runtime effect requires separate verification.");
    return switch (observation) {
      case START_FAILED -> t("签名校验通过。人工记录：无法启动。",
          "Signature verified. Manual observation: the app could not open.");
      case STARTED -> t("签名校验通过。人工确认已启动，目标效果未测试。",
          "Signature verified. Launch manually confirmed. Target effect not tested.");
      case EFFECT_PASSED -> draft.structured()
          ? t("签名校验通过。已确认应用启动和修改效果符合批准的计划。",
              "Signature verified. Launch and the changes were confirmed against the approved plan.")
          : draft.change() == Change.LABEL
          ? t("签名校验通过。人工确认应用已启动，桌面名称已修改。",
              "Signature verified. Launch and the new launcher label were manually confirmed.")
          : t("签名校验通过。人工确认正文正常，广告横幅消失。",
              "Signature verified. The article and banner removal were manually confirmed.");
      case EFFECT_FAILED -> t("签名校验通过。人工确认已启动，目标效果未达预期。",
          "Signature verified. Launch manually confirmed. Target effect was not observed.");
    };
  }

  static void preview(AppCompatActivity activity, String name, String content, Runnable onDone) {
    var text = new TextView(activity);
    int padding = Math.round(24 * activity.getResources().getDisplayMetrics().density);
    text.setPadding(padding, 0, padding, 0);
    text.setTextIsSelectable(true);
    text.setText(content);
    var scroll = new ScrollView(activity);
    scroll.addView(text);
    new DshaDialogBuilder(activity).setTitle(name).setView(scroll)
        .setPositiveButton(android.R.string.ok, (dialog, which) -> {
          if (onDone != null) onDone.run();
        }).show();
  }

  private void selectFormat(UUID task, AppForgeSkillComposer.Draft draft) {
    if (pending != null) return;
    var formats = AppForgeSkillComposer.Format.values();
    new DshaDialogBuilder(this).setTitle(t("导出内容", "Export contents"))
        .setItems(new String[] {t("仅 Skill", "Skill only"), t("仅 Recipe", "Recipe only"),
            t("Skill 和 Recipe", "Skill and Recipe")},
            (dialog, index) -> confirm(task, draft, formats[index]))
        .setNegativeButton(android.R.string.cancel, null).show();
  }

  private void confirm(UUID task, AppForgeSkillComposer.Draft draft, AppForgeSkillComposer.Format format) {
    AppForgeSkillZipDialog.work(this, () -> AppForgeFixturePatch.digest(draft.zip(format)), sha ->
        new DshaDialogBuilder(this).setTitle(t("审核本地导出", "Review local export"))
            .setMessage(String.join("\n", draft.files(format).keySet()) + "\n\nSHA-256 " + sha + "\n\n"
                + t("敏感信息检查通过。保存位置由系统选择器确定。", "Sensitive data scan passed. Choose the destination in Android."))
            .setNegativeButton(android.R.string.cancel, null)
            .setPositiveButton(t("确认导出", "Confirm export"), (dialog, which) -> {
              if (pending != null) return;
              pending = new Pending(task, format, sha);
              exporter.launch("AppForge-" + format.name().toLowerCase(java.util.Locale.ROOT) + ".zip");
            }).show());
  }

  private void export(Uri uri, Pending approved) {
    var context = getApplicationContext();
    AppForgeSkillZipDialog.work(this, () -> {
      var resolver = context.getContentResolver();
      var control = new BackupControl(null);
      try {
        byte[] bytes = new AppForgeSkillComposer(context).compose(approved.task).zip(approved.format);
        if (!approved.sha.equals(AppForgeFixturePatch.digest(bytes)))
          throw new IOException("APPFORGE_DRAFT_CHANGED");
        try (var output = DocumentStreams.output(resolver, uri, control)) {
          output.write(bytes);
        }
        try (var input = DocumentStreams.input(resolver, uri, control)) {
          var readback = new byte[bytes.length];
          int count = 0;
          while (count < readback.length) {
            int read = input.read(readback, count, readback.length - count);
            if (read < 0) break;
            count += read;
          }
          if (count != bytes.length || input.read() != -1 || !Arrays.equals(bytes, readback))
            throw new IOException("APPFORGE_DRAFT_EXPORT_MISMATCH");
        }
      } catch (Exception failure) {
        try {
          DocumentsContract.deleteDocument(resolver, uri);
        } catch (Exception cleanup) {
          failure.addSuppressed(cleanup);
        }
        throw failure;
      }
      return approved.sha;
    }, sha -> AppForgeSkillZipDialog.message(this, t("草稿已导出", "Draft exported"), "SHA-256 " + sha));
  }

  private void header(String title) {
    body.removeAllViews();
    button(t("返回", "Back"), this::finish);
    var view = text(title);
    view.setTextSize(22);
  }

  private TextView text(String label) {
    var view = new TextView(this);
    view.setText(label);
    body.addView(view);
    return view;
  }

  private void button(String label, Runnable click) {
    var button = new Button(this);
    button.setAllCaps(false);
    button.setText(label);
    button.setOnClickListener(v -> {
      if (!savingEdits) click.run();
    });
    body.addView(button);
  }

  private static String t(String chinese, String english) {
    return UiText.choose(chinese, english);
  }
}
