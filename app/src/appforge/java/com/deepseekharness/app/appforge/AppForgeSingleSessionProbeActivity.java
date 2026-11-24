package com.deepseekharness.app.appforge;

import android.app.PendingIntent;
import android.content.BroadcastReceiver;
import android.content.Context;
import android.content.Intent;
import android.content.pm.PackageInstaller;
import android.content.pm.PackageManager;
import android.net.Uri;
import android.os.Build;
import android.os.Bundle;
import android.os.Handler;
import android.os.Looper;
import android.widget.Button;
import android.widget.LinearLayout;
import android.widget.ScrollView;
import android.widget.TextView;
import androidx.appcompat.app.AppCompatActivity;
import com.deepseekharness.app.backup.AndroidBackupFileSystem;
import com.deepseekharness.app.backup.BackupJson;
import com.deepseekharness.app.core.AppForgeAccess;
import com.deepseekharness.app.ui.DshaDialogBuilder;
import com.deepseekharness.app.util.AppForgeApkIntegrity;
import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.CompletableFuture;

/** 仅 appforge 构建中的受控真机协议实验；不改写正式安装回执。 */
public final class AppForgeSingleSessionProbeActivity extends AppCompatActivity {
  private static final String ACTION = "com.deepseekharness.app.APPFORGE_SINGLE_SESSION_PROBE";
  private static final String FILE = "appforge-single-session-probe.json";
  private static final String LEGACY_STATUS = "android.content.pm.extra.LEGACY_STATUS";
  private static final int WAITING = Integer.MIN_VALUE;
  private static final Object LOCK = new Object();
  private static final Set<String> TARGETS = Set.of("org.appforge.samples.missinglibrary.appforge",
      "org.appforge.samples.reader.appforge", "org.appforge.samples.legacyreader.appforge");
  private static String confirmationCallback;
  private static Intent confirmation;
  private final Handler handler = new Handler(Looper.getMainLooper());
  private final Runnable poll = this::refresh;
  private UUID task;
  private TextView text;
  private Button submit, confirm, abandon;
  private boolean resumed, busy;

  @Override protected void onCreate(Bundle saved) {
    super.onCreate(saved);
    if (!AppForgeAccess.allowsManagedApkTasks(this)) { finish(); return; }
    task = UUID.fromString(getIntent().getStringExtra("task"));
    var body = new LinearLayout(this);
    body.setOrientation(LinearLayout.VERTICAL);
    int padding = Math.round(24 * getResources().getDisplayMetrics().density);
    body.setPadding(padding, padding, padding, padding);
    var scroll = new ScrollView(this);
    scroll.addView(body);
    setContentView(scroll);
    text = new TextView(this);
    text.setTextIsSelectable(true);
    body.addView(text);
    submit = button(body, "提交自有样本会话", this::review);
    confirm = button(body, "打开会话系统确认", this::confirm);
    abandon = button(body, "结束本轮测试会话", this::abandon);
  }

  private Button button(LinearLayout body, String title, Runnable action) {
    var result = new Button(this);
    result.setText(title);
    result.setOnClickListener(v -> { if (!busy) action.run(); });
    body.addView(result);
    return result;
  }

  @Override protected void onResume() { super.onResume(); resumed = true; refresh(); }
  @Override protected void onPause() { resumed = false; handler.removeCallbacks(poll); super.onPause(); }

  private void refresh() {
    if (!resumed || busy) return;
    try {
      synchronized (LOCK) {
        var state = read(this);
        boolean active = active(state);
        String description = "QA：单 APK 安装会话验证\n不改写正式回执\n任务 " + task
            + "\nAndroid UID " + android.os.Process.myUid() + "\n"
            + (state == null ? "尚无测试会话" : new String(BackupJson.write(state, 8192), java.nio.charset.StandardCharsets.UTF_8));
        if (!description.contentEquals(text.getText())) text.setText(description);
        submit.setEnabled(!active);
        confirm.setEnabled(active && task.toString().equals(state.get("task")) && confirmation != null
            && state.get("callback").equals(confirmationCallback));
        abandon.setEnabled(active);
      }
    } catch (Exception failure) { error(failure); return; }
    if (resumed) handler.postDelayed(poll, 700);
  }

