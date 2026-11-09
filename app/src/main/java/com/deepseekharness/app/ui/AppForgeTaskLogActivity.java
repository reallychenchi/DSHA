package com.deepseekharness.app.ui;

import android.content.Intent;
import android.net.Uri;
import android.os.Bundle;
import android.widget.Button;
import android.widget.LinearLayout;
import android.widget.ScrollView;
import android.widget.TextView;
import androidx.activity.result.contract.ActivityResultContracts;
import androidx.annotation.RequiresApi;
import androidx.appcompat.app.AppCompatActivity;
import com.deepseekharness.app.appforge.AppForgeTaskLog;
import com.deepseekharness.app.backup.BackupControl;
import com.deepseekharness.app.backup.DocumentStreams;
import com.deepseekharness.app.core.AppForgeAccess;
import com.deepseekharness.app.util.UiText;
import java.io.IOException;
import java.util.Arrays;
import java.util.UUID;

/** 导出前绑定当前任务报告摘要，写入后从系统文档提供者读回复核。 */
@RequiresApi(30)
public final class AppForgeTaskLogActivity extends AppCompatActivity {
  private static final String TASK = "task";
  private static final String APPROVED_SHA = "approved-sha";
  private UUID task;
  private String approved;
  private Button exportButton;
  private TextView details;

  private final androidx.activity.result.ActivityResultLauncher<String> exporter =
      registerForActivityResult(new ActivityResultContracts.CreateDocument("application/json"), uri -> {
        String expected = approved;
        approved = null;
        if (uri != null && expected != null) export(uri, expected);
        else if (exportButton != null) exportButton.setEnabled(true);
      });

  static void open(AppCompatActivity activity, UUID task) {
    activity.startActivity(new Intent(activity, AppForgeTaskLogActivity.class).putExtra(TASK, task.toString()));
  }

  @Override protected void onCreate(Bundle saved) {
    super.onCreate(saved);
    if (!AppForgeAccess.enabled() || android.os.Build.VERSION.SDK_INT < 30) {
      finish();
      return;
    }
    String id = getIntent().getStringExtra(TASK);
    if (id == null || !id.matches("[a-f0-9]{8}(?:-[a-f0-9]{4}){3}-[a-f0-9]{12}")) {
      finish();
      return;
    }
    task = UUID.fromString(id);
    approved = saved == null ? null : saved.getString(APPROVED_SHA);
    var body = new LinearLayout(this);
    body.setOrientation(LinearLayout.VERTICAL);
    int pad = Math.round(24 * getResources().getDisplayMetrics().density);
    body.setPadding(pad, pad, pad, pad);
    var scroll = new ScrollView(this);
    scroll.addView(body);
    setContentView(scroll);
    details = new TextView(this);
    details.setTextIsSelectable(true);
    details.setText(UiText.choose("任务日志 · 默认脱敏", "Task log · Redacted by default") + "\n" + task);
    body.addView(details);
    exportButton = new Button(this);
    exportButton.setText(UiText.choose("审核并保存 JSON", "Review and save JSON"));
    exportButton.setEnabled(approved == null);
    exportButton.setOnClickListener(view -> review());
    body.addView(exportButton);
  }

  @Override protected void onSaveInstanceState(Bundle state) {
    super.onSaveInstanceState(state);
    if (approved != null) state.putString(APPROVED_SHA, approved);
  }

  private void review() {
    var context = getApplicationContext();
    UUID selected = task;
    AppForgeSkillZipDialog.work(this, () -> new AppForgeTaskLog(context).read(selected), report ->
        new DshaDialogBuilder(this)
            .setTitle(UiText.choose("审核脱敏任务日志", "Review redacted task log"))
            .setMessage(task + "\n" + report.phase() + "\n"
                + UiText.choose("阶段记录数 ", "Stage records ") + report.stages() + "\n"
                + UiText.choose("安装回执数 ", "Installation receipts ") + report.attempts()
                + "\nSHA-256 " + report.sha())
            .setNegativeButton(android.R.string.cancel, null)
            .setPositiveButton(UiText.choose("确认导出", "Confirm export"), (dialog, which) -> {
              if (approved != null || !exportButton.isEnabled()) return;
              approved = report.sha();
              exportButton.setEnabled(false);
              exporter.launch("AppForge-task-" + task + ".json");
            }).show());
  }

  private void export(Uri uri, String expected) {
    var context = getApplicationContext();
    UUID selected = task;
    exportButton.setEnabled(false);
    AppForgeSkillZipDialog.work(this, () -> {
      try {
        var report = new AppForgeTaskLog(context).read(selected);
        if (!expected.equals(report.sha())) throw new IOException("APPFORGE_LOG_CHANGED");
        var control = new BackupControl(null);
        var resolver = context.getContentResolver();
        byte[] bytes = report.bytes();
        try (var output = DocumentStreams.output(resolver, uri, control)) {
          output.write(bytes);
        }
        try (var input = DocumentStreams.input(resolver, uri, control)) {
          byte[] observed = new byte[bytes.length];
          int position = 0;
          while (position < observed.length) {
            int count = input.read(observed, position, observed.length - position);
            if (count <= 0) break;
            position += count;
          }
          if (position != observed.length || input.read() != -1 || !Arrays.equals(bytes, observed))
            throw new IOException("APPFORGE_LOG_EXPORT_MISMATCH");
        }
        return report.sha();
      } finally {
        runOnUiThread(() -> {
          if (!isFinishing() && !isDestroyed()) exportButton.setEnabled(true);
        });
      }
    }, sha -> {
      details.setText(UiText.choose("已读回核对任务日志", "Task log readback verified") + "\n" + task + "\nSHA-256 " + sha);
      AppForgeSkillZipDialog.message(this, UiText.choose("任务日志已导出", "Task log exported"), "SHA-256 " + sha);
    });
  }
}
