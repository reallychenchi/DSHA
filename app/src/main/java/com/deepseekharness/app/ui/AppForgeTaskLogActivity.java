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
import java.nio.charset.StandardCharsets;
import java.util.Arrays;
import java.util.UUID;

/** 导出前绑定当前任务报告摘要，写入后从系统文档提供者读回复核。 */
@RequiresApi(30)
public final class AppForgeTaskLogActivity extends AppCompatActivity {
  private static final String TASK = "task";
  private static final String OPERATIONS = "operations";
  private static final String OFFER_RECOVERY = "offer-recovery";
  private static final String APPROVED_SHA = "approved-sha";
  private static final String APPROVED_RECOVERY = "approved-recovery";
  private static final int PREVIEW_PAGE_CODE_POINTS = 16 * 1024;
  private UUID task;
  private String approved;
  private boolean approvedRecovery;
  private Button exportButton;
  private Button recoveryButton;
  private Button clearButton;
  private TextView details;
  private record Snapshot(byte[] bytes, String sha, String summary) {}

  private final androidx.activity.result.ActivityResultLauncher<String> exporter =
      registerForActivityResult(new ActivityResultContracts.CreateDocument("application/json"),
          uri -> destination(uri, false));
  private final androidx.activity.result.ActivityResultLauncher<String> recoveryExporter =
      registerForActivityResult(new ActivityResultContracts.CreateDocument("application/zip"),
          uri -> destination(uri, true));

  static void open(AppCompatActivity activity, UUID task, boolean offerRecovery) {
    activity.startActivity(new Intent(activity, AppForgeTaskLogActivity.class)
        .putExtra(TASK, task.toString()).putExtra(OFFER_RECOVERY, offerRecovery));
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
    approvedRecovery = saved != null && saved.getBoolean(APPROVED_RECOVERY);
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
    exportButton.setOnClickListener(view -> review(false));
    body.addView(exportButton);
    if (!operations && getIntent().getBooleanExtra(OFFER_RECOVERY, false)) {
      recoveryButton = new Button(this);
      recoveryButton.setText(UiText.choose("审核重建资料 ZIP", "Review rebuild ZIP"));
      recoveryButton.setEnabled(approved == null);
      recoveryButton.setOnClickListener(view -> review(true));
      body.addView(recoveryButton);
    }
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
    state.putBoolean(APPROVED_RECOVERY, approvedRecovery);
  }

  private void destination(Uri uri, boolean recovery) {
    if (approved == null || approvedRecovery != recovery) return;
    String expected = approved;
    approved = null;
    if (uri != null) export(uri, expected, recovery);
    else if (exportButton != null) setActionsEnabled(true);
  }

  private void review(boolean recovery) {
    var context = getApplicationContext();
    UUID selected = task;
    AppForgeSkillZipDialog.work(this, () -> snapshot(context, selected, recovery),
        report -> review(report, recovery));
  }

  private void review(Snapshot report, boolean recovery) {
    String title = recovery ? UiText.choose("审核重建资料", "Review rebuild material")
        : task == null ? UiText.choose("审核脱敏操作日志", "Review redacted operation log")
        : UiText.choose("审核脱敏任务日志", "Review redacted task log");
    var page = logPage(title, report.summary() + "\nSHA-256 " + report.sha());
    var dialog = CardSheet.create(this, page);
    if (!recovery) page.button(page.footer, UiText.choose("查看 JSON 正文", "Review JSON contents"), false, () -> {
      dialog.dismiss();
      preview(report, new String(report.bytes(), StandardCharsets.UTF_8), 0);
    });
    page.button(page.footer, UiText.choose("确认导出", "Confirm export"), true, () -> {
      dialog.dismiss();
      if (approved != null || !exportButton.isEnabled()) return;
      approved = report.sha();
      approvedRecovery = recovery;
      setActionsEnabled(false);
      if (recovery) recoveryExporter.launch("AppForge-rebuild-" + task + ".zip");
      else exporter.launch(task == null ? "AppForge-operations.json" : "AppForge-task-" + task + ".json");
    });
    page.button(page.footer, getString(android.R.string.cancel), false, dialog::dismiss);
    CardSheet.show(dialog, this);
  }

