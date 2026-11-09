package com.deepseekharness.app.core;

import android.content.Context;
import android.net.Uri;
import com.deepseekharness.app.util.AppForgeApproval;
import com.deepseekharness.app.util.AppForgeWorkspace;
import java.io.IOException;
import java.util.Map;
import java.util.UUID;

/** Android 候选的受管工具入口。只有原生文件选择器能为当前任务换入 APK。 */
public final class AppForgeAgent {
  public static final String INSPECT = "appforge_inspect_apk";
  public static final String BASH = "bash";
  public static final String FULL_PROBE = "printf APPFORGE_AGENT_FULL_OK";
  private static AppForgeWorkspace workspace;
  private static long stageGeneration;

  private AppForgeAgent() {}

  public static UUID stage(Context context, Uri userSelection) throws IOException {
    requireEnabled();
    long generation;
    synchronized (AppForgeAgent.class) {
      generation = ++stageGeneration;
    }
    AppForgeWorkspace candidate = null;
    try (var input = context.getContentResolver().openInputStream(userSelection)) {
      if (input == null) throw new IOException("APPFORGE_APK_UNAVAILABLE");
      candidate = AppForgeWorkspace.stage(context.getCacheDir(), input);
    } catch (IOException | RuntimeException failure) {
      if (candidate != null) {
        try {
          candidate.close();
        } catch (IOException close) {
          failure.addSuppressed(close);
        }
      }
      throw failure;
    }
    synchronized (AppForgeAgent.class) {
      if (generation != stageGeneration) {
        candidate.close();
        throw new IOException("APPFORGE_TASK_REPLACED");
      }
      AppForgeWorkspace previous = workspace;
      workspace = candidate;
      if (previous != null) {
        try {
          previous.close();
        } catch (IOException close) {
          DiagnosticLog.record(context, "APPFORGE_WORKSPACE_CLOSE_FAILED", close.getClass().getSimpleName());
        }
      }
      return workspace.id();
    }
  }

  public static synchronized UUID currentTask() {
    return workspace == null ? null : workspace.id();
  }

  public static synchronized AppForgeApproval.Request prepareSupervisedProbe(UUID task)
      throws IOException {
    requireEnabled();
    requireTask(task);
    return AppForgeAccess.prepareAgentProbe(task);
  }

  public static void cancelSupervisedProbe(AppForgeApproval.Request request) {
    AppForgeAccess.cancelAgentProbe(request);
  }

  public static String runSupervisedProbe(Context context, AppForgeApproval.Request request)
      throws IOException, InterruptedException {
    AppForgeAccess.Probe probe;
    synchronized (AppForgeAgent.class) {
      requireEnabled();
      requireTask(request.task());
      probe = AppForgeAccess.startApprovedAgentProbe(request);
    }
    DiagnosticLog.record(context, "APPFORGE_APPROVAL_EXECUTED", "operation=uid-probe");
    return collectProbe(probe, request.task());
  }

  public static String dispatch(UUID taskId, String tool, Map<String, ?> arguments)
      throws IOException, InterruptedException {
    requireEnabled();
    AppForgeWorkspace task;
    AppForgeAccess.Probe probe = null;
    synchronized (AppForgeAgent.class) {
      requireTask(taskId);
      task = workspace;
      if (BASH.equals(tool)) {
        // 在同一临界区核对任务和启动探针，任务换代不能越过准入点。
        probe = AppForgeAccess.startAgentProbe(stringArg(arguments, "command"));
      }
    }
    if (probe != null) return collectProbe(probe, task.id());
    if (!INSPECT.equals(tool)) throw new IOException("APPFORGE_TOOL_NOT_ALLOWED");
    String receipt = task.inspect(stringArg(arguments, "file"));
    if (!task.id().equals(currentTask())) throw new IOException("APPFORGE_TASK_REPLACED");
    return receipt;
  }

  private static String collectProbe(AppForgeAccess.Probe probe, UUID task)
      throws IOException, InterruptedException {
    String receipt = AppForgeAccess.collectAgentProbe(probe);
    if (!task.equals(currentTask())) throw new IOException("APPFORGE_TASK_REPLACED");
    return receipt;
  }

  private static void requireTask(UUID task) throws IOException {
    if (workspace == null || !workspace.id().equals(task))
      throw new IOException("APPFORGE_TASK_REJECTED");
  }

  private static String stringArg(Map<String, ?> arguments, String key) throws IOException {
    if (arguments == null || arguments.size() != 1 || !(arguments.get(key) instanceof String value))
      throw new IOException("APPFORGE_TOOL_ARGUMENTS");
    return value;
  }

  private static void requireEnabled() throws IOException {
    if (!AppForgeAccess.enabled() || android.os.Build.VERSION.SDK_INT < 26)
      throw new IOException("APPFORGE_DISABLED");
  }
}
