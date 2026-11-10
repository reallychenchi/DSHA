package com.deepseekharness.app.ui;

import android.text.InputFilter;
import android.widget.EditText;
import android.widget.LinearLayout;
import android.widget.TextView;
import androidx.annotation.RequiresApi;
import androidx.appcompat.app.AppCompatActivity;
import com.deepseekharness.app.core.AppForgeAccess;
import com.deepseekharness.app.skills.ClawHubRegistry;
import com.deepseekharness.app.skills.SkillZipInbox;
import com.deepseekharness.app.util.UiText;
import java.io.IOException;
import java.util.List;
import java.util.concurrent.Callable;
import java.util.function.Consumer;

/** 浏览 ClawHub 的公开技能，下载后交由共同的 ZIP 审核入口。 */
@RequiresApi(30)
final class ClawHubSkillDialog {
  private final AppCompatActivity activity;
  private final ClawHubRegistry registry = new ClawHubRegistry();
  private final SkillZipInbox.Version saved;

  private ClawHubSkillDialog(AppCompatActivity activity, SkillZipInbox.Version saved) {
    this.activity = activity;
    this.saved = saved;
  }

  static void open(AppCompatActivity activity) {
    new ClawHubSkillDialog(activity, null).search();
  }

  static void otherVersions(AppCompatActivity activity, SkillZipInbox.Version saved) {
    var dialog = new ClawHubSkillDialog(activity, saved);
    dialog.work(() -> dialog.registry.detail(saved.origin()), skill -> dialog.requestVersions(skill, ""));
  }

  private void search() {
    var body = new LinearLayout(activity);
    body.setOrientation(LinearLayout.VERTICAL);
    int padding = Math.round(24 * activity.getResources().getDisplayMetrics().density);
    body.setPadding(padding, 0, padding, 0);
    var description = new TextView(activity);
    description.setText(UiText.choose("搜索词会发送给 ClawHub。", "Your search terms are sent to ClawHub."));
    body.addView(description);
    var query = new EditText(activity);
    query.setSingleLine(true);
    query.setHint(UiText.choose("技能名称或关键词", "Skill name or keyword"));
    query.setFilters(new InputFilter[] {new InputFilter.LengthFilter(128)});
    body.addView(query);
    new DshaDialogBuilder(activity).setTitle(UiText.choose("搜索 ClawHub", "Search ClawHub"))
        .setView(body).setNegativeButton(android.R.string.cancel, null)
        .setPositiveButton(UiText.choose("搜索", "Search"), (dialog, which) -> {
          String term = query.getText().toString();
          work(() -> registry.search(term), this::results);
        }).show();
  }

  private void results(List<ClawHubRegistry.Skill> results) {
    if (results.isEmpty()) {
      AppForgeSkillZipDialog.message(activity, "ClawHub", UiText.choose("没有找到技能。", "No skills found."));
      return;
    }
    new DshaDialogBuilder(activity).setTitle(UiText.choose("ClawHub 搜索结果", "ClawHub search results"))
        .setItems(results.stream().map(skill -> skill.title() + "\n" + identity(skill)).toArray(String[]::new),
            (dialog, which) -> work(() -> registry.detail(results.get(which)), this::detail))
        .setNegativeButton(android.R.string.cancel, null).show();
  }

  private void detail(ClawHubRegistry.Skill skill) {
    new DshaDialogBuilder(activity).setTitle(skill.title())
        .setMessage(identity(skill) + "\n\n" + skill.summary())
        .setNegativeButton(android.R.string.cancel, null)
        .setPositiveButton(UiText.choose("选择版本", "Select version"),
            (dialog, which) -> requestVersions(skill, "")).show();
  }

  private void requestVersions(ClawHubRegistry.Skill skill, String cursor) {
    work(() -> registry.releases(skill, cursor), page -> showVersions(skill, page));
  }

  private void showVersions(ClawHubRegistry.Skill skill, ClawHubRegistry.Releases page) {
    var dialog = new DshaDialogBuilder(activity).setTitle(UiText.choose("选择 ClawHub 版本", "Select ClawHub version"))
        .setNegativeButton(android.R.string.cancel, null);
    var releases = page.items().stream()
        .filter(release -> saved == null || !saved.origin().release().equals(release.version()))
        .collect(java.util.stream.Collectors.toList());
    if (saved != null) dialog.setTitle(UiText.choose("选择 ClawHub 其他版本", "Select another ClawHub version")
        + "\n" + identity(skill) + "@" + saved.origin().release());
    if (releases.isEmpty()) dialog.setMessage(UiText.choose("此页没有可用版本。", "No releases on this page."));
    else dialog.setItems(releases.stream().map(ClawHubRegistry.Release::version).toArray(String[]::new),
        (ignored, which) -> confirmDownload(skill, releases.get(which)));
    if (!page.nextCursor().isEmpty()) dialog.setNeutralButton(UiText.choose("下一页", "Next page"),
        (ignored, which) -> requestVersions(skill, page.nextCursor()));
    dialog.show();
  }

  private void confirmDownload(ClawHubRegistry.Skill skill, ClawHubRegistry.Release release) {
    new DshaDialogBuilder(activity).setTitle(UiText.choose("下载并审核 ZIP", "Download and review ZIP"))
        .setMessage(identity(skill) + "@" + release.version() + "\n\n" + release.changelog())
        .setNegativeButton(android.R.string.cancel, null)
        .setPositiveButton(UiText.choose("下载", "Download"), (dialog, which) ->
            work(() -> saved == null ? registry.download(skill, release) : registry.downloadOtherVersion(saved, release),
                archive -> AppForgeSkillZipDialog.review(activity, archive))).show();
  }

  private <T> void work(Callable<T> call, Consumer<T> done) {
    AppForgeSkillZipDialog.work(activity, () -> {
      if (!AppForgeAccess.allowsWorkbench()) throw new IOException("APPFORGE_RESTRICTED");
      return call.call();
    }, done);
  }

  private static String identity(ClawHubRegistry.Skill skill) {
    return skill.owner() + "/" + skill.slug();
  }
}
