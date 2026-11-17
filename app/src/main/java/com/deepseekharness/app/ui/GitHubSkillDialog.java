package com.deepseekharness.app.ui;

import android.text.InputFilter;
import android.text.InputType;
import android.widget.EditText;
import android.widget.LinearLayout;
import android.widget.ScrollView;
import android.widget.TextView;
import androidx.annotation.RequiresApi;
import androidx.appcompat.app.AppCompatActivity;
import com.deepseekharness.app.skills.GitHubSkillImport;
import com.deepseekharness.app.util.UiText;

/** 公共 GitHub 仓库入口。下载结果进入统一 ZIP 审核。 */
@RequiresApi(30)
final class GitHubSkillDialog {
  private GitHubSkillDialog() {}

  static void open(AppCompatActivity activity) {
    var form = new LinearLayout(activity);
    form.setOrientation(LinearLayout.VERTICAL);
    int padding = Math.round(24 * activity.getResources().getDisplayMetrics().density);
    form.setPadding(padding, 0, padding, 0);
    var instructions = new TextView(activity);
    instructions.setText(UiText.choose(
        "可直接粘贴固定提交的 Skill 目录链接，下面两项留空。也可填仓库地址并指定分支和目录。",
        "Paste a Skill folder link pinned to a commit and leave the other fields blank, or enter the repository and folder separately."));
    form.addView(instructions);
    var url = field(activity, form, UiText.choose("GitHub 仓库或固定提交目录链接",
        "GitHub repository or pinned folder URL"), 5000);
    var ref = field(activity, form,
        UiText.choose("分支、标签或提交 SHA（默认 HEAD）", "Branch, refs/tags/tag or commit SHA (default HEAD)"), 240);
    var directory = field(activity, form,
        UiText.choose("Skill 目录，根目录填写 .", "Skill directory, or . for repository root"), 512);
    var scroll = new ScrollView(activity);
    scroll.addView(form);
    new DshaDialogBuilder(activity)
        .setTitle(UiText.choose("从 GitHub 导入 Skill", "Import Skill from GitHub"))
        .setView(scroll).setNegativeButton(android.R.string.cancel, null)
        .setPositiveButton(UiText.choose("获取并审核", "Fetch and review"), (dialog, which) -> {
          String repository = url.getText().toString();
          String revision = ref.getText().toString();
          String folder = directory.getText().toString();
          var context = activity.getApplicationContext();
          AppForgeSkillZipDialog.work(activity,
              () -> GitHubSkillImport.download(context, repository, revision, folder),
              prepared -> AppForgeSkillZipDialog.review(activity, prepared));
        }).show();
  }

  private static EditText field(AppCompatActivity activity, LinearLayout form, String hint, int limit) {
    var field = new EditText(activity);
    field.setSingleLine(true);
    field.setInputType(InputType.TYPE_CLASS_TEXT | InputType.TYPE_TEXT_VARIATION_URI
        | InputType.TYPE_TEXT_FLAG_NO_SUGGESTIONS);
    field.setHint(hint);
    field.setFilters(new InputFilter[] {new InputFilter.LengthFilter(limit)});
    form.addView(field);
    return field;
  }
}
