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
import com.deepseekharness.app.core.DiagnosticLog;
import com.deepseekharness.app.util.UiText;
import java.io.IOException;
import java.util.Arrays;
import java.util.UUID;

/** 导出前绑定当前任务报告摘要，写入后从系统文档提供者读回复核。 */
@RequiresApi(30)
public final class AppForgeTaskLogActivity extends AppCompatActivity {
  private static final String TASK = "task";
  private static final String OPERATIONS = "operations";
  private static final String APPROVED_SHA = "approved-sha";
  private UUID task;
  private String approved;
  private Button exportButton;
  private Button clearButton;
  private TextView details;
  private record Snapshot(byte[] bytes, String sha, String summary) {}

  private final androidx.activity.result.ActivityResultLauncher<String> exporter =
      registerForActivityResult(new ActivityResultContracts.CreateDocument("application/json"), uri -> {
        String expected = approved;
        approved = null;
        if (uri != null && expected != null) export(uri, expected);
        else if (exportButton != null) setActionsEnabled(true);
      });

  static void open(AppCompatActivity activity, UUID task) {
    activity.startActivity(new Intent(activity, AppForgeTaskLogActivity.class).putExtra(TASK, task.toString()));
  }

  static void openOperations(AppCompatActivity activity) {
    activity.startActivity(new Intent(activity, AppForgeTaskLogActivity.class).putExtra(OPERATIONS, true));
  }

  @Override protected void onCreate(Bundle saved) {
    super.onCreate(saved);
    if (!AppForgeAccess.enabled() || android.os.Build.VERSION.SDK_INT < 30) {
      finish();
      return;
    }
    String id = getIntent().getStringExtra(TASK);
    boolean operations = getIntent().getBooleanExtra(OPERATIONS, false);
    if (!operations && (id == null || !id.matches("[a-f0-9]{8}(?:-[a-f0-9]{4}){3}-[a-f0-9]{12}"))) {
      finish();
      return;
    }
    task = operations ? null : UUID.fromString(id);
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
    details.setText(task == null
        ? UiText.choose("AppForge 操作日志 · 默认脱敏", "AppForge operation log · Redacted by default")
        : UiText.choose("任务日志 · 默认脱敏", "Task log · Redacted by default") + "\n" + task);
    body.addView(details);
    exportButton = new Button(this);
    exportButton.setText(UiText.choose("审核并保存 JSON", "Review and save JSON"));
    exportButton.setEnabled(approved == null);
    exportButton.setOnClickListener(view -> review());
    body.addView(exportButton);
    if (operations) {
      clearButton = new Button(this);
      clearButton.setText(UiText.choose("清理当前操作日志", "Clear current operation log"));
      clearButton.setEnabled(approved == null);
      clearButton.setOnClickListener(view -> confirmClear());
      body.addView(clearButton);
    }
  }

  @Override protected void onSaveInstanceState(Bundle state) {
    super.onSaveInstanceState(state);
    if (approved != null) state.putString(APPROVED_SHA, approved);
  }

  private void review() {
    var context = getApplicationContext();
    UUID selected = task;
    AppForgeSkillZipDialog.work(this, () -> snapshot(context, selected), report ->
        new DshaDialogBuilder(this)
            .setTitle(task == null ? UiText.choose("审核脱敏操作日志", "Review redacted operation log")
                : UiText.choose("审核脱敏任务日志", "Review redacted task log"))
            .setMessage(report.summary() + "\nSHA-256 " + report.sha())
            .setNegativeButton(android.R.string.cancel, null)
            .setPositiveButton(UiText.choose("确认导出", "Confirm export"), (dialog, which) -> {
              if (approved != null || !exportButton.isEnabled()) return;
              approved = report.sha();
              setActionsEnabled(false);
              exporter.launch(task == null ? "AppForge-operations.json" : "AppForge-task-" + task + ".json");
            }).show());
  }

  private void export(Uri uri, String expected) {
    var context = getApplicationContext();
    UUID selected = task;
    setActionsEnabled(false);
    AppForgeSkillZipDialog.work(this, () -> {
      try {
        var report = snapshot(context, selected);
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
          if (!isFinishing() && !isDestroyed()) setActionsEnabled(true);
        });
      }
    }, sha -> {
      details.setText(UiText.choose("已读回核对日志", "Log readback verified") + "\nSHA-256 " + sha);
      AppForgeSkillZipDialog.message(this, task == null
          ? UiText.choose("操作日志已导出", "Operation log exported")
          : UiText.choose("任务日志已导出", "Task log exported"), "SHA-256 " + sha);
    });
  }

  private static Snapshot snapshot(android.content.Context context, UUID task) throws IOException {
    if (task == null) {
      var report = DiagnosticLog.appForgeReport(context);
      return new Snapshot(report.bytes(), report.sha(),
          UiText.choose("操作记录数 ", "Operation records ") + report.entries());
    }
    var report = new AppForgeTaskLog(context).read(task);
    return new Snapshot(report.bytes(), report.sha(), task + "\n" + report.phase() + "\n"
        + UiText.choose("阶段记录数 ", "Stage records ") + report.stages() + "\n"
        + UiText.choose("安装回执数 ", "Installation receipts ") + report.attempts());
  }

  private void confirmClear() {
    new DshaDialogBuilder(this)
        .setTitle(UiText.choose("清理 AppForge 操作日志？", "Clear AppForge operation log?"))
        .setMessage(UiText.choose(
            "移除当前诊断记录中的 AppForge 操作条目。任务阶段、安装回执、APK 和已导出的文件会保留。",
            "Remove AppForge entries from the current diagnostic history. Task stages, install receipts, APKs and exported files are retained."))
        .setNegativeButton(android.R.string.cancel, null)
        .setPositiveButton(UiText.choose("确认清理", "Clear log"), (dialog, which) -> clear())
        .show();
  }

  private void clear() {
    setActionsEnabled(false);
    var context = getApplicationContext();
    AppForgeSkillZipDialog.work(this, () -> {
      try {
        return DiagnosticLog.clearAppForge(context);
      } finally {
        runOnUiThread(() -> {
          if (!isFinishing() && !isDestroyed()) setActionsEnabled(true);
        });
      }
    }, count -> AppForgeSkillZipDialog.message(this, UiText.choose("已清理操作日志", "Operation log cleared"),
        UiText.choose("已移除条目数 ", "Removed entries ") + count));
  }

  private void setActionsEnabled(boolean enabled) {
    exportButton.setEnabled(enabled);
    if (clearButton != null) clearButton.setEnabled(enabled);
  }
}
