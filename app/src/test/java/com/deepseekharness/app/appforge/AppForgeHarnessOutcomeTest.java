package com.deepseekharness.app.appforge;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertThrows;
import static org.junit.Assert.assertTrue;

import com.deepseekharness.app.util.BoundedProcessRunner;
import java.io.IOException;
import org.junit.Test;

public class AppForgeHarnessOutcomeTest {
  @Test
  public void validationRetriesAndRebuildRetriesUseOneLimit() throws Exception {
    int remaining = AppForgeHarnessJob.remainingReplans(2, 1);
    assertEquals(1, remaining);
    assertTrue(AppForgeHarnessJob.canReplanBuild(remaining, AppForgeHarnessJob.BUILD_REBUILD_FAILED));
    assertEquals(0, AppForgeHarnessJob.remainingReplans(remaining - 1, 0));
    assertTrue(!AppForgeHarnessJob.canReplanBuild(0, AppForgeHarnessJob.BUILD_REBUILD_FAILED));
    assertTrue(!AppForgeHarnessJob.canReplanBuild(2, AppForgeHarnessJob.BUILD_AAPT2_UNAVAILABLE));
    assertTrue(!AppForgeHarnessJob.canReplanBuild(2, AppForgeHarnessJob.BUILD_OUTPUT_CHECK_FAILED));
    assertTrue(!AppForgeHarnessJob.canReplanBuild(2, AppForgeHarnessJob.BUILD_STORAGE_INSUFFICIENT));
    assertThrows(IOException.class, () -> AppForgeHarnessJob.remainingReplans(0, 1));
    assertThrows(IOException.class, () -> AppForgeHarnessJob.remainingReplans(2, "1"));
  }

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

  @Test
  public void buildFailureRetainsOnlyOneAllowlistedStageFromFailedBuilds() throws Exception {
    String marker = "APPFORGE_HARNESS_BUILD_ERROR ";
    var codes = java.util.Map.of(
        "AAPT2_UNAVAILABLE", AppForgeHarnessJob.BUILD_AAPT2_UNAVAILABLE,
        "DECODE_FAILED", AppForgeHarnessJob.BUILD_DECODE_FAILED,
        "PATCH_WRITE_FAILED", AppForgeHarnessJob.BUILD_PATCH_WRITE_FAILED,
        "REBUILD_FAILED", AppForgeHarnessJob.BUILD_REBUILD_FAILED,
        "OUTPUT_CHECK_FAILED", AppForgeHarnessJob.BUILD_OUTPUT_CHECK_FAILED,
        "STORAGE_INSUFFICIENT", AppForgeHarnessJob.BUILD_STORAGE_INSUFFICIENT);
    for (var entry : codes.entrySet()) {
      var result = failure(marker + entry.getKey() + "\n");
      assertEquals(entry.getValue(), assertThrows(IOException.class,
          () -> AppForgeHarnessJob.requireGuestOutput(result, "build")).getMessage());
    }
    String receipt = marker + "AAPT2_UNAVAILABLE\n";
    var wrongPhase = failure(receipt);
    assertTrue(assertThrows(IOException.class, () -> AppForgeHarnessJob.requireGuestOutput(wrongPhase, "analyze"))
        .getMessage().startsWith("APPFORGE_HARNESS_EXIT_1"));
    for (String text : java.util.List.of(receipt + receipt, marker + "OTHER_FAILURE\n",
        marker + "AAPT2_UNAVAILABLE extra\n")) {
      var result = failure(text);
      assertTrue(assertThrows(IOException.class, () -> AppForgeHarnessJob.requireGuestOutput(result, "build"))
          .getMessage().startsWith("APPFORGE_HARNESS_EXIT_1"));
    }
    assertEquals(receipt, AppForgeHarnessJob.requireGuestOutput(process(receipt, 0), "build"));
  }

  private static BoundedProcessRunner.Result failure(String receipt) throws Exception {
    return process(receipt, 1);
  }

  private static BoundedProcessRunner.Result process(String receipt, int exitCode) throws Exception {
    var child = new ProcessBuilder("sh", "-c", "printf '%s' \"$1\"; exit \"$2\"",
        "fixture", receipt, Integer.toString(exitCode))
        .redirectErrorStream(true).start();
    return BoundedProcessRunner.collect(child, 5_000, 4096, Process::destroyForcibly);
  }
}
