package com.deepseekharness.app.core;

import android.content.Context;
import androidx.annotation.RequiresApi;
import com.deepseekharness.app.backup.AndroidBackupFileSystem;
import com.deepseekharness.app.backup.BackupJson;
import com.deepseekharness.app.util.AppForgeApproval;
import com.deepseekharness.app.util.AppForgeFixturePatch;
import com.deepseekharness.app.util.AppForgeScriptText;
import com.deepseekharness.app.util.GuestCommandOutcome;
import com.deepseekharness.app.util.SensitiveData;
import com.deepseekharness.app.util.ShellQuote;
import java.io.File;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicBoolean;

/** 一次受管 ToolRuntime 调用。Guest 只提议命令，Android 审批并返回执行回执。 */
@RequiresApi(30)
public final class AppForgeHarnessCommand {
  private static final String JOBS = ".appforge-command-jobs";
  private static final String RUNNER = "appforge-command.mjs";
  private static final String SDK = "appforge-command-consent.cjs";
  private static final String TOOL = "appforge_shell";
  private static final String MARKER = "APPFORGE_COMMAND ";
  private static final String DENIED = "APPFORGE_COMMAND_DENIED";
  private static final int RECORD_LIMIT = 128 * 1024;

  public record Review(UUID id, String tool, String command, String sha) {}
  public record Receipt(String state, int exit, String output, String code) {}

  private record Decision(Receipt receipt, String sha) {}

  private final Context context;
  private final String command, commandSha;
  private final UUID id = UUID.randomUUID();
  private final AndroidBackupFileSystem fs = new AndroidBackupFileSystem();
  private final CompletableFuture<Review> review = new CompletableFuture<>();
  private final CompletableFuture<Receipt> result = new CompletableFuture<>();
  private final CompletableFuture<Void> retired = new CompletableFuture<>();
  private final AtomicBoolean cancelled = new AtomicBoolean();
  private final AtomicBoolean submitted = new AtomicBoolean();
  private final Object mailbox = new Object();
  private volatile Thread guest;
  private volatile File job;
  private volatile AppForgeApproval.Request grant;
  private volatile Decision decision;

  private AppForgeHarnessCommand(Context context, String command) {
    this.context = context.getApplicationContext();
    this.command = command;
    commandSha = AppForgeFixturePatch.digest(command.getBytes(StandardCharsets.UTF_8));
  }

  public static AppForgeHarnessCommand start(Context context, String command) throws IOException {
    AppForgeScriptText.requireValid(command);
    var run = new AppForgeHarnessCommand(context, command);
    AppForgeAccess.registerCommand(run);
    run.launch();
    return run;
  }

  private void launch() {
    CompletableFuture.runAsync(this::guestRun);
    CompletableFuture.runAsync(this::loadRequest);
  }

  public CompletableFuture<Review> review() { return review; }
  public CompletableFuture<Receipt> result() { return result; }
  CompletableFuture<Void> retired() { return retired; }

  public void approve() {
    if (!submitted.compareAndSet(false, true)) return;
    CompletableFuture.runAsync(() -> {
      try {
        checkActive();
        var exact = readRequest();
        if (!exact.equals(review.getNow(null))) throw new IOException("APPFORGE_COMMAND_BINDING");
        AppForgeAccess.startScript(context, grant, command, "harness-command").whenCompleteAsync((value, error) -> {
          if (error == null)
            respond(new Receipt("completed", value.exit(), SensitiveData.redact(value.output()), ""));
          else respond(new Receipt("failed", -1, "", code(error, "APPFORGE_COMMAND_FAILED")));
        });
      } catch (Exception failure) {
        AppForgeAccess.cancelScript(grant);
        respond(new Receipt("failed", -1, "", code(failure, "APPFORGE_COMMAND_FAILED")));
      }
    });
  }

  public void deny() {
    if (!submitted.compareAndSet(false, true)) return;
    AppForgeAccess.cancelScript(grant);
    CompletableFuture.runAsync(() -> respond(new Receipt("denied", -1, "", DENIED)));
  }

