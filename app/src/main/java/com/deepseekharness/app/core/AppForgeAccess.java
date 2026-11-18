package com.deepseekharness.app.core;

import android.content.Context;
import android.content.Intent;
import com.deepseekharness.app.BuildConfig;
import com.deepseekharness.app.DeviceBridgeService;
import com.deepseekharness.app.LanProxyService;
import com.deepseekharness.app.recovery.RecoveryController;
import com.deepseekharness.app.util.AppForgeApproval;
import com.deepseekharness.app.util.BoundedProcessRunner;
import com.deepseekharness.app.util.Compat;
import java.io.File;
import java.io.IOException;
import java.util.UUID;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.CompletionException;

/** Sprint 0 host authority. The durable marker can require cleanup, but never grants access. */
public final class AppForgeAccess {
  public enum Mode { RESTRICTED, SUPERVISED, FULL }

  private static volatile Mode mode = Mode.RESTRICTED;
  private static long generation;
  private static final AppForgeApproval approval = new AppForgeApproval();
  private static CompletableFuture<Void> retirement;
  private static Process agentProbe;
  private static AppForgeScriptRun script;
  private static AppForgeApproval.Request scriptRequest;
  private static AppForgeHarnessCommand command;
  private static Runnable managedCancellation;

  record Probe(Process process, long generation) {}

  private AppForgeAccess() {}

  public static boolean enabled() {
    return BuildConfig.APPFORGE_ENABLED;
  }

  public static boolean allowsWorkbench() {
    return !enabled() || mode == Mode.FULL;
  }

  public static Mode mode() {
    return mode;
  }

  /** 固定 APK 工具的准入独立于通用工作台；旧完全访问尚未收尾时不接新任务。 */
  public static synchronized boolean allowsManagedApkTasks(Context context) {
    return enabled() && (mode == Mode.FULL || !needsRetirement(context));
  }

  public static synchronized void registerManagedApkTask(Context context, Runnable cancel)
      throws IOException {
    if (!allowsManagedApkTasks(context)) throw new IOException("APPFORGE_ACCESS_NOT_READY");
    if (managedCancellation != null) throw new IOException("APPFORGE_HARNESS_BUSY");
    managedCancellation = java.util.Objects.requireNonNull(cancel);
  }

  public static synchronized void unregisterManagedApkTask(Runnable cancel) {
    if (managedCancellation == cancel) managedCancellation = null;
  }

  public static synchronized boolean needsRetirement(Context context) {
    return marker(context).exists() || retirement != null && !retirement.isDone()
        || mode == Mode.RESTRICTED && (agentProbe != null || script != null || command != null);
  }

  public static synchronized void confirmSupervised(Context context) throws IOException {
    if (!enabled() || mode != Mode.RESTRICTED || needsRetirement(context) || agentProbe != null)
      throw new IOException("APPFORGE_ACCESS_NOT_READY");
    changeMode(context, Mode.SUPERVISED);
  }

  /** Only call from the explicit native confirmation. */
  public static synchronized void confirmFullAccess(Context context) throws IOException {
    if (!enabled()
        || mode != Mode.RESTRICTED
        || needsRetirement(context)
        || agentProbe != null
        || !marker(context).createNewFile())
      throw new IOException("APPFORGE_ACCESS_NOT_READY");
    changeMode(context, Mode.FULL);
  }

  public static synchronized CompletableFuture<Void> restrict(Context context) {
    if (managedCancellation != null) managedCancellation.run();
    changeMode(context, Mode.RESTRICTED);
    Context app = context.getApplicationContext();
    if (retirement != null && !retirement.isDone()) return retirement;
    boolean workbench = marker(app).exists();
    AppForgeScriptRun running = script;
    AppForgeHarnessCommand pendingCommand = command;
    if (pendingCommand != null) pendingCommand.cancel();
    if (running != null) running.cancel();
    if (!workbench && agentProbe == null && running == null && pendingCommand == null)
      return CompletableFuture.completedFuture(null);
    retirement =
        CompletableFuture.runAsync(
            () -> {
              try {
                if (workbench) {
                  var recovery = RecoveryController.get(app);
                  LanProxyService.stop();
                  app.stopService(new Intent(app, DeviceBridgeService.class));
                  MaintenanceCoordinator.stopWeb(HarnessController.get(app));
                  TerminalSessionOwner.shared().closeAllAndConfirm(15_000);
                  try {
                    recovery.stopAndWaitForReset();
                  } finally {
                    recovery.releaseResetGate();
                  }
                  if (DeviceBridgeService.isRunning())
                    throw new IOException("APPFORGE_DEVICE_BRIDGE_STILL_RUNNING");
                }
                retireAgentProbe();
                if (running != null) running.retired().get(6, java.util.concurrent.TimeUnit.SECONDS);
                if (pendingCommand != null)
                  pendingCommand.retired().get(6, java.util.concurrent.TimeUnit.SECONDS);
                if (workbench && !marker(app).delete()) throw new IOException("APPFORGE_RETIREMENT_MARKER");
              } catch (Exception failure) {
                throw retirementFailure(app, failure);
              }
            });
    return retirement;
  }

