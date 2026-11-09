package com.deepseekharness.app.util;

import java.io.IOException;
import java.util.UUID;

/** 原生审批只认当前请求对象，并在尝试启动前消费。由权限经纪器串行调用。 */
public final class AppForgeApproval {
  public record Request(UUID task, String command) {}

  private Request pending;

  public Request prepare(UUID task, String command) {
    pending = new Request(task, command);
    return pending;
  }

  public void consume(Request request) throws IOException {
    if (request == null || pending != request)
      throw new IOException("APPFORGE_APPROVAL_STALE");
    pending = null;
  }

  public void cancel(Request request) {
    if (pending == request) pending = null;
  }

  public void clear() {
    pending = null;
  }
}
