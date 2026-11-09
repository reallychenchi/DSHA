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
    var context = activity.getApplicationContext();
    work(activity, () -> {
      var fs = new AndroidBackupFileSystem();
      var inbox = new SkillZipInbox(context.getNoBackupFilesDir().getCanonicalFile().toPath());
      var projection = new SkillZipProjection(fs, context.getFilesDir().getCanonicalFile(), inbox);
      var rows = new java.util.ArrayList<Row>();
      try (RuntimeTasks ignored = RuntimeTasks.begin("查看 Skill ZIP")) {
        for (var version : inbox.list(fs)) rows.add(new Row(version, projection.enabled(version)));
      }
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
              (dialog, which) -> actions(activity, rows.get(which)))
          .setNegativeButton(android.R.string.cancel, null).show();
    });
  }

  private static void actions(AppCompatActivity activity, Row row) {
    new DshaDialogBuilder(activity)
        .setTitle(row.version.name())
        .setMessage(row.label() + "\n\n" + UiText.choose(
            "启用后 Harness 可以读取此技能。验证只读取技能正文。",
            "Enabling lets Harness read this skill. Verification reads only the skill text."))
        .setNegativeButton(android.R.string.cancel, null)
        .setNeutralButton(UiText.choose("验证 Harness 加载", "Verify Harness loading"),
            (dialog, which) -> verify(activity, row))
        .setPositiveButton(row.enabled ? UiText.choose("停用 Skill", "Disable Skill")
            : UiText.choose("启用 Skill", "Enable Skill"), (dialog, which) -> toggle(activity, row))
        .show();
  }

  private static void toggle(AppCompatActivity activity, Row row) {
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
              var projection = new SkillZipProjection(new AndroidBackupFileSystem(),
                  context.getFilesDir().getCanonicalFile(), inbox);
              projection.setEnabled(row.version, !row.enabled);
              return new Row(row.version, projection.enabled(row.version));
            }
          }
        });
      }
    }, updated -> actions(activity, updated));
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
        if (output.lines().noneMatch(marker::equals)) throw new IOException("APPFORGE_SKILL_ZIP_RECEIPT");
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
            return prepared.preview.document().name;
          }, name -> message(activity, UiText.choose("Skill 已保存为停用", "Skill saved as disabled"), name));
        }).show();
  }

  static <T> void work(AppCompatActivity activity, Callable<T> action, Consumer<T> done) {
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
        message(activity, UiText.choose("Skill 操作失败", "Skill operation failed"), code);
      }
    }));
  }

  static void message(AppCompatActivity activity, String title, String text) {
    new DshaDialogBuilder(activity).setTitle(title).setMessage(text)
        .setPositiveButton(android.R.string.ok, null).show();
  }
}
