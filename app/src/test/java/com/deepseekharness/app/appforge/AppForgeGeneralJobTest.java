package com.deepseekharness.app.appforge;

import static org.junit.Assert.*;

import com.deepseekharness.app.backup.BackupJson;
import com.deepseekharness.app.backup.JvmBackupFileSystem;
import com.deepseekharness.app.core.AppForgeAccess;
import java.io.IOException;
import java.nio.file.Files;
import java.util.Map;
import java.util.UUID;
import org.junit.Test;
import org.junit.runner.RunWith;
import org.robolectric.RobolectricTestRunner;
import org.robolectric.RuntimeEnvironment;
import org.robolectric.annotation.Config;

@RunWith(RobolectricTestRunner.class)
@Config(sdk = 35, application = AppForgeManagedEnvironmentTest.App.class)
public class AppForgeGeneralJobTest {
  @Test public void finalArtifactSourceCheckUsesItsImmutableInputWithoutResolvingTheToolWorkspace() throws Exception {
    var app = RuntimeEnvironment.getApplication();
    var base = new AppForgeHarnessJob(app);
    UUID task = UUID.randomUUID();
    var input = base.task(task).resolve("input/base.apk"); Files.createDirectories(input.getParent());
    byte[] bytes = "source-check-fixture".getBytes(java.nio.charset.StandardCharsets.UTF_8);
    Files.write(input, bytes);
    String sha = com.deepseekharness.app.util.AppForgeFixturePatch.digest(bytes);
    Files.write(base.task(task).resolve("task.json"), BackupJson.write(Map.of("taskId", task.toString(), "sha256", sha,
        "packageName", "org.example.reader", "origin", AppForgeApkStore.IMPORTED), 4096));
    var analysis = new AppForgeGeneralJob.Analysis(task, UUID.randomUUID(), sha, "b".repeat(64), 0);
    var job = new AppForgeGeneralJob(app);
    job.verifyOriginalInput(analysis);
    Files.write(input, new byte[] {1});
    assertEquals("APPFORGE_HARNESS_INPUT_CHANGED", assertThrows(IOException.class, () -> job.verifyOriginalInput(analysis)).getMessage());
  }
  @Test public void canCancelReviewedAnalysisAfterSourceOrWorkspaceDisappears() throws Exception {
    org.junit.Assume.assumeTrue(AppForgeAccess.enabled());
    var app = RuntimeEnvironment.getApplication();
    var base = new AppForgeHarnessJob(app);
    UUID task = UUID.randomUUID(), run = UUID.randomUUID();
    String input = "a".repeat(64), payload = "b".repeat(64);
    Files.createDirectories(base.task(task));
    Files.write(base.task(task).resolve(AppForgeGeneralJob.STATE), BackupJson.write(Map.of(
        "task", task.toString(), "run", run.toString(), "inputSha", input, "payloadSha", payload, "maxReplans", 1), 4096));
    var history = new AppForgeHarnessHistory(new JvmBackupFileSystem(), base.task(task).getParent().toFile());
    history.beginDetailed(task, input, "apk-ad-removal", AppForgeHarnessHistory.documentVersion(input), 1);
    history.advance(task, AppForgeHarnessHistory.Phase.ANALYSIS_READY, "", payload);
    var job = new AppForgeGeneralJob(app, new AppForgeHarnessJob(app, new JvmBackupFileSystem()));
    var reviewed = new AppForgeGeneralJob.Analysis(task, run, input, payload, 1);
    assertThrows(IOException.class, () -> job.cancelAnalysis(new AppForgeGeneralJob.Analysis(task, run, input, "c".repeat(64), 1)));
    assertEquals(AppForgeHarnessHistory.Phase.ANALYSIS_READY, history.read(task).latest().phase());
    job.cancelAnalysis(reviewed);
    assertEquals(AppForgeHarnessHistory.Phase.CANCELLED, history.read(task).latest().phase());
    assertFalse(Files.exists(base.task(task).resolve("input/base.apk")));
    assertThrows(IOException.class, () -> job.cancelAnalysis(reviewed));
    assertFalse(AppForgeAccess.allowsWorkbench());
  }
}
