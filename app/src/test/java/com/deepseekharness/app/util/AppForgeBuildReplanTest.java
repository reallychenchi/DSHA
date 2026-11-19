package com.deepseekharness.app.util;

import static org.junit.Assert.*;
import java.io.IOException;
import java.util.HashMap;
import java.util.UUID;
import org.junit.Test;

public class AppForgeBuildReplanTest {
  @Test public void formatCorrectionsAndBuildRepairShareOneBoundedBudget() throws Exception {
    assertEquals(-1, next(0, 0));
    assertEquals(0, next(1, 0));
    assertEquals(-1, next(1, 1));
    assertEquals(1, next(2, 0));
    assertEquals(0, next(2, 1));
    assertEquals(-1, next(2, 2));
    int second = next(2, 0);
    assertEquals(0, next(second, 0));
    assertEquals(-1, next(0, 0));
    for (int[] value : new int[][] {{-1, 0}, {3, 0}, {1, 2}, {2, -1}})
      assertThrows(IOException.class, () -> next(value[0], value[1]));
  }
  private static int next(int maximum, int used) throws Exception {
    return AppForgeBuildReplan.nextBudget(true, false, maximum, used, AppForgeBuildReplan.FAILURE);
  }
  @Test public void oldPermissionLocalRecipesAndOtherFailuresNeverReplan() throws Exception {
    assertEquals(-1, AppForgeBuildReplan.nextBudget(false, false, 2, 0, AppForgeBuildReplan.FAILURE));
    assertEquals(-1, AppForgeBuildReplan.nextBudget(true, true, 2, 0, AppForgeBuildReplan.FAILURE));
    for (String code : new String[] {"APPFORGE_HARNESS_CANCELLED", "APPFORGE_HARNESS_TOOL_FAILED",
        "APPFORGE_HARNESS_BUILD_STORAGE_INSUFFICIENT", "APPFORGE_NATIVE_SIGNING_FAILED", "APPFORGE_TOOL_RECEIPT_INVALID", "", "APPFORGE_MODEL_PLAN_INVALID"})
      assertEquals(-1, AppForgeBuildReplan.nextBudget(true, false, 2, 0, code));
  }
  @Test public void parentIdentityAcceptsOnlyTheFixedFailureAndNoPrivateFields() throws Exception {
    var context = new AppForgeBuildReplan.Context(UUID.randomUUID(), "a".repeat(64));
    assertEquals(context, AppForgeBuildReplan.Context.read(context.fields()));
    for (String key : new String[] {"command", "stderr", "apiKey", "path"}) {
      var fields = new HashMap<>(context.fields()); fields.put(key, "owned-injected-value");
      assertThrows(IOException.class, () -> AppForgeBuildReplan.Context.read(fields));
    }
    for (String key : new String[] {"previousTask", "previousPlanSha256", "failureCode"}) {
      var fields = new HashMap<>(context.fields()); fields.put(key, "invalid");
      assertThrows(IOException.class, () -> AppForgeBuildReplan.Context.read(fields));
    }
  }
}
