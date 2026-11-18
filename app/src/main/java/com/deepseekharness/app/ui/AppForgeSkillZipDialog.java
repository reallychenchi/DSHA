package com.deepseekharness.app.ui;

import android.net.Uri;
import android.widget.ScrollView;
import android.widget.TextView;
import androidx.annotation.RequiresApi;
import androidx.appcompat.app.AppCompatActivity;
import com.deepseekharness.app.backup.AndroidBackupFileSystem;
import com.deepseekharness.app.backup.BackupControl;
import com.deepseekharness.app.backup.DocumentStreams;
import com.deepseekharness.app.core.AppForgeAccess;
import com.deepseekharness.app.core.DiagnosticLog;
import com.deepseekharness.app.core.HarnessController;
import com.deepseekharness.app.core.MaintenanceCoordinator;
import com.deepseekharness.app.core.RuntimeTasks;
import com.deepseekharness.app.skills.SkillZip;
import com.deepseekharness.app.skills.SkillZipInbox;
import com.deepseekharness.app.skills.SkillZipProjection;
import com.deepseekharness.app.util.EnvironmentTaskGate;
import com.deepseekharness.app.util.GuestCommandOutcome;
import com.deepseekharness.app.util.ShellQuote;
import com.deepseekharness.app.util.UiText;
import com.deepseekharness.app.util.AppForgeText;
import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.util.concurrent.Callable;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.CompletionException;
import java.util.function.Consumer;

/** 本地 Skill ZIP 的预检与人工确认。 */
@RequiresApi(30)
final class AppForgeSkillZipDialog {
  private AppForgeSkillZipDialog() {}

  private record Row(SkillZipInbox.Version version, boolean enabled) {
    String label() {
      return version.name() + "\n" + version.origin().label() + " · "
          + (enabled ? UiText.choose("已启用", "Enabled") : UiText.choose("已停用", "Disabled"))
          + "\nSHA-256 " + version.sha();
    }
  }

  static void manage(AppCompatActivity activity) {
    versions(activity, (inbox, fs, projection) -> {
      var rows = new java.util.ArrayList<Row>();
      for (var version : inbox.list(fs)) rows.add(new Row(version, projection.enabled(version)));
      return rows;
    }, rows -> {
      if (rows.isEmpty()) {
        message(activity, UiText.choose("Skill ZIP 版本", "Skill ZIP versions"),
            UiText.choose("暂无已保存的 ZIP。", "No saved ZIP archives."));
        return;
      }
      new DshaDialogBuilder(activity)
          .setTitle(UiText.choose("Skill ZIP 版本", "Skill ZIP versions"))
          .setItems(rows.stream().map(Row::label).toArray(String[]::new),
              (dialog, which) -> {
                Row selected = rows.get(which);
                Row current = rows.stream().filter(row -> row.enabled && !row.equals(selected)
                    && row.version.name().equals(selected.version.name())).findFirst().orElse(null);
                actions(activity, selected, current);
              })
          .setNegativeButton(android.R.string.cancel, null).show();
    });
  }

  private static void actions(AppCompatActivity activity, Row row, Row current) {
    String description = row.label() + "\n\n" + UiText.choose(
        "启用后 Harness 可以读取此技能。验证只读取技能正文。",
        "Enabling lets Harness read this skill. Verification reads only the skill text.");
    var builder = new DshaDialogBuilder(activity)
        .setTitle(row.version.name())
        .setNegativeButton(row.enabled ? UiText.choose("取消", "Cancel") : UiText.choose("卸载版本", "Uninstall version"),
            (dialog, which) -> {
              if (!row.enabled) confirmUninstall(activity, row.version);
            })
        .setNeutralButton(UiText.choose("验证 Harness 加载", "Verify Harness loading"),
            (dialog, which) -> verify(activity, row))
        .setPositiveButton(row.enabled ? UiText.choose("停用 Skill", "Disable Skill")
            : current == null ? UiText.choose("启用 Skill", "Enable Skill")
                : UiText.choose("审查版本切换", "Review version switch"), (dialog, which) -> {
                  if (current == null) toggle(activity, row);
                  else reviewSwitch(activity, current.version, row.version);
                });
    if (!"clawhub".equals(row.version.origin().source())) {
      builder.setMessage(description).show();
      return;
    }
    var body = new android.widget.LinearLayout(activity);
    body.setOrientation(android.widget.LinearLayout.VERTICAL);
    int padding = Math.round(24 * activity.getResources().getDisplayMetrics().density);
    body.setPadding(padding, 0, padding, 0);
    var details = new TextView(activity);
    details.setText(description);
    body.addView(details);
    var versions = new android.widget.Button(activity);
    versions.setText(UiText.choose("查看 ClawHub 其他版本", "Browse ClawHub versions"));
    body.addView(versions);
    var scroll = new ScrollView(activity);
    scroll.addView(body);
    var shown = builder.setView(scroll).show();
    versions.setOnClickListener(view -> {
      shown.dismiss();
      ClawHubSkillDialog.otherVersions(activity, row.version);
    });
  }

