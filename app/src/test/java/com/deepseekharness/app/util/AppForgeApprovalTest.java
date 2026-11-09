package com.deepseekharness.app.util;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertThrows;

import java.io.IOException;
import java.util.UUID;
import org.junit.Test;

public class AppForgeApprovalTest {
  private final AppForgeApproval approvals = new AppForgeApproval();
  private final UUID task = UUID.randomUUID();

  @Test
  public void approvalIsBoundToTheNativeRequestAndConsumedOnce() throws Exception {
    var original = approvals.prepare(task, "printf test");
    var forged = new AppForgeApproval.Request(task, original.command());
    assertEquals(original, forged);
    assertStale(forged);
    approvals.consume(original);
    assertStale(original);
  }

  @Test
  public void cancelReplacementAndModeExitInvalidateOnlyTheIntendedRequest() throws Exception {
    var cancelled = approvals.prepare(task, "printf test");
    approvals.cancel(cancelled);
    assertStale(cancelled);

    var old = approvals.prepare(task, "printf first");
    var next = approvals.prepare(task, "printf next");
    approvals.cancel(old);
    assertStale(old);
    approvals.consume(next);

    var beforeExit = approvals.prepare(task, "printf test");
    approvals.clear();
    assertStale(beforeExit);
  }

  private void assertStale(AppForgeApproval.Request request) {
    assertEquals("APPFORGE_APPROVAL_STALE",
        assertThrows(IOException.class, () -> approvals.consume(request)).getMessage());
  }
}
