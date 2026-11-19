package com.deepseekharness.app.appforge;

import static org.junit.Assert.*;
import com.deepseekharness.app.backup.BackupJson;
import com.deepseekharness.app.backup.JvmBackupFileSystem;
import com.deepseekharness.app.util.AppForgeBuildReplan;
import com.deepseekharness.app.util.AppForgeFixturePatch;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import org.junit.Test;
import org.junit.runner.RunWith;
import org.robolectric.RobolectricTestRunner;
import org.robolectric.RuntimeEnvironment;
import org.robolectric.annotation.Config;
import static com.deepseekharness.app.appforge.AppForgeHarnessHistory.Phase;

/** 只验证原生预算/审批/文件身份；fixture 字节不是 APK、模型或签名成功证明。 */
@RunWith(RobolectricTestRunner.class)
@Config(sdk = 35, application = AppForgeManagedEnvironmentTest.App.class)
public class AppForgeGeneralReplanTest {
  private static final String REQUEST = "Remove the sponsored card, preserving the article.";
  private static final String SKILL = "e".repeat(64), PAYLOAD = "b".repeat(64);
  private record Fixture(AppForgeGeneralJob job, AppForgeHarnessJob base, AppForgeHarnessHistory history,
      UUID task, byte[] plan, String input, AppForgeBuildReplan.Context repair) {}

  private Fixture fixture(Boolean allowed) throws Exception {
    var app = RuntimeEnvironment.getApplication(); var fs = new JvmBackupFileSystem();
    app.getApplicationInfo().nativeLibraryDir = new java.io.File(app.getCacheDir(), "native").getAbsolutePath();
    var base = new AppForgeHarnessJob(app, fs); UUID task = UUID.randomUUID(), run = UUID.randomUUID();
    Path directory = base.task(task), work = base.work(run);
    Files.createDirectories(directory.resolve("input")); Files.createDirectories(work);
    byte[] inputBytes = "owned native replan file-contract fixture; not an APK".getBytes(StandardCharsets.UTF_8);
    String input = AppForgeFixturePatch.digest(inputBytes);
    Files.write(directory.resolve("input/base.apk"), inputBytes); Files.write(work.resolve("input.apk"), inputBytes);
    Files.writeString(work.resolve("request.txt"), REQUEST);
    Files.write(directory.resolve("task.json"), BackupJson.write(Map.of("taskId", task.toString(), "sha256", input,
        "packageName", "org.example.reader", "versionCode", 7, "origin", AppForgeApkStore.IMPORTED), 4096));
    var state = new java.util.TreeMap<String, Object>(Map.of("task", task.toString(), "run", run.toString(),
        "inputSha", input, "payloadSha", PAYLOAD, "maxReplans", 2));
    if (allowed != null) state.put("buildReplanAllowed", allowed);
    Files.write(directory.resolve(AppForgeGeneralJob.STATE), BackupJson.write(state, 4096));
    var fact = Map.of("kind", "boolean-method", "value", true, "supported", true, "classDescriptor", "Lorg/example/Reader;",
        "method", "showSponsoredCard()Z", "fileSha256", SKILL, "methodSha256", SKILL);
    var patch = Map.of("schema", 2, "inputSha256", input, "sourcePackage", "org.example.reader", "analysisSha256", SKILL,
        "identity", Map.of("sourcePackage", "org.example.reader", "targetPackage", "org.example.reader.appforge", "manifestSha256", SKILL),
        "changes", List.of(Map.of("candidateId", SKILL, "before", true, "after", false, "precondition", fact)));
    var fields = new java.util.TreeMap<String, Object>(Map.of("schema", 2, "recipe", "appforge-structured-v2", "skill", "apk-ad-removal",
        "planner", "deepseek", "sourcePackage", "org.example.reader", "targetPackage", "org.example.reader.appforge",
        "versionCode", 7, "inputSha", input, "skillSha", SKILL, "payloadSha", PAYLOAD));
    fields.putAll(Map.of("analysisSha", SKILL, "replansUsed", 0, "patch", patch, "selections", List.of(Map.of("candidateId", SKILL, "after", false))));
    byte[] plan = BackupJson.write(fields, 128 * 1024); String digest = AppForgeFixturePatch.digest(plan);
    Files.createDirectory(directory.resolve(AppForgeHarnessJob.OUTPUT_DIR));
    Files.write(directory.resolve(AppForgeHarnessJob.OUTPUT_DIR).resolve(AppForgeHarnessJob.APPROVED_PLAN), plan);
    Files.writeString(directory.resolve(AppForgeHarnessJob.DECISION), "APPROVED\n" + digest);
    var history = base.history(); history.beginDetailed(task, input, "apk-ad-removal", AppForgeHarnessHistory.documentVersion(SKILL), 1);
    history.advance(task, Phase.ANALYSIS_READY, "", PAYLOAD); history.advance(task, Phase.PLANNING, "", "");
    history.advance(task, Phase.PLAN_READY, "", digest); history.advance(task, Phase.APPROVED, "", "");
    history.advance(task, Phase.PATCHING, "", ""); history.advance(task, Phase.BUILDING, "", "");
    history.advance(task, Phase.FAILED, AppForgeBuildReplan.FAILURE, "");
    return new Fixture(new AppForgeGeneralJob(app, base), base, history, task, plan, input, new AppForgeBuildReplan.Context(task, digest));
  }