  private void preview(Snapshot report, String json, int page) {
    int count = json.codePointCount(0, json.length());
    int pages = (count + PREVIEW_PAGE_CODE_POINTS - 1) / PREVIEW_PAGE_CODE_POINTS;
    int start = json.offsetByCodePoints(0, page * PREVIEW_PAGE_CODE_POINTS);
    int end = json.offsetByCodePoints(start, Math.min(PREVIEW_PAGE_CODE_POINTS, count - page * PREVIEW_PAGE_CODE_POINTS));
    var view = logPage(UiText.choose("脱敏 JSON", "Redacted JSON") + " · " + (page + 1) + "/" + pages,
        json.substring(start, end));
    var dialog = CardSheet.create(this, view);
    dialog.setOnCancelListener(window -> review(report, false));
    if (page + 1 < pages) view.button(view.footer, UiText.choose("下一页", "Next page"), true, () -> {
      dialog.dismiss();
      preview(report, json, page + 1);
    });
    if (page > 0) view.button(view.footer, UiText.choose("上一页", "Previous page"), false, () -> {
      dialog.dismiss();
      preview(report, json, page - 1);
    });
    view.button(view.footer, UiText.choose("返回审核", "Back to review"), false, () -> {
      dialog.dismiss();
      review(report, false);
    });
    CardSheet.show(dialog, this);
  }

  private CardPage logPage(String title, String text) {
    var page = new CardPage(this, title, "");
    var body = page.text(text, 14, com.deepseekharness.app.R.color.text_secondary);
    body.setPadding(0, page.dp(12), 0, 0);
    body.setTextIsSelectable(true);
    page.content.addView(body);
    return page;
  }

  private void export(Uri uri, String expected, boolean recovery) {
    var context = getApplicationContext();
    UUID selected = task;
    setActionsEnabled(false);
    AppForgeSkillZipDialog.work(this, () -> {
      try {
        var report = snapshot(context, selected, recovery);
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
      details.setText((recovery ? UiText.choose("已读回核对重建资料", "Rebuild archive readback verified")
          : UiText.choose("已读回核对日志", "Log readback verified")) + "\nSHA-256 " + sha);
      AppForgeSkillZipDialog.message(this, recovery ? UiText.choose("重建资料已导出", "Rebuild material exported")
          : task == null
          ? UiText.choose("操作日志已导出", "Operation log exported")
          : UiText.choose("任务日志已导出", "Task log exported"), "SHA-256 " + sha);
    });
  }

  private static Snapshot snapshot(android.content.Context context, UUID task, boolean recovery) throws IOException {
    if (recovery) {
      if (task == null) throw new IOException("APPFORGE_RECOVERY_UNAVAILABLE");
      var archive = new AppForgeTaskLog(context).recovery(task);
      return new Snapshot(archive.bytes(), archive.sha(), UiText.choose(
          "ZIP 包含原始 APK 快照和脱敏任务日志，可在有授权的环境中用于重建。",
          "This ZIP contains the original APK snapshot and redacted task log for rebuilding in an authorized environment.")
          + "\n" + UiText.choose("原始 APK SHA-256 ", "Original APK SHA-256 ") + archive.inputSha());
    }
    if (task == null) {
      var report = DiagnosticLog.appForgeReport(context);
      return new Snapshot(report.bytes(), report.sha(),
          UiText.choose("操作记录数 ", "Operation records ") + report.entries());
    }
    var report = new AppForgeTaskLog(context).read(task);
    return new Snapshot(report.bytes(), report.sha(), task + "\n" + report.phase() + "\n"
        + UiText.choose("阶段记录数 ", "Stage records ") + report.stages() + "\n"
        + UiText.choose("外部工具记录：", "External tool evidence: ") + switch (report.toolsStatus()) {
          case "captured" -> UiText.choose("已留存", "Captured");
          case "unavailable" -> UiText.choose("未留存，不能推定工具版本或退出码", "Unavailable; tool versions and exit codes are unknown");
          default -> UiText.choose("存在未完成或未核验记录", "Contains unfinished or unverified records");
        } + " · " + report.toolCalls() + UiText.choose(" 次调用，异常/缺失项 ", " calls, issues ") + report.toolIssues() + "\n"
        + UiText.choose("本机签名操作记录：", "Host signing operation: ") + switch (report.nativeSigningState()) {
          case "SUCCEEDED" -> UiText.choose("签名与校验通过", "Signing and checks passed");
          case "FAILED" -> UiText.choose("操作失败", "Failed");
          case "UNFINISHED" -> UiText.choose("操作未完成", "Unfinished");
          case "unavailable" -> UiText.choose("未留存", "Unavailable");
          default -> UiText.choose("记录未核验", "Unverified record");
        } + "\n"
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
    if (recoveryButton != null) recoveryButton.setEnabled(enabled);
    if (clearButton != null) clearButton.setEnabled(enabled);
  }
}