  private static void toggle(AppCompatActivity activity, Row row) {
    versions(activity, (inbox, fs, projection) -> {
      boolean changed = projection.setEnabled(row.version, !row.enabled);
      boolean enabled = projection.enabled(row.version);
      if (changed) audit(activity, enabled ? "SKILL_ZIP_ENABLED" : "SKILL_ZIP_DISABLED");
      return new Row(row.version, enabled);
    }, updated -> actions(activity, updated, null));
  }

  private static void reviewSwitch(AppCompatActivity activity, SkillZipInbox.Version current,
      SkillZipInbox.Version candidate) {
    versions(activity, (inbox, fs, projection) -> projection.review(current, candidate), diff -> {
      var text = new StringBuilder()
          .append(UiText.choose("当前版本", "Current version")).append("\n")
          .append(current.origin().label()).append("\nSHA-256 ").append(current.sha()).append("\n\n")
          .append(UiText.choose("拟启用版本", "Selected version")).append("\n")
          .append(candidate.origin().label()).append("\nSHA-256 ").append(candidate.sha());
      section(text, UiText.choose("新增文件", "Added files"), diff.added());
      section(text, UiText.choose("删除文件", "Removed files"), diff.removed());
      section(text, UiText.choose("变更文件", "Changed files"), diff.changed());
      section(text, UiText.choose("新增脚本或可执行文件", "New scripts or executables"), diff.executable());
      section(text, UiText.choose("已修改的脚本或可执行文件", "Modified scripts or executables"), diff.changedExecutable());
      section(text, UiText.choose("已移除的脚本或可执行文件", "Removed scripts or executables"), diff.removedExecutable());
      if (!diff.declarations().isEmpty()) {
        text.append("\n\n").append(UiText.choose("权限、依赖及调用声明变化", "Permission, dependency and invocation changes"));
        for (var item : diff.declarations()) {
          text.append("\n").append(item.name()).append("\n− ").append(item.before())
              .append("\n+ ").append(item.after());
        }
      }
      text.append("\n\n").append(UiText.choose("当前版本将保留，可用同一流程回退。",
          "The current version is kept for rollback through this same flow."));
      var body = new TextView(activity);
      int padding = Math.round(24 * activity.getResources().getDisplayMetrics().density);
      body.setPadding(padding, 0, padding, 0);
      body.setTextIsSelectable(true);
      body.setText(text);
      var scroll = new ScrollView(activity);
      scroll.addView(body);
      new DshaDialogBuilder(activity).setTitle(UiText.choose("审核 Skill 版本切换", "Review Skill version switch"))
          .setView(scroll).setNegativeButton(android.R.string.cancel, null)
          .setPositiveButton(UiText.choose("确认切换", "Confirm switch"), (dialog, which) ->
              versions(activity, (inbox, fs, projection) -> {
                projection.switchVersion(current, candidate);
                boolean enabled = projection.enabled(candidate);
                if (enabled) audit(activity, "SKILL_ZIP_VERSION_SWITCHED");
                return new Row(candidate, enabled);
              }, row -> actions(activity, row, null))).show();
    });
  }