  @Test public void oneParentCanClaimOnlyOneChildWithoutChangingItsFailedHistoryOrOriginal() throws Exception {
    var f = fixture(true); byte[] before = Files.readAllBytes(f.base.task(f.task).resolve("input/base.apk"));
    f.job.claimRepair(f.repair, f.plan, REQUEST, 1, true);
    assertEquals("APPFORGE_GENERAL_REPLAN_ALREADY_STARTED", assertThrows(IOException.class,
        () -> f.job.claimRepair(f.repair, f.plan, REQUEST, 1, true)).getMessage());
    assertEquals(Phase.FAILED, f.history.read(f.task).latest().phase());
    assertArrayEquals(before, Files.readAllBytes(f.base.task(f.task).resolve("input/base.apk")));
    assertEquals(1, f.base.listHistory().size());
  }
  @Test public void wrongBudgetChangedPlanAndChangedOriginalCannotClaimARepair() throws Exception {
    var f = fixture(true);
    for (int remaining : new int[] {-1, 0, 2, 3}) assertThrows(IOException.class,
        () -> f.job.claimRepair(f.repair, f.plan, REQUEST, remaining, true));
    assertThrows(IOException.class, () -> f.job.claimRepair(f.repair, new byte[] {1}, REQUEST, 1, true));
    assertThrows(IOException.class, () -> f.job.claimRepair(f.repair, f.plan, "different request", 1, true));
    Files.writeString(f.base.task(f.task).resolve("input/base.apk"), "changed");
    assertThrows(IOException.class, () -> f.job.claimRepair(f.repair, f.plan, REQUEST, 1, true));
    assertFalse(Files.exists(f.base.task(f.task).resolve("general-replan-claim.json")));
  }
  @Test public void missingOldPermissionAndExplicitFalseNeverAcquireANewAutomaticPermission() throws Exception {
    for (Boolean allowed : new Boolean[] {null, false}) {
      var f = fixture(allowed);
      assertThrows(IOException.class, () -> f.job.claimRepair(f.repair, f.plan, REQUEST, 1, true));
      assertFalse(Files.exists(f.base.task(f.task).resolve("general-replan-claim.json")));
    }
  }
  @Test public void childFailureCanExportItsVerifiedParentBeforeAnyNewPlanExists() throws Exception {
    var f = fixture(true); UUID child = UUID.randomUUID(); Path path = f.base.task(child); Files.createDirectory(path);
    f.history.beginDetailed(child, f.input, "apk-ad-removal", AppForgeHarnessHistory.documentVersion(SKILL), 1);
    f.history.advance(child, Phase.ANALYSIS_READY, "", PAYLOAD); f.history.advance(child, Phase.PLANNING, "", "");
    f.history.advance(child, Phase.FAILED, "APPFORGE_MODEL_PLAN_UNSUPPORTED", "");
    Files.write(path.resolve(AppForgeGeneralJob.REPLAN_LINK), BackupJson.write(Map.of("task", child.toString(), "inputSha256", f.input,
        "repair", f.repair.fields()), 4096));
    var fs = new JvmBackupFileSystem(); var link = AppForgeTaskLog.repairLink(fs, path.toFile(), f.history.read(child));
    assertEquals("verified", link.get("status"));
    var report = AppForgeTaskLog.encode(f.history.read(child), List.of(), Map.of("packageName", "org.example.reader", "versionCode", 7,
        "signerSha256", List.of(SKILL)), Map.of(), Map.of(), Map.of(), link);
    String json = new String(report.bytes(), StandardCharsets.UTF_8);
    assertTrue(json.contains(f.task.toString()) && json.contains("APPFORGE_MODEL_PLAN_UNSUPPORTED"));
    assertFalse(json.contains("installationAttempts\":[{") || json.contains("READY_TO_INSTALL"));
    Files.writeString(f.base.task(f.task).resolve(AppForgeHarnessJob.OUTPUT_DIR).resolve(AppForgeHarnessJob.APPROVED_PLAN), "changed");
    assertEquals("unverified", AppForgeTaskLog.repairLink(fs, path.toFile(), f.history.read(child)).get("status"));
  }
}