  private void review() {
    try {
      var artifact = artifact();
      new DshaDialogBuilder(this).setTitle("提交单 APK 会话测试？")
          .setMessage(artifact.targetPackage() + "\nSHA-256 " + artifact.sha()
              + "\n仅自有样本，保留原版；仍由 Android 确认安装。")
          .setNegativeButton(android.R.string.cancel, null)
          .setPositiveButton("提交测试", (dialog, which) -> work(this::submit)).show();
    } catch (Exception failure) { error(failure); }
  }

  private AppForgeHarnessJob.Artifact artifact() throws Exception {
    if (!AppForgeAccess.allowsManagedApkTasks(this)) throw new IOException("APPFORGE_PROBE_ACCESS");
    if (!getPackageManager().canRequestPackageInstalls()) throw new IOException("APPFORGE_PROBE_SOURCE_PERMISSION");
    if (checkSelfPermission("android.permission.INSTALL_PACKAGES") == PackageManager.PERMISSION_GRANTED)
      throw new IOException("APPFORGE_PROBE_PRIVILEGED_INSTALL");
    var install = new AppForgeHarnessInstall(this);
    if (install.list(task).stream().anyMatch(r -> r.outcome() == AppForgeHarnessInstall.Outcome.PENDING))
      throw new IOException("APPFORGE_INSTALL_PENDING");
    install.checkInstall(task);
    var result = new AppForgeHarnessJob(this).signedArtifact(task);
    if (!TARGETS.contains(result.targetPackage())) throw new IOException("APPFORGE_PROBE_OWNED_ONLY");
    return result;
  }

  private void submit() throws Exception {
    synchronized (LOCK) {
      if (active(read(this))) throw new IOException("APPFORGE_PROBE_PENDING");
      var artifact = artifact();
      var job = new AppForgeHarnessJob(this);
      Path staged = job.stageInstall(artifact);
      var installer = getPackageManager().getPackageInstaller();
      int id = -1;
      boolean committed = false;
      try {
        var params = new PackageInstaller.SessionParams(PackageInstaller.SessionParams.MODE_FULL_INSTALL);
        params.setAppPackageName(artifact.targetPackage());
        params.setSize(Files.size(staged));
        if (Build.VERSION.SDK_INT >= 31) params.setRequireUserAction(PackageInstaller.SessionParams.USER_ACTION_REQUIRED);
        id = installer.createSession(params);
        try (var session = installer.openSession(id)) {
          try (var input = Files.newInputStream(staged);
              var output = session.openWrite("base.apk", 0, Files.size(staged))) {
            if (!artifact.sha().equals(AppForgeApkIntegrity.copy(input, output, AppForgeApkIntegrity.MAX_APK_BYTES)))
              throw new IOException("APPFORGE_PROBE_BYTES_CHANGED");
            session.fsync(output);
          }
          artifact();
          String callback = "appforge-single-probe://install/" + UUID.randomUUID();
          var result = new Intent(this, Receiver.class).setAction(ACTION).setData(Uri.parse(callback));
          var pending = PendingIntent.getBroadcast(this, id, result,
              Build.VERSION.SDK_INT >= 31 ? PendingIntent.FLAG_MUTABLE : 0);
          write(this, Map.of("session", id, "callback", callback, "task", task.toString(),
              "target", artifact.targetPackage(), "sha256", artifact.sha(), "status", WAITING));
          confirmation = null;
          confirmationCallback = null;
          session.commit(pending.getIntentSender());
          committed = true;
        }
      } finally {
        if (!committed && id >= 0 && installer.getSessionInfo(id) != null) installer.abandonSession(id);
        Files.deleteIfExists(staged);
      }
    }
  }

  private void confirm() {
    try {
      synchronized (LOCK) {
        artifact();
        var state = read(this);
        if (!active(state) || !task.toString().equals(state.get("task")) || confirmation == null
            || !state.get("callback").equals(confirmationCallback))
          throw new IOException("APPFORGE_PROBE_CONFIRM_UNAVAILABLE");
        Intent action = confirmation;
        confirmation = null;
        confirmationCallback = null;
        startActivity(action);
      }
    } catch (Exception failure) { error(failure); }
  }