  public void cancel() {
    cancelled.set(true);
    var request = grant;
    if (request != null) AppForgeAccess.cancelScript(request);
    Thread worker = guest;
    if (worker != null) worker.interrupt();
  }

  private void checkActive() throws IOException {
    AppForgeAccess.requireSupervision();
    if (cancelled.get() || result.isDone()) throw new IOException("APPFORGE_COMMAND_CANCELLED");
  }

  private void guestRun() {
    File parent = null;
    Receipt receipt = null;
    Exception problem = null;
    String stage = "prepare";
    guest = Thread.currentThread();
    try (RuntimeTasks ignored = RuntimeTasks.begin("Harness 扩展命令")) {
      checkActive();
      var proot = HarnessController.get(context).proot();
      if (!proot.isEnvironmentReady() || MaintenanceCoordinator.pending(context.getFilesDir()))
        throw new IOException("APPFORGE_COMMAND_RUNTIME_REQUIRED");
      File root = proot.getRootfsDir().getCanonicalFile();
      parent = fs.child(root, "root/" + JOBS);
      if (fs.stat(parent).type.equals("MISSING")) fs.directory(parent);
      File slot = fs.child(parent, id.toString());
      fs.directory(slot);
      job = slot;
      copyAsset(slot, RUNNER);
      File sdk = copyAsset(slot, SDK);
      fs.atomic(slot, "input.json", json(Map.of("id", id.toString(), "command", command)));
      String guestDir = "/root/" + JOBS + "/" + id;
      String run = "exec /usr/bin/env -i PATH=/usr/bin:/bin HOME=" + ShellQuote.arg(guestDir)
          + " LANG=C APPFORGE_CONSENT_ID=\"$APPFORGE_CONSENT_ID\""
          + " APPFORGE_CONSENT_TOKEN=\"$APPFORGE_CONSENT_TOKEN\""
          + " APPFORGE_CONSENT_PACKAGE=\"$APPFORGE_CONSENT_PACKAGE\""
          + " APPFORGE_CONSENT_PORT=\"$APPFORGE_CONSENT_PORT\""
          + " /usr/local/bin/node " + ShellQuote.arg(guestDir + "/" + RUNNER)
          + " " + ShellQuote.arg(guestDir);
      checkActive();
      stage = "guest";
      com.deepseekharness.app.util.BoundedProcessRunner.Result process;
      try (var consent = new AppForgeCommandConsent(context, id,
          () -> !cancelled.get() && AppForgeAccess.mode() == AppForgeAccess.Mode.SUPERVISED)) {
        process = proot.collectAppForgeCommand(run, 75_000, sdk, consent.environment());
      }
      if (process.exitCode != 0 || process.timedOut || process.truncated) {
        var code = java.util.regex.Pattern.compile("^(?:Error: )?(APPFORGE_[A-Z_]+|DSHA_NATIVE_CONSENT_[A-Z_]+)")
            .matcher(process.output);
        var safe = process.output.lines().map(line -> code.reset(line))
            .filter(java.util.regex.Matcher::find).map(match -> match.group(1)).findFirst().orElse("");
        DiagnosticLog.record(context, "APPFORGE_COMMAND_GUEST_RESULT",
            "exit=" + process.exitCode + " timedOut=" + process.timedOut + " " + safe);
      }
      String output = GuestCommandOutcome.requireCompleted(process, "APPFORGE_COMMAND_GUEST");
      stage = "verify";
      var lines = output.lines().filter(line -> line.startsWith(MARKER)).toList();
      if (lines.size() != 1) throw new IOException("APPFORGE_COMMAND_RESULT_MISMATCH");
      var expected = decision;
      if (expected == null) throw new IOException("APPFORGE_COMMAND_RESULT_MISMATCH");
      Map<String, Object> proof = BackupJson.read(
          lines.get(0).substring(MARKER.length()).getBytes(StandardCharsets.UTF_8), RECORD_LIMIT);
      var value = expected.receipt;
      if (!proof.equals(Map.of("id", id.toString(), "tool", TOOL, "commandSha", commandSha,
          "decisionSha", expected.sha, "state", value.state, "toolError", !"completed".equals(value.state))))
        throw new IOException("APPFORGE_COMMAND_RESULT_MISMATCH");
      receipt = value;
    } catch (Exception failure) {
      problem = failure;
      if (!cancelled.get()) {
        String detail = failure.getMessage();
        DiagnosticLog.record(context, "APPFORGE_COMMAND_GUEST_FAILED",
            "stage=" + stage + " " + failure.getClass().getSimpleName() + " "
                + (detail == null ? "" : detail.lines().findFirst().orElse("")));
      }
    } finally {
      guest = null;
      var request = grant;
      if (request != null) AppForgeAccess.cancelScript(request);
      try {
        synchronized (mailbox) {
          if (parent != null && job != null) fs.removeOwned(parent, id.toString());
        }
      } catch (IOException cleanup) {
        DiagnosticLog.record(context, "APPFORGE_COMMAND_CLEANUP_FAILED", cleanup.getClass().getSimpleName());
        if (problem == null) problem = new IOException("APPFORGE_COMMAND_CLEANUP_FAILED", cleanup);
      }
      retired.complete(null);
      if (cancelled.get()) problem = new IOException("APPFORGE_COMMAND_CANCELLED");
      if (problem != null) fail(problem);
      else result.complete(receipt);
    }
  }

