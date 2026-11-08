package com.deepseekharness.app.core;

import android.content.Context;
import android.content.Intent;
import com.deepseekharness.app.BuildConfig;
import com.deepseekharness.app.DeviceBridgeService;
import com.deepseekharness.app.LanProxyService;
import com.deepseekharness.app.recovery.RecoveryController;
import com.deepseekharness.app.util.BoundedProcessRunner;
import com.deepseekharness.app.util.Compat;
import java.io.File;
import java.io.IOException;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.CompletionException;

/** Sprint 0 host authority. The durable marker can require cleanup, but never grants access. */
public final class AppForgeAccess {
  private static volatile boolean granted;
  private static CompletableFuture<Void> retirement;
  private static Process agentProbe;

  private AppForgeAccess() {}

  public static boolean enabled() {
    return BuildConfig.APPFORGE_SPRINT0;
  }

  public static boolean allowsWorkbench() {
    return !enabled() || granted;
  }

  public static boolean needsRetirement(Context context) {
    return marker(context).exists();
  }

  /** Only call from the explicit native confirmation. */
  public static synchronized void confirmFullAccess(Context context) throws IOException {
    if (!enabled()
        || granted
        || retirement != null && !retirement.isDone()
        || !marker(context).createNewFile())
      throw new IOException("APPFORGE_ACCESS_NOT_READY");
    granted = true;
  }

  public static synchronized CompletableFuture<Void> restrict(Context context) {
    granted = false;
    Context app = context.getApplicationContext();
    if (!needsRetirement(app)) return CompletableFuture.completedFuture(null);
    if (retirement != null && !retirement.isDone()) return retirement;
    retirement =
        CompletableFuture.runAsync(
            () -> {
              var recovery = RecoveryController.get(app);
              try {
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
                retireAgentProbe();
                if (!marker(app).delete()) throw new IOException("APPFORGE_RETIREMENT_MARKER");
              } catch (Exception failure) {
                if (failure instanceof InterruptedException) Thread.currentThread().interrupt();
                DiagnosticLog.record(app, "APPFORGE_RETIREMENT_FAILED", failure.getClass().getSimpleName());
                throw new CompletionException(failure);
              }
            });
    return retirement;
  }

  static synchronized Process startAgentProbe(String command) throws IOException {
    if (!enabled() || !granted) throw new IOException("APPFORGE_TOOL_NOT_ALLOWED");
    // Sprint 0 只放行固定的应用 UID 探针，不给新入口开放任意 shell。
    if (!AppForgeAgent.FULL_PROBE.equals(command))
      throw new IOException("APPFORGE_PROBE_COMMAND_REJECTED");
    if (agentProbe != null) throw new IOException("APPFORGE_PROBE_BUSY");
    agentProbe = new ProcessBuilder("/system/bin/sh", "-c", command).redirectErrorStream(true).start();
    return agentProbe;
  }

  static String collectAgentProbe(Process process) throws IOException, InterruptedException {
    try {
      var result = BoundedProcessRunner.collect(process, 3_000, 1_024, Compat::destroy);
      synchronized (AppForgeAccess.class) {
        if (!granted || agentProbe != process) throw new IOException("APPFORGE_ACCESS_REVOKED");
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
