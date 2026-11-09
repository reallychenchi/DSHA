package com.deepseekharness.app.core;

import android.app.Service;
import android.content.Intent;
import android.os.Bundle;
import android.os.IBinder;
import android.os.Handler;
import android.os.Looper;
import android.os.Message;
import android.os.Messenger;
import android.os.Process;
import android.os.RemoteException;
import com.deepseekharness.app.util.AppForgeScriptText;
import com.deepseekharness.app.util.BoundedProcessRunner;
import java.io.File;

/** 仅在独立 UID 中运行单次已经批准的 shell 脚本。 */
public final class AppForgeScriptService extends Service {
  static final int RUN = 1, STOP = 2, RESULT = 3;
  static final String SOURCE = "source", OUTPUT = "output", EXIT = "exit", ERROR = "error";
  static final int RUN_MS = 10_000;
  private boolean used;
  private final Handler handler = new Handler(Looper.getMainLooper(), this::receive);
  private final Messenger endpoint = new Messenger(handler);

  @Override public IBinder onBind(Intent intent) {
    return AppForgeAccess.enabled() && Process.isIsolated() ? endpoint.getBinder() : null;
  }

  private boolean receive(Message message) {
    if (message.sendingUid != getApplicationInfo().uid || !Process.isIsolated()) return false;
    if (message.what == STOP) {
      terminate();
      return true;
    }
    if (message.what != RUN || used || message.replyTo == null) return false;
    used = true;
    String source = message.getData().getString(SOURCE);
    Messenger reply = message.replyTo;
    new Thread(() -> execute(source, reply), "appforge-script").start();
    // 即使宿主丢失，也限制该隔离实例的生命周期。
    handler.postDelayed(AppForgeScriptService::terminate, RUN_MS + 5000L);
    return true;
  }

  private static void execute(String source, Messenger reply) {
    Bundle data = new Bundle();
    try {
      AppForgeScriptText.requireValid(source);
      var launcher = new ProcessBuilder("/system/bin/sh", "-c", source)
          .directory(new File("/")).redirectErrorStream(true);
      var environment = launcher.environment();
      environment.clear();
      environment.put("PATH", "/system/bin");
      environment.put("HOME", "/");
      environment.put("LANG", "C");
      var result = BoundedProcessRunner.collect(launcher.start(), RUN_MS, 8192,
          java.lang.Process::destroyForcibly);
      if (result.timedOut) data.putString(ERROR, "APPFORGE_SCRIPT_TIMEOUT");
      else if (result.truncated) data.putString(ERROR, "APPFORGE_SCRIPT_OUTPUT_LIMIT");
      else {
        data.putInt(EXIT, result.exitCode);
        data.putString(OUTPUT, result.output);
      }
    } catch (InterruptedException failure) {
      Thread.currentThread().interrupt();
      data.putString(ERROR, "APPFORGE_SCRIPT_INTERRUPTED");
    } catch (Exception failure) {
      data.putString(ERROR, "APPFORGE_SCRIPT_EXECUTION_FAILED");
    }
    var message = Message.obtain(null, RESULT);
    message.setData(data);
    try {
      reply.send(message);
    } catch (RemoteException gone) {
      terminate();
    }
  }

  @Override public void onDestroy() {
    super.onDestroy();
    if (Process.isIsolated()) terminate();
  }

  private static void terminate() {
    Process.killProcess(Process.myPid());
  }
}