  private static CompletionException retirementFailure(Context app, Exception failure) {
    if (failure instanceof InterruptedException) Thread.currentThread().interrupt();
    DiagnosticLog.record(app, "APPFORGE_RETIREMENT_FAILED", failure.getClass().getSimpleName());
    return new CompletionException(failure);
  }

  private static void changeMode(Context context, Mode next) {
    if (mode == next) return;
    if (managedCancellation != null) managedCancellation.run();
    mode = next;
    generation++;
    approval.clear();
    DiagnosticLog.record(context, "APPFORGE_ACCESS_MODE", next.name());
  }

  static synchronized AppForgeApproval.Request prepareAgentProbe(UUID task) throws IOException {
    return prepareApproval(task, AppForgeAgent.FULL_PROBE);
  }

  static synchronized void cancelAgentProbe(AppForgeApproval.Request request) {
    approval.cancel(request);
  }

  static synchronized AppForgeApproval.Request prepareApproval(UUID id, String command)
      throws IOException {
    requireSupervision();
    return approval.prepare(id, command);
  }

  @androidx.annotation.RequiresApi(30)
  static synchronized void registerCommand(AppForgeHarnessCommand run) throws IOException {
    requireSupervision();
    if (command != null || script != null) throw new IOException("APPFORGE_COMMAND_BUSY");
    command = run;
    run.retired().thenRun(() -> {
      synchronized (AppForgeAccess.class) {
        if (command == run) command = null;
      }
    });
  }

  @androidx.annotation.RequiresApi(30)
  static synchronized CompletableFuture<AppForgeScriptRun.Result> startScript(
      Context context, AppForgeApproval.Request request, String source, String operation)
      throws IOException {
    requireSupervision();
    approval.consume(request);
    if (script != null) throw new IOException("APPFORGE_SCRIPT_BUSY");
    var run = new AppForgeScriptRun(context, source);
    run.start();
    script = run;
    scriptRequest = request;
    run.retired().thenRun(() -> {
      synchronized (AppForgeAccess.class) {
        if (script == run) {
          script = null;
          scriptRequest = null;
        }
      }
    });
    DiagnosticLog.record(context, "APPFORGE_SCRIPT_APPROVED", "operation=" + operation);
    return run.result();
  }

  static synchronized void cancelScript(AppForgeApproval.Request request) {
    approval.cancel(request);
    if (script != null && scriptRequest == request) script.cancel();
  }

  static void requireSupervision() throws IOException {
    if (!enabled() || mode != Mode.SUPERVISED) throw new IOException("APPFORGE_TOOL_NOT_ALLOWED");
  }

  static synchronized Probe startApprovedAgentProbe(AppForgeApproval.Request request) throws IOException {
    requireSupervision();
    approval.consume(request);
    return startProbe(request.command());
  }

  static synchronized Probe startAgentProbe(String command) throws IOException {
    if (!enabled() || mode != Mode.FULL) throw new IOException("APPFORGE_TOOL_NOT_ALLOWED");
    return startProbe(command);
  }

  private static Probe startProbe(String command) throws IOException {
    // Sprint 0 只放行固定的应用 UID 探针，不给新入口开放任意 shell。
    if (!AppForgeAgent.FULL_PROBE.equals(command))
      throw new IOException("APPFORGE_PROBE_COMMAND_REJECTED");
    if (agentProbe != null) throw new IOException("APPFORGE_PROBE_BUSY");
    agentProbe = new ProcessBuilder("/system/bin/sh", "-c", command).redirectErrorStream(true).start();
    return new Probe(agentProbe, generation);
  }

  static String collectAgentProbe(Probe probe) throws IOException, InterruptedException {
    Process process = probe.process();
    try {
      var result = BoundedProcessRunner.collect(process, 3_000, 1_024, Compat::destroy);
      synchronized (AppForgeAccess.class) {
        if (generation != probe.generation() || agentProbe != process)
          throw new IOException("APPFORGE_ACCESS_REVOKED");
        if (result.timedOut || result.truncated || result.exitCode != 0)
          throw new IOException("APPFORGE_PROBE_FAILED");
        return result.output;
      }
    } finally {
      synchronized (AppForgeAccess.class) {
        if (agentProbe == process && !process.isAlive()) agentProbe = null;
      }
    }
  }

  private static void retireAgentProbe() throws IOException, InterruptedException {
    Process process;
    synchronized (AppForgeAccess.class) {
      process = agentProbe;
    }
    if (process == null) return;
    if (process.isAlive()) process.destroyForcibly();
    if (!process.waitFor(3, java.util.concurrent.TimeUnit.SECONDS))
      throw new IOException("APPFORGE_PROBE_STILL_RUNNING");
    synchronized (AppForgeAccess.class) {
      if (agentProbe == process) agentProbe = null;
    }
  }

  private static File marker(Context context) {
    return new File(context.getNoBackupFilesDir(), "appforge-workbench-retirement");
  }
}
