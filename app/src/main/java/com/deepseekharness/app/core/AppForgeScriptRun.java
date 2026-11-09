package com.deepseekharness.app.core;

import android.content.ComponentName;
import android.content.Context;
import android.content.Intent;
import android.content.ServiceConnection;
import android.os.Handler;
import android.os.IBinder;
import android.os.Looper;
import android.os.Message;
import android.os.Messenger;
import android.os.RemoteException;
import androidx.annotation.RequiresApi;
import java.io.IOException;
import java.util.UUID;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.atomic.AtomicBoolean;

/** 每次批准绑定新隔离实例。界面收到结果前先确认该实例断开。 */
@RequiresApi(30)
final class AppForgeScriptRun implements ServiceConnection {
  record Result(int exit, String output) {}

  private final Context context;
  private final String source;
  private final Handler main = new Handler(Looper.getMainLooper());
  private final AtomicBoolean cancelled = new AtomicBoolean();
  private final CompletableFuture<Result> result = new CompletableFuture<>();
  private final CompletableFuture<Void> retired = new CompletableFuture<>();
  private final IBinder.DeathRecipient death = () -> main.post(this::disconnected);
  private final Runnable deadline = () -> stop("APPFORGE_SCRIPT_UNAVAILABLE");
  private final Runnable cleanupDeadline = this::unconfirmed;
  private IBinder worker;
  private boolean bindAttempt, linked, done, stopping;
  private Result output;
  private String error;

  AppForgeScriptRun(Context context, String source) {
    this.context = context.getApplicationContext();
    this.source = source;
  }

  void start() throws IOException {
    if (!main.post(() -> {
      if (cancelled.get()) {
        stop("APPFORGE_SCRIPT_CANCELLED");
        return;
      }
      boolean bound = false;
      try {
        bindAttempt = true;
        bound = context.bindIsolatedService(new Intent(context, AppForgeScriptService.class),
            Context.BIND_AUTO_CREATE, UUID.randomUUID().toString().replace("-", ""),
            context.getMainExecutor(), this);
      } catch (RuntimeException failure) {
        error = "APPFORGE_SCRIPT_UNAVAILABLE";
      }
      if (bound) main.postDelayed(deadline, AppForgeScriptService.RUN_MS + 7000L);
      else {
        error = "APPFORGE_SCRIPT_UNAVAILABLE";
        finish();
      }
    })) throw new IOException("APPFORGE_SCRIPT_UNAVAILABLE");
  }

  CompletableFuture<Result> result() { return result; }
  CompletableFuture<Void> retired() { return retired; }

  void cancel() {
    cancelled.set(true);
    main.post(() -> stop("APPFORGE_SCRIPT_CANCELLED"));
  }

  @Override public void onServiceConnected(ComponentName name, IBinder binder) {
    if (done) return;
    worker = binder;
    try {
      worker.linkToDeath(death, 0);
      linked = true;
      if (cancelled.get()) {
        stop("APPFORGE_SCRIPT_CANCELLED");
        return;
      }
      var request = Message.obtain(null, AppForgeScriptService.RUN);
      request.replyTo = new Messenger(new Handler(Looper.getMainLooper(), this::receive));
      request.getData().putString(AppForgeScriptService.SOURCE, source);
      new Messenger(worker).send(request);
    } catch (RemoteException failure) {
      disconnected();
    }
  }

  @Override public void onServiceDisconnected(ComponentName name) { disconnected(); }
  @Override public void onBindingDied(ComponentName name) { disconnected(); }
  @Override public void onNullBinding(ComponentName name) { disconnected(); }

  private boolean receive(Message message) {
    if (message.what != AppForgeScriptService.RESULT || done || stopping) return false;
    var data = message.getData();
    String problem = data.getString(AppForgeScriptService.ERROR);
    if (problem == null) {
      output = new Result(data.getInt(AppForgeScriptService.EXIT),
          data.getString(AppForgeScriptService.OUTPUT, ""));
    }
    stop(problem);
    return true;
  }

  private void stop(String problem) {
    if (done || stopping) return;
    stopping = true;
    error = problem;
    if (worker == null) {
      finish();
      return;
    }
    try {
      new Messenger(worker).send(Message.obtain(null, AppForgeScriptService.STOP));
      main.postDelayed(cleanupDeadline, 3500);
    } catch (RemoteException failure) {
      disconnected();
    }
  }

  private void disconnected() {
    if (error == null && output == null) error = "APPFORGE_SCRIPT_UNAVAILABLE";
    finish();
  }

  private void unconfirmed() {
    // 撤销绑定，保留死亡观察。只有收到死亡信号才解除宿主的退出门禁。
    unbind();
    result.completeExceptionally(new IOException("APPFORGE_SCRIPT_RETIREMENT_UNCONFIRMED"));
  }

  private void unbind() {
    if (!bindAttempt) return;
    bindAttempt = false;
    try {
      context.unbindService(this);
    } catch (IllegalArgumentException unavailable) {
      // 绑定失败时可能从未注册回调。
    }
  }

  private void finish() {
    if (done) return;
    done = true;
    main.removeCallbacks(deadline);
    main.removeCallbacks(cleanupDeadline);
    if (linked) worker.unlinkToDeath(death, 0);
    unbind();
    retired.complete(null);
    if (cancelled.get()) error = "APPFORGE_SCRIPT_CANCELLED";
    if (error != null) result.completeExceptionally(new IOException(error));
    else result.complete(output);
  }
}