  private void abandon() {
    new DshaDialogBuilder(this).setTitle("结束本轮测试会话？")
        .setNegativeButton(android.R.string.cancel, null)
        .setPositiveButton("结束", (dialog, which) -> work(() -> {
          synchronized (LOCK) {
            var state = read(this);
            if (!active(state)) return;
            int id = Math.toIntExact(BackupJson.number(state, "session"));
            var installer = getPackageManager().getPackageInstaller();
            if (installer.getSessionInfo(id) != null) installer.abandonSession(id);
            var next = new java.util.TreeMap<>(state);
            next.put("status", PackageInstaller.STATUS_FAILURE_ABORTED);
            next.put("locallyAbandoned", true);
            write(this, next);
            confirmation = null;
            confirmationCallback = null;
          }
        })).show();
  }

  private void work(Throwing action) {
    busy = true;
    handler.removeCallbacks(poll);
    CompletableFuture.runAsync(() -> {
      try { action.run(); }
      catch (Exception failure) { throw new java.util.concurrent.CompletionException(failure); }
    }).whenComplete((unused, failure) -> runOnUiThread(() -> {
      busy = false;
      if (isDestroyed()) return;
      if (failure != null) error(failure.getCause() == null ? failure : failure.getCause());
      refresh();
    }));
  }

  private void error(Throwable failure) {
    new DshaDialogBuilder(this).setTitle("会话验证失败")
        .setMessage(failure.getClass().getSimpleName() + ": " + failure.getMessage())
        .setPositiveButton(android.R.string.ok, null).show();
  }

  private static boolean active(Map<String, Object> state) throws IOException {
    return state != null && (BackupJson.number(state, "status") == WAITING
        || BackupJson.number(state, "status") == PackageInstaller.STATUS_PENDING_USER_ACTION);
  }

  private static Map<String, Object> read(Context context) throws IOException {
    var fs = new AndroidBackupFileSystem();
    var file = fs.child(context.getNoBackupFilesDir().getCanonicalFile(), FILE);
    return fs.stat(file).type.equals("MISSING") ? null : BackupJson.read(fs.small(file, 8192), 8192);
  }

  private static void write(Context context, Map<String, ?> state) throws IOException {
    new AndroidBackupFileSystem().atomic(context.getNoBackupFilesDir().getCanonicalFile(), FILE,
        BackupJson.write(state, 8192));
  }

  private interface Throwing { void run() throws Exception; }

  public static final class Receiver extends BroadcastReceiver {
    @Override public void onReceive(Context context, Intent intent) {
      if (!ACTION.equals(intent.getAction())) return;
      var pending = goAsync();
      CompletableFuture.runAsync(() -> {
        try {
          synchronized (LOCK) {
            var state = read(context);
            android.util.Log.i("AppForgeSessionProbe", "session="
                + intent.getIntExtra(PackageInstaller.EXTRA_SESSION_ID, -1)
                + ";status=" + intent.getIntExtra(PackageInstaller.EXTRA_STATUS, WAITING)
                + ";legacy=" + intent.getIntExtra(LEGACY_STATUS, 0)
                + ";callbackMatches=" + (state != null && state.get("callback").equals(intent.getDataString())));
            if (!active(state) || !state.get("callback").equals(intent.getDataString())
                || BackupJson.number(state, "session") != intent.getIntExtra(PackageInstaller.EXTRA_SESSION_ID, -1)) return;
            String target = intent.getStringExtra(PackageInstaller.EXTRA_PACKAGE_NAME);
            if (target != null && !state.get("target").equals(target)) return;
            int status = intent.getIntExtra(PackageInstaller.EXTRA_STATUS, WAITING);
            if (status < PackageInstaller.STATUS_PENDING_USER_ACTION) return;
            var next = new java.util.TreeMap<>(state);
            next.put("status", status);
            next.put("callbackTimeMs", System.currentTimeMillis());
            if (intent.hasExtra(LEGACY_STATUS)) next.put("legacyStatus", intent.getIntExtra(LEGACY_STATUS, 0));
            if (status == PackageInstaller.STATUS_PENDING_USER_ACTION) {
              Object action = intent.getParcelableExtra(Intent.EXTRA_INTENT);
              if (action instanceof Intent value) {
                confirmation = value;
                confirmationCallback = intent.getDataString();
              }
            } else { confirmation = null; confirmationCallback = null; }
            write(context, next);
          }
        } catch (Exception failure) {
          android.util.Log.e("AppForgeSessionProbe", "QA callback failed: " + failure.getClass().getSimpleName());
        } finally { pending.finish(); }
      });
    }
  }
}