  private static void section(StringBuilder text, String title, java.util.List<String> items) {
    if (!items.isEmpty()) text.append("\n\n").append(title).append("\n").append(String.join("\n", items));
  }

  private static void confirmUninstall(AppCompatActivity activity, SkillZipInbox.Version version) {
    new DshaDialogBuilder(activity).setTitle(UiText.choose("卸载停用版本？", "Uninstall disabled version?"))
        .setMessage(version.name() + "\n" + version.origin().label() + "\nSHA-256 " + version.sha())
        .setNegativeButton(android.R.string.cancel, null)
        .setPositiveButton(UiText.choose("确认卸载", "Confirm uninstall"), (dialog, which) ->
            versions(activity, (inbox, fs, projection) -> {
              projection.uninstall(version);
              audit(activity, "SKILL_ZIP_UNINSTALLED");
              return version.name();
            }, name -> message(activity, UiText.choose("版本已卸载", "Version uninstalled"), name)))
        .show();
  }

  private interface VersionAction<T> {
    T run(SkillZipInbox inbox, AndroidBackupFileSystem fs, SkillZipProjection projection) throws Exception;
  }

  private static <T> void versions(AppCompatActivity activity, VersionAction<T> action, Consumer<T> done) {
    var context = activity.getApplicationContext();
    work(activity, () -> {
      var lease = EnvironmentTaskGate.tryAcquire("切换 Skill ZIP");
      if (lease == null) throw new IOException("SKILL_BUSY");
      try (lease) {
        return lease.run(() -> {
          synchronized (MaintenanceCoordinator.archiveLock()) {
            if (!AppForgeAccess.allowsWorkbench() || MaintenanceCoordinator.pending(context.getFilesDir()))
              throw new IOException("SKILL_BUSY");
            try (RuntimeTasks ignored = RuntimeTasks.begin("切换 Skill ZIP")) {
              var inbox = new SkillZipInbox(context.getNoBackupFilesDir().getCanonicalFile().toPath());
              var fs = new AndroidBackupFileSystem();
              var projection = new SkillZipProjection(fs, context.getFilesDir().getCanonicalFile(), inbox);
              projection.recoverSwitches();
              return action.run(inbox, fs, projection);
            }
          }
        });
      }
    }, done);
  }

  private static void verify(AppCompatActivity activity, Row row) {
    var context = activity.getApplicationContext();
    work(activity, () -> {
      if (!AppForgeAccess.allowsWorkbench()) throw new IOException("APPFORGE_RESTRICTED");
      try (RuntimeTasks ignored = RuntimeTasks.begin("验证 Skill ZIP");
           var input = context.getAssets().open("appforge-skill-zip-probe.mjs");
           var reader = new java.io.BufferedReader(new java.io.InputStreamReader(input, StandardCharsets.UTF_8))) {
        String script = reader.lines().collect(java.util.stream.Collectors.joining("\n"));
        String marker = row.enabled ? "APPFORGE_SKILL_ZIP_LOADED" : "APPFORGE_SKILL_ZIP_ABSENT";
        String command = "node --input-type=module -e " + ShellQuote.arg(script) + " -- "
            + ShellQuote.arg(row.version.name()) + " " + ShellQuote.arg(row.version.sha()) + " "
            + (row.enabled ? "enabled" : "disabled");
        var result = HarnessController.get(context).proot().execAndReadWithProotResult(command, 15_000);
        String output = GuestCommandOutcome.requireCompleted(result, "APPFORGE_SKILL_ZIP");
        if (AppForgeText.lines(output).noneMatch(marker::equals)) throw new IOException("APPFORGE_SKILL_ZIP_RECEIPT");
        audit(activity, marker);
        return marker;
      }
    }, marker -> message(activity, UiText.choose("Harness 验证结果", "Harness verification"), marker));
  }