  private void loadRequest() {
    try {
      long deadline = System.nanoTime() + TimeUnit.SECONDS.toNanos(12);
      while (System.nanoTime() < deadline) {
        checkActive();
        File slot = job;
        if (slot != null && !fs.stat(fs.child(slot, "request.json")).type.equals("MISSING")) {
          var exact = readRequest();
          grant = AppForgeAccess.prepareApproval(id, command);
          checkActive();
          review.complete(exact);
          return;
        }
        Thread.sleep(80);
      }
      throw new IOException("APPFORGE_COMMAND_REQUEST_TIMEOUT");
    } catch (Exception failure) {
      if (review.completeExceptionally(failure)) cancel();
      var request = grant;
      if (request != null) AppForgeAccess.cancelScript(request);
    }
  }

  private File copyAsset(File slot, String name) throws IOException {
    File file = fs.child(slot, name);
    try (var asset = context.getAssets().open(name); var output = fs.create(file)) {
      asset.transferTo(output);
    }
    return file;
  }

  private Review readRequest() throws IOException {
    var request = BackupJson.read(fs.small(fs.child(job, "request.json"), RECORD_LIMIT), RECORD_LIMIT);
    if (!request.equals(Map.of("id", id.toString(), "tool", TOOL, "commandSha", commandSha,
        "command", command))) throw new IOException("APPFORGE_COMMAND_BINDING");
    return new Review(id, TOOL, command, commandSha);
  }

  private void respond(Receipt value) {
    try {
      synchronized (mailbox) {
        checkActive();
        byte[] bytes = json(Map.of("id", id.toString(), "commandSha", commandSha,
            "state", value.state, "exit", value.exit, "output", value.output, "code", value.code));
        decision = new Decision(value, AppForgeFixturePatch.digest(bytes));
        fs.atomic(job, "decision.json", bytes);
      }
    } catch (Exception failure) {
      fail(failure);
      cancel();
    }
  }

  private void fail(Exception failure) {
    var safe = new IOException(code(failure, "APPFORGE_COMMAND_FAILED"));
    review.completeExceptionally(safe);
    result.completeExceptionally(safe);
  }

  public static String code(Throwable failure, String fallback) {
    Throwable cause = failure instanceof java.util.concurrent.CompletionException ? failure.getCause() : failure;
    String detail = cause == null ? null : cause.getMessage();
    return detail != null && detail.matches("APPFORGE_[A-Z_]+") ? detail : fallback;
  }

  private static byte[] json(Map<String, Object> fields) throws IOException {
    return BackupJson.write(fields, RECORD_LIMIT);
  }
}
