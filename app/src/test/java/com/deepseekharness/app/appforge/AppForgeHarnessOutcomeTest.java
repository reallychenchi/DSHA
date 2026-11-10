package com.deepseekharness.app.appforge;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertThrows;
import static org.junit.Assert.assertTrue;

import com.deepseekharness.app.util.BoundedProcessRunner;
import java.io.IOException;
import org.junit.Test;

public class AppForgeHarnessOutcomeTest {
  @Test
  public void resourceMismatchRetainsItsPhaseAndRejectsOtherReceipts() throws Exception {
    String marker = "APPFORGE_HARNESS_RECIPE_MISMATCH ";
    var analyze = failure(marker + "analyze\n");
    assertEquals(AppForgeHarnessJob.ANALYZE_RESOURCE_MISMATCH,
        assertThrows(IOException.class, () -> AppForgeHarnessJob.requireGuestOutput(analyze, "analyze")).getMessage());
    var build = failure(marker + "build\n");
    assertEquals(AppForgeHarnessJob.BUILD_RESOURCE_MISMATCH,
        assertThrows(IOException.class, () -> AppForgeHarnessJob.requireGuestOutput(build, "build")).getMessage());
    assertTrue(assertThrows(IOException.class, () -> AppForgeHarnessJob.requireGuestOutput(build, "analyze"))
        .getMessage().startsWith("APPFORGE_HARNESS_EXIT_1"));
    var duplicate = failure(marker + "analyze\n" + marker + "analyze\n");
    assertTrue(assertThrows(IOException.class, () -> AppForgeHarnessJob.requireGuestOutput(duplicate, "analyze"))
        .getMessage().startsWith("APPFORGE_HARNESS_EXIT_1"));
  }

  @Test
  public void modelFailureReceiptIsAcceptedOnlyForAnalysisWithoutFreeText() throws Exception {
    String marker = "APPFORGE_HARNESS_MODEL_ERROR ";
    var invalid = failure(marker + "APPFORGE_MODEL_PLAN_INVALID\n");
    assertEquals("APPFORGE_MODEL_PLAN_INVALID",
        assertThrows(IOException.class, () -> AppForgeHarnessJob.requireGuestOutput(invalid, "analyze")).getMessage());
    assertTrue(assertThrows(IOException.class, () -> AppForgeHarnessJob.requireGuestOutput(invalid, "build"))
        .getMessage().startsWith("APPFORGE_HARNESS_EXIT_1"));
    var untrusted = failure(marker + "APPFORGE_MODEL_PLAN_INVALID arbitrary text\n");
    assertTrue(assertThrows(IOException.class, () -> AppForgeHarnessJob.requireGuestOutput(untrusted, "analyze"))
        .getMessage().startsWith("APPFORGE_HARNESS_EXIT_1"));
  }

  private static BoundedProcessRunner.Result failure(String receipt) throws Exception {
    var child = new ProcessBuilder("sh", "-c", "printf '%s' \"$1\"; exit 1", "fixture", receipt)
        .redirectErrorStream(true).start();
    return BoundedProcessRunner.collect(child, 5_000, 4096, Process::destroyForcibly);
  }
}