  static void inspect(AppCompatActivity activity, Uri uri) {
    if (uri == null || !"content".equals(uri.getScheme()) || !AppForgeAccess.allowsWorkbench())
      return;
    var context = activity.getApplicationContext();
    work(activity, () -> {
      var control = new BackupControl(null);
      try (var input = DocumentStreams.input(context.getContentResolver(), uri, control);
           var bytes = new ByteArrayOutputStream()) {
        byte[] buffer = new byte[8192];
        for (int count; (count = input.read(buffer)) != -1; ) {
          if (count > SkillZip.MAX_ARCHIVE_BYTES - bytes.size())
            throw new IOException("SKILL_ZIP_SIZE");
          bytes.write(buffer, 0, count);
        }
        return SkillZipInbox.prepare(bytes.toByteArray());
      }
    }, prepared -> review(activity, prepared));
  }

  static void review(AppCompatActivity activity, SkillZipInbox.Prepared prepared) {
    var preview = prepared.preview;
    var text = new TextView(activity);
    int padding = Math.round(24 * activity.getResources().getDisplayMetrics().density);
    text.setPadding(padding, 0, padding, 0);
    text.setTextIsSelectable(true);
    text.setText(preview.document().name + "\n" + preview.document().description
        + "\n" + prepared.origin.label()
        + "\nSHA-256 " + prepared.sha + "\n\n" + String.join("\n", preview.files())
        + (preview.codeFiles().isEmpty() ? "" : "\n\n"
            + UiText.choose("含脚本或可执行文件", "Contains scripts or executables")
            + "\n" + String.join("\n", preview.codeFiles()))
        + (preview.declaresTools() ? "\n\n"
            + UiText.choose("含兼容性、工具或其他元数据声明，请审查 SKILL.md。",
                "Review compatibility, tools, or other declarations in SKILL.md.") : "")
        + "\n\n" + UiText.choose("确认后保存为停用状态。", "The archive will be saved disabled.")
        + "\n\n" + preview.document().text);
    var scroll = new ScrollView(activity);
    scroll.addView(text);
    new DshaDialogBuilder(activity)
        .setTitle(UiText.choose("审核 Skill ZIP", "Review Skill ZIP"))
        .setView(scroll)
        .setNegativeButton(android.R.string.cancel, null)
        .setPositiveButton(UiText.choose("保存待启用", "Save as disabled"), (dialog, which) -> {
          var context = activity.getApplicationContext();
          work(activity, () -> {
            if (!AppForgeAccess.allowsWorkbench()) throw new IOException("APPFORGE_RESTRICTED");
            new SkillZipInbox(context.getNoBackupFilesDir().toPath()).retain(prepared);
            audit(activity, "SKILL_ZIP_RETAINED");
            return prepared.preview.document().name;
          }, name -> message(activity, UiText.choose("Skill 已保存为停用", "Skill saved as disabled"), name));
        }).show();
  }

  private static void audit(AppCompatActivity activity, String code) {
    DiagnosticLog.record(activity.getApplicationContext(), code, "");
  }

  static <T> void work(AppCompatActivity activity, Callable<T> action, Consumer<T> done) {
    work(activity, action, done, UiText.choose("Skill 操作失败", "Skill operation failed"));
  }

  static <T> void work(AppCompatActivity activity, Callable<T> action, Consumer<T> done,
      String errorTitle) {
    CompletableFuture.supplyAsync(() -> {
      try {
        return action.call();
      } catch (Exception failure) {
        throw new CompletionException(failure);
      }
    }).whenComplete((value, error) -> activity.runOnUiThread(() -> {
      if (activity.isFinishing() || activity.isDestroyed()) return;
      if (error == null) {
        done.accept(value);
      } else {
        Throwable cause = error.getCause();
        String detail = cause == null ? null : cause.getMessage();
        String code = detail != null && detail.matches("(?:SKILL|APPFORGE)_[A-Z_]+")
            ? detail : "SKILL_ZIP_IO";
        DiagnosticLog.record(activity, code,
            detail != null && detail.matches("[A-Z_0-9]{1,80}") ? detail : "Skill ZIP");
        message(activity, errorTitle, code);
      }
    }));
  }

  static void message(AppCompatActivity activity, String title, String text) {
    new DshaDialogBuilder(activity).setTitle(title).setMessage(text)
        .setPositiveButton(android.R.string.ok, null).show();
  }
}
