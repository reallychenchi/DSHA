package com.deepseekharness.app.ui;

import android.net.Uri;
import android.widget.ScrollView;
import android.widget.TextView;
import androidx.annotation.RequiresApi;
import androidx.appcompat.app.AppCompatActivity;
import com.deepseekharness.app.backup.BackupControl;
import com.deepseekharness.app.backup.DocumentStreams;
import com.deepseekharness.app.core.AppForgeAccess;
import com.deepseekharness.app.core.DiagnosticLog;
import com.deepseekharness.app.skills.SkillZip;
import com.deepseekharness.app.skills.SkillZipInbox;
import com.deepseekharness.app.util.UiText;
import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.util.concurrent.Callable;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.CompletionException;
import java.util.function.Consumer;

/** 本地 Skill ZIP 的预检与人工确认。 */
@RequiresApi(30)
final class AppForgeSkillZipDialog {
  private AppForgeSkillZipDialog() {}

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

  private static void review(AppCompatActivity activity, SkillZipInbox.Prepared prepared) {
    var preview = prepared.preview;
    var text = new TextView(activity);
    int padding = Math.round(24 * activity.getResources().getDisplayMetrics().density);
    text.setPadding(padding, 0, padding, 0);
    text.setTextIsSelectable(true);
    text.setText(preview.document().name + "\n" + preview.document().description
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

  private static <T> void work(AppCompatActivity activity, Callable<T> action, Consumer<T> done) {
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
        String code = error.getCause() == null ? null : error.getCause().getMessage();
        if (code == null || !code.matches("(?:SKILL|APPFORGE)_[A-Z_]+")) code = "SKILL_ZIP_IO";
        DiagnosticLog.record(activity, code, "Skill ZIP");
        message(activity, UiText.choose("Skill ZIP 导入失败", "Skill ZIP import failed"), code);
      }
    }));
  }

  private static void message(AppCompatActivity activity, String title, String text) {
    new DshaDialogBuilder(activity).setTitle(title).setMessage(text)
        .setPositiveButton(android.R.string.ok, null).show();
  }
}
