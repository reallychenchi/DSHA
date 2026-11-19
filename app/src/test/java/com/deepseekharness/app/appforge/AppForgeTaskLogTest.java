package com.deepseekharness.app.appforge;

import static org.junit.Assert.*;

import com.deepseekharness.app.appforge.AppForgeHarnessHistory.Phase;
import com.deepseekharness.app.appforge.AppForgeHarnessHistory.Event;
import com.deepseekharness.app.appforge.AppForgeHarnessHistory.Task;
import com.deepseekharness.app.appforge.AppForgeHarnessInstall.Outcome;
import com.deepseekharness.app.backup.BackupJson;
import com.deepseekharness.app.backup.JvmBackupFileSystem;
import com.deepseekharness.app.util.AppForgeFixturePatch;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import org.junit.Rule;
import org.junit.Test;
import org.junit.rules.TemporaryFolder;

public class AppForgeTaskLogTest {
  @Test public void nativeSigningFactsRemainDistinctFromInstallationAndLegacyUnknown() throws Exception {
    UUID id = UUID.randomUUID(); var directory = temp.newFolder("native-task");
    var output = Files.createDirectory(directory.toPath().resolve("harness-output"));
    Files.writeString(output.resolve("unsigned.apk"), "owned IO fixture; not APK acceptance");
    String target = "org.example.reader.appforge";
    var evidence = new AppForgeSigningEvidence(new JvmBackupFileSystem());
    var signature = evidence.execute(directory, id, INPUT, ARTIFACT, target, 7, true, () -> {
      byte[] bytes = "owned signed IO fixture".getBytes(StandardCharsets.UTF_8);
      Files.write(output.resolve("signed.apk"), bytes);
      return new AppForgeSigning.HarnessSignature(AppForgeFixturePatch.digest(bytes), SIGNER);
    });
    var task = new Task(id, INPUT, "apk-ad-removal", VERSION, List.of(new Event(Phase.SIGNING, 1, "", "")), null);
    var source = Map.of("packageName", "org.example.reader", "versionCode", 7L, "signerSha256", List.of(SIGNER), "origin", AppForgeApkStore.INSTALLED);
    var plan = Map.of("sha256", ARTIFACT, "targetPackage", target, "recipe", "appforge-structured-v2");
    var nativeSigning = evidence.read(directory, task, source, plan);
    var report = AppForgeTaskLog.encode(task, List.of(), source, Map.of(), Map.of(), nativeSigning);
    assertEquals("SIGNING", report.phase()); assertEquals("SUCCEEDED", report.nativeSigningState()); assertEquals(0, report.attempts());
    String json = new String(report.bytes(), StandardCharsets.UTF_8);
    assertTrue(json.contains(signature.apkSha256()) && json.contains("nativeSigning"));
    assertFalse(json.contains("INSTALLED") || json.contains(directory.toString()) || json.contains("owned signed IO fixture"));
    var old = AppForgeTaskLog.encode(task, List.of(), source, Map.of());
    assertEquals("unavailable", old.nativeSigningState()); assertFalse(new String(old.bytes(), StandardCharsets.UTF_8).contains("jarSha256"));
  }
  @Test public void externalToolExportKeepsNativeEvidenceAndUnknownHistoryDistinct() throws Exception {
    UUID id = UUID.randomUUID(), run = UUID.randomUUID();
    var directory = temp.newFolder("tool-task"); var work = temp.newFolder("tool-work");
    Files.write(work.toPath().resolve("appforge-tool-receipts.mjs"), new byte[] {1});
    Files.write(work.toPath().resolve("appforge-general-harness.mjs"), new byte[] {2});
    Files.write(work.toPath().resolve(AppForgeToolReceipts.IDENTITIES), com.deepseekharness.app.util.AppForgeToolReceiptTest.identities());
    String input = com.deepseekharness.app.util.AppForgeToolReceiptTest.INPUT;
    var store = new AppForgeToolReceipts(new JvmBackupFileSystem());
    var ticket = store.begin(directory, id, work, run, "scan", input, "appforge-general-harness.mjs");
    Files.write(work.toPath().resolve("tool-receipts-scan.json"), com.deepseekharness.app.util.AppForgeToolReceiptTest.journal(
        ticket.binding(), List.of(com.deepseekharness.app.util.AppForgeToolReceiptTest.execution()), true));
    store.capture(ticket, com.deepseekharness.app.util.BoundedProcessRunner.localCompletion("private host output"));
    var task = new Task(id, input, "apk-ad-removal", VERSION,
        List.of(new Event(Phase.ANALYZING, 1, "", ""), new Event(Phase.FAILED, 2, "APPFORGE_HARNESS_FAILED", "")), null);
    var report = AppForgeTaskLog.encode(task, List.of(), SOURCE, Map.of(), store.read(directory, id, input));
    assertEquals("captured", report.toolsStatus()); assertEquals(1, report.toolCalls()); assertEquals(0, report.toolIssues());
    String text = new String(report.bytes(), StandardCharsets.UTF_8);
    assertTrue(text.contains("externalTools") && text.contains("verified-release-asset"));
    assertFalse(text.contains("private host output") || text.contains(work.toString()) || text.contains("/data/user/0"));
    var old = AppForgeTaskLog.encode(task, List.of(), SOURCE, Map.of());
    assertEquals("unavailable", old.toolsStatus()); assertEquals(0, old.toolCalls());
    assertFalse(new String(old.bytes(), StandardCharsets.UTF_8).contains("exitCode"));
  }
  @Test public void generalPlanExportBindsVersionApprovalAndRedactsOperationValues() throws Exception {
    assertGeneralPlanExport(false);
  }
  @Test public void recipePlanExportBindsArchiveWithoutClaimingAModelRequest() throws Exception {
    assertGeneralPlanExport(true);
  }
  private void assertGeneralPlanExport(boolean replay) throws Exception {
    UUID task = UUID.randomUUID();
    var dir = temp.newFolder(task.toString());
    var fs = new JvmBackupFileSystem();
    String sourcePackage = "org.example.reader", targetPackage = sourcePackage + ".appforge";
    var source = Map.of("taskId", task.toString(), "packageName", sourcePackage, "versionCode", 7,
        "sha256", INPUT, "signerSha256", List.of(SIGNER), "origin", AppForgeApkStore.INSTALLED);
    String privateValue = "/root/private/original-title";
    var fact = Map.of("kind", "resource-string", "value", privateValue, "supported", true,
        "name", "app_name", "qualifier", "values", "fileSha256", INPUT);
    var patch = Map.of("schema", 2, "inputSha256", INPUT, "sourcePackage", sourcePackage, "analysisSha256", INPUT,
        "identity", Map.of("sourcePackage", sourcePackage, "targetPackage", targetPackage, "manifestSha256", INPUT),
        "changes", List.of(Map.of("candidateId", INPUT, "before", privateValue, "after", "Reader", "precondition", fact)));
    var fields = new java.util.LinkedHashMap<String, Object>();
    fields.putAll(Map.of("schema", 2, "recipe", "appforge-structured-v2", "skill", "apk-ad-removal", "planner", "deepseek",
        "sourcePackage", sourcePackage, "targetPackage", targetPackage, "versionCode", 7, "inputSha", INPUT,
        "skillSha", "e".repeat(64), "payloadSha", INPUT));
    fields.putAll(Map.of("analysisSha", INPUT, "replansUsed", 0, "patch", patch,
        "selections", List.of(Map.of("candidateId", INPUT, "after", "Reader"))));
    String skill = replay ? "reader-local-recipe" : "apk-ad-removal";
    if (replay) {
      fields.put("planner", "recipe"); fields.put("skill", skill);
      fields.put("archiveSha", ARTIFACT); fields.put("recipeSha", SIGNER);
    }
    byte[] plan = BackupJson.write(fields, 128 * 1024);
    String digest = AppForgeFixturePatch.digest(plan);
    Files.write(dir.toPath().resolve("task.json"), BackupJson.write(source, 16384));
    Files.write(dir.toPath().resolve(AppForgeGeneralJob.STATE), new byte[] {1});
    Files.createDirectory(dir.toPath().resolve(AppForgeHarnessJob.OUTPUT_DIR));
    Files.write(dir.toPath().resolve(AppForgeHarnessJob.OUTPUT_DIR).resolve(AppForgeHarnessJob.APPROVED_PLAN), plan);
    Files.write(dir.toPath().resolve(AppForgeHarnessJob.DECISION), ("APPROVED\n" + digest).getBytes(StandardCharsets.UTF_8));
    var history = new AppForgeHarnessHistory(fs, temp.getRoot());
    history.beginDetailed(task, INPUT, skill, replay ? AppForgeHarnessHistory.archiveVersion(ARTIFACT) : VERSION, 1);
    if (!replay) {
      history.advance(task, Phase.ANALYSIS_READY, "", INPUT);
      history.advance(task, Phase.PLANNING, "", "");
    }
    history.advance(task, Phase.PLAN_READY, "", digest);
    history.advance(task, Phase.APPROVED, "", "");
    var projection = AppForgeTaskLog.approvedPlan(fs, dir, history.read(task));
    assertEquals(7L, projection.get("versionCode"));
    assertEquals(digest, projection.get("sha256"));
    assertEquals(replay ? "recipe" : "deepseek", projection.get("planner"));
    assertEquals(0, projection.get("replansUsed"));
    if (replay) {
      assertEquals(ARTIFACT, projection.get("archiveSha256"));
      assertEquals(SIGNER, projection.get("recipeSha256"));
      assertTrue(history.read(task).events().stream().noneMatch(event -> event.phase() == Phase.PLANNING));
    }
    var row = (Map<?, ?>) ((List<?>) projection.get("changes")).get(0);
    assertEquals(true, row.get("valuesRedacted"));
    assertEquals("[redacted]", row.get("before"));
    String exported = new String(AppForgeTaskLog.encode(history.read(task), List.of(), source, projection).bytes(), StandardCharsets.UTF_8);
    assertFalse(exported.contains(privateValue));
    assertTrue(exported.contains(targetPackage));
    Files.write(dir.toPath().resolve(AppForgeHarnessJob.DECISION), ("APPROVED\n" + SIGNER).getBytes(StandardCharsets.UTF_8));
    assertEquals(Map.of("errorCode", "APPFORGE_LOG_PLAN_UNVERIFIED"), AppForgeTaskLog.approvedPlan(fs, dir, history.read(task)));
  }
  @Rule public TemporaryFolder temp = new TemporaryFolder();
  private static final String INPUT = "a".repeat(64);
  private static final String ARTIFACT = "b".repeat(64);
  private static final String SIGNER = "f".repeat(64);
  private static final String VERSION = AppForgeHarnessHistory.documentVersion("e".repeat(64));
  private static final Map<String, ?> SOURCE = Map.of(
      "packageName", AppForgeHarnessJob.SOURCE, "versionCode", 1L,
      "signerSha256", List.of("d".repeat(64)), "origin", AppForgeApkStore.INSTALLED,
      "apk", "/data/user/0/private/input/base.apk", "versionName", "private-fixture");

  @Test
  public void exportsAllStagesAndInstallReceiptsWithoutPrivateFields() throws Exception {
    UUID task = UUID.randomUUID();
    var dir = temp.newFolder(task.toString());
    var fs = new JvmBackupFileSystem();
    var history = new AppForgeHarnessHistory(fs, temp.getRoot());
    history.begin(task, INPUT, "apk-ad-removal", VERSION);
    history.advance(task, Phase.REVIEW, "", "c".repeat(64));
    history.advance(task, Phase.BUILDING, "", "");
    history.signed(task, ARTIFACT, new AppForgeHarnessHistory.Output(AppForgeHarnessJob.LEGACY_TARGET, SIGNER));
    var file = dir.toPath().resolve("harness-history.json");
    var internal = BackupJson.read(Files.readAllBytes(file), 16384);
    internal.put("commandOutput", "Bearer private-fixture /data/user/0/private/path");
    Files.write(file, BackupJson.write(internal, 16384));

    var installs = new AppForgeHarnessInstall.Store(fs, dir);
    installs.write(new AppForgeHarnessInstall.Receipt(task, UUID.randomUUID(),
        "harness-872.apk", ARTIFACT, "", "", Outcome.CANCELLED, 10, 20, "0", 0, 0, AppForgeHarnessJob.LEGACY_TARGET));
    installs.write(new AppForgeHarnessInstall.Receipt(task, UUID.randomUUID(),
        "harness-873.apk", ARTIFACT, "", ARTIFACT, Outcome.INSTALLED, 30, 40, "-1", 0, 40,
        AppForgeHarnessJob.LEGACY_TARGET, new AppForgeHarnessInstall.RuntimeCheck(
            AppForgeHarnessInstall.RuntimeResult.STARTED, 50)));
    installs.write(new AppForgeHarnessInstall.Receipt(task, UUID.randomUUID(),
        "harness-874.apk", ARTIFACT, "", "", Outcome.FAILED, 60, 70, "1", 0, 0,
        AppForgeHarnessJob.LEGACY_TARGET, null, -4));

    var report = AppForgeTaskLog.encode(history.read(task), installs.list(task), SOURCE, Map.of());
    var json = BackupJson.read(report.bytes(), 16384);
    var stages = (List<?>) json.get("stages");
    var attempts = (List<?>) json.get("installationAttempts");
    assertEquals(4, stages.size());
    assertEquals(3, attempts.size());
    assertEquals(VERSION, json.get("skillVersion"));
    assertEquals(Map.of("packageName", AppForgeHarnessJob.LEGACY_TARGET, "sha256", ARTIFACT,
        "signerSha256", SIGNER), json.get("output"));
    assertEquals(Map.of("packageName", AppForgeHarnessJob.SOURCE, "versionCode", 1L,
        "origin", "installed", "signerSha256", List.of("d".repeat(64))), json.get("input"));
    assertEquals("REVIEW", ((Map<?, ?>) stages.get(1)).get("phase"));
    assertEquals("c".repeat(64), ((Map<?, ?>) stages.get(1)).get("sha256"));
    assertEquals("CANCELLED", ((Map<?, ?>) attempts.get(0)).get("outcome"));
    assertEquals("INSTALLED", ((Map<?, ?>) attempts.get(1)).get("outcome"));
    assertFalse(((Map<?, ?>) attempts.get(0)).containsKey("installerStatus"));
    assertEquals("FAILED", ((Map<?, ?>) attempts.get(2)).get("outcome"));
    assertEquals("1", ((Map<?, ?>) attempts.get(2)).get("systemResult"));
    assertEquals(-4L, ((Map<?, ?>) attempts.get(2)).get("installerStatus"));
    assertFalse(((Map<?, ?>) attempts.get(0)).containsKey("manualRuntimeCheck"));
    assertEquals(Map.of("result", "STARTED", "timeMs", 50L),
        ((Map<?, ?>) attempts.get(1)).get("manualRuntimeCheck"));
    String text = new String(report.bytes(), StandardCharsets.UTF_8);
    assertFalse(text.contains("private-fixture"));
    assertFalse(text.contains("/data/user"));
    assertFalse(text.contains("harness-872.apk"));
    assertArrayEquals(report.bytes(),
        AppForgeTaskLog.encode(history.read(task), installs.list(task), SOURCE, Map.of()).bytes());
    assertThrows(IOException.class, () -> AppForgeTaskLog.encode(history.read(task), List.of(
        new AppForgeHarnessInstall.Receipt(task, UUID.randomUUID(), "harness-999.apk", INPUT, "", "",
            Outcome.CANCELLED, 50, 60, "0", 0, 0, AppForgeHarnessJob.LEGACY_TARGET)), SOURCE, Map.of()));
    internal.remove("output");
    Files.write(file, BackupJson.write(internal, 16384));
    var legacy = AppForgeTaskLog.encode(history.read(task), installs.list(task), SOURCE,
        AppForgeTaskLog.approvedPlan(fs, dir, history.read(task)));
    assertFalse(BackupJson.read(legacy.bytes(), 16384).containsKey("output"));
    assertFalse(BackupJson.read(legacy.bytes(), 16384).containsKey("approvedPlan"));
  }

  @Test
  public void onlyProjectsChangesBoundToReviewAndApproval() throws Exception {
    UUID task = UUID.randomUUID();
    var dir = temp.newFolder(task.toString());
    var fs = new JvmBackupFileSystem();
    var history = new AppForgeHarnessHistory(fs, temp.getRoot());
    var fields = new java.util.TreeMap<String, Object>(Map.of(
        "inputSha", INPUT, "skill", "apk-ad-removal", "recipe", AppForgeHarnessJob.RECIPE,
        "sourcePackage", AppForgeHarnessJob.SOURCE, "targetPackage", AppForgeHarnessJob.STANDARD_TARGET,
        "resource", AppForgeHarnessJob.AD_RESOURCE, "before", true, "after", false,
        "debug", "Bearer private-fixture /data/user/0/private/path"));
    byte[] plan = BackupJson.write(fields, 4096);
    String digest = AppForgeFixturePatch.digest(plan);
    var planDir = Files.createDirectory(dir.toPath().resolve(AppForgeHarnessJob.OUTPUT_DIR));
    var planFile = Files.write(planDir.resolve(AppForgeHarnessJob.APPROVED_PLAN), plan);
    var decision = Files.writeString(dir.toPath().resolve(AppForgeHarnessJob.DECISION), "APPROVED\n" + digest);
    history.begin(task, INPUT, "apk-ad-removal", VERSION);
    history.advance(task, Phase.REVIEW, "", digest);
    assertTrue(AppForgeTaskLog.approvedPlan(fs, dir, history.read(task)).isEmpty());
    history.advance(task, Phase.BUILDING, "", "");
    history.signed(task, ARTIFACT, new AppForgeHarnessHistory.Output(AppForgeHarnessJob.STANDARD_TARGET, SIGNER));
    var signed = history.read(task);

    var report = AppForgeTaskLog.encode(signed, List.of(), SOURCE, AppForgeTaskLog.approvedPlan(fs, dir, signed));
    var exported = BackupJson.read(report.bytes(), 16384);
    assertEquals(Map.of("sha256", digest, "recipe", AppForgeHarnessJob.RECIPE,
        "sourcePackage", AppForgeHarnessJob.SOURCE, "targetPackage", AppForgeHarnessJob.STANDARD_TARGET,
        "resource", AppForgeHarnessJob.AD_RESOURCE, "before", true, "after", false), exported.get("approvedPlan"));
    assertFalse(new String(report.bytes(), StandardCharsets.UTF_8).contains("private-fixture"));

    var unverified = Map.of("errorCode", "APPFORGE_LOG_PLAN_UNVERIFIED");
    Files.writeString(decision, "CANCELLED\n" + digest);
    assertEquals(unverified, AppForgeTaskLog.approvedPlan(fs, dir, signed));
    fields.put("targetPackage", AppForgeHarnessJob.LEGACY_TARGET);
    byte[] replaced = BackupJson.write(fields, 4096);
    Files.write(planFile, replaced);
    Files.writeString(decision, "APPROVED\n" + AppForgeFixturePatch.digest(replaced));
    var recovered = AppForgeTaskLog.encode(signed, List.of(), SOURCE, AppForgeTaskLog.approvedPlan(fs, dir, signed));
    var json = BackupJson.read(recovered.bytes(), 16384);
    assertEquals(unverified, json.get("approvedPlan"));
    assertEquals("READY_TO_INSTALL", json.get("phase"));
  }

  @Test
  public void modelSourceRequiresReviewedBytesAndExportsOnlyKnownPlanner() throws Exception {
    for (String planner : List.of("deepseek", "private-provider-value")) {
      UUID task = UUID.randomUUID();
      var dir = temp.newFolder(task.toString());
      var fs = new JvmBackupFileSystem();
      var history = new AppForgeHarnessHistory(fs, temp.getRoot());
      var plan = new java.util.TreeMap<String, Object>(Map.of(
          "inputSha", INPUT, "skill", "apk-ad-removal", "recipe", AppForgeHarnessJob.RECIPE,
          "sourcePackage", AppForgeHarnessJob.SOURCE, "targetPackage", AppForgeHarnessJob.STANDARD_TARGET,
          "resource", AppForgeHarnessJob.AD_RESOURCE, "before", true, "after", false));
      plan.put("planner", planner);
      plan.put("rawModelReply", "Bearer private-reply /data/user/private");
      byte[] bytes = BackupJson.write(plan, 4096);
      String digest = AppForgeFixturePatch.digest(bytes);
      var output = Files.createDirectory(dir.toPath().resolve(AppForgeHarnessJob.OUTPUT_DIR));
      var saved = Files.write(output.resolve(AppForgeHarnessJob.APPROVED_PLAN), bytes);
      var decision = Files.writeString(dir.toPath().resolve(AppForgeHarnessJob.DECISION), "APPROVED\n" + digest);
      history.begin(task, INPUT, "apk-ad-removal", VERSION);
      history.advance(task, Phase.REVIEW, "", digest);
      history.advance(task, Phase.BUILDING, "", "");
      history.signed(task, ARTIFACT, new AppForgeHarnessHistory.Output(AppForgeHarnessJob.STANDARD_TARGET, SIGNER));
      var signed = history.read(task);
      var projected = AppForgeTaskLog.approvedPlan(fs, dir, signed);
      if (planner.equals("deepseek")) {
        assertEquals("deepseek", projected.get("planner"));
        plan.remove("planner");
        byte[] changed = BackupJson.write(plan, 4096);
        Files.write(saved, changed);
        Files.writeString(decision, "APPROVED\n" + AppForgeFixturePatch.digest(changed));
        // 替换审批文件也不能补造原审核事件中没有批准的来源。
        assertEquals(Map.of("errorCode", "APPFORGE_LOG_PLAN_UNVERIFIED"),
            AppForgeTaskLog.approvedPlan(fs, dir, signed));
      } else assertEquals(Map.of("errorCode", "APPFORGE_LOG_PLAN_UNVERIFIED"), projected);
      String exported = new String(AppForgeTaskLog.encode(signed, List.of(), SOURCE, projected).bytes(), StandardCharsets.UTF_8);
      assertFalse(exported.contains("private-provider-value"));
      assertFalse(exported.contains("private-reply"));
      assertFalse(exported.contains("rawModelReply"));
    }
  }

  @Test
  public void detailedPatchFailureKeepsApprovedPlanAndActualStagesWithoutSigningSuccess() throws Exception {
    UUID task = UUID.randomUUID();
    var dir = temp.newFolder(task.toString());
    var fs = new JvmBackupFileSystem();
    var history = new AppForgeHarnessHistory(fs, temp.getRoot());
    byte[] bytes = BackupJson.write(Map.of(
        "inputSha", INPUT, "skill", "apk-ad-removal", "recipe", AppForgeHarnessJob.RECIPE,
        "sourcePackage", AppForgeHarnessJob.SOURCE, "targetPackage", AppForgeHarnessJob.STANDARD_TARGET,
        "resource", AppForgeHarnessJob.AD_RESOURCE, "before", true, "after", false), 4096);
    String digest = AppForgeFixturePatch.digest(bytes);
    var output = Files.createDirectory(dir.toPath().resolve(AppForgeHarnessJob.OUTPUT_DIR));
    Files.write(output.resolve(AppForgeHarnessJob.APPROVED_PLAN), bytes);
    Files.writeString(dir.toPath().resolve(AppForgeHarnessJob.DECISION), "APPROVED\n" + digest);
    history.beginDetailed(task, INPUT, "apk-ad-removal", VERSION, 100);
    history.advance(task, Phase.PLAN_READY, "", digest);
    assertTrue(AppForgeTaskLog.approvedPlan(fs, dir, history.read(task)).isEmpty());
    history.advance(task, Phase.APPROVED, "", "");
    assertEquals(digest, AppForgeTaskLog.approvedPlan(fs, dir, history.read(task)).get("sha256"));
    history.advance(task, Phase.PATCHING, "", "");
    history.advance(task, Phase.FAILED, AppForgeHarnessJob.BUILD_PATCH_WRITE_FAILED, "");
    var failed = history.read(task);
    var report = AppForgeTaskLog.encode(failed, List.of(), SOURCE, AppForgeTaskLog.approvedPlan(fs, dir, failed));
    var fields = BackupJson.read(report.bytes(), 16384);
    assertEquals("FAILED", fields.get("phase"));
    assertTrue(report.canExportRecovery());
    assertEquals(digest, ((Map<?, ?>) fields.get("approvedPlan")).get("sha256"));
    assertFalse(fields.containsKey("output"));
    assertTrue(new String(report.bytes(), StandardCharsets.UTF_8).contains("PATCHING"));
    assertFalse(new String(report.bytes(), StandardCharsets.UTF_8).contains("SIGNING"));
  }

  @Test
  public void failedTaskExportsStableCodeWithoutAnInstallAttempt() throws Exception {
    UUID task = UUID.randomUUID();
    temp.newFolder(task.toString());
    var history = new AppForgeHarnessHistory(new JvmBackupFileSystem(), temp.getRoot());
    history.begin(task, INPUT, "apk-ad-removal", VERSION);
    history.advance(task, Phase.FAILED, "APPFORGE_HARNESS_FAILED", "");
    var report = AppForgeTaskLog.encode(history.read(task), List.of(), SOURCE, Map.of());
    assertEquals("FAILED", report.phase());
    assertEquals(2, report.stages());
    assertEquals(0, report.attempts());
    assertTrue(new String(report.bytes(), StandardCharsets.UTF_8).contains("APPFORGE_HARNESS_FAILED"));
    var metadata = new java.util.HashMap<String, Object>(SOURCE);
    metadata.put("nativeLibraryAbis", List.of("arm64-v8a", "x86_64"));
    var abiReport = AppForgeTaskLog.encode(history.read(task), List.of(), metadata, Map.of());
    var input = (Map<?, ?>) BackupJson.read(abiReport.bytes(), 16384).get("input");
    assertEquals(List.of("arm64-v8a", "x86_64"), input.get("nativeLibraryAbis"));
    metadata.put("nativeLibraryAbis", List.of("/data/user/private"));
    assertThrows(IOException.class,
        () -> AppForgeTaskLog.encode(history.read(task), List.of(), metadata, Map.of()));
  }

  @Test
  public void labelApprovalAndAdApprovalKeepSeparateTargetsAndTypes() throws Exception {
    UUID task = UUID.randomUUID();
    var dir = temp.newFolder(task.toString());
    var fs = new JvmBackupFileSystem();
    var history = new AppForgeHarnessHistory(fs, temp.getRoot());
    var label = AppForgeHarnessJob.Change.LABEL;
    var ad = AppForgeHarnessJob.Change.AD;
    byte[] plan = BackupJson.write(Map.of("inputSha", INPUT, "skill", label.skill, "recipe", label.recipe,
        "sourcePackage", AppForgeHarnessJob.SOURCE, "targetPackage", label.target(),
        "resource", label.resource, "before", label.before, "after", label.after), 4096);
    String digest = AppForgeFixturePatch.digest(plan);
    var output = Files.createDirectory(dir.toPath().resolve(AppForgeHarnessJob.OUTPUT_DIR));
    Files.write(output.resolve(AppForgeHarnessJob.APPROVED_PLAN), plan);
    Files.writeString(dir.toPath().resolve(AppForgeHarnessJob.DECISION), "APPROVED\n" + digest);
    history.begin(task, INPUT, label.skill, VERSION);
    history.advance(task, Phase.REVIEW, "", digest);
    history.advance(task, Phase.BUILDING, "", "");
    history.signed(task, ARTIFACT, new AppForgeHarnessHistory.Output(label.target(), SIGNER));
    var projected = AppForgeTaskLog.approvedPlan(fs, dir, history.read(task));
    assertEquals("AppForge Renamed Fixture", projected.get("after"));
    assertEquals(AppForgeHarnessJob.LABEL_TARGET, projected.get("targetPackage"));
    assertFalse(label.matches(label.recipe, AppForgeHarnessJob.STANDARD_TARGET, label.resource, label.before, label.after));
    assertFalse(label.matches(label.recipe, label.target(), label.resource, true, false));
    assertFalse(ad.matches(ad.recipe, label.target(), ad.resource, true, false));
    assertTrue(ad.matches(ad.recipe, AppForgeHarnessJob.LEGACY_TARGET, ad.resource, true, false));
  }

  @Test
  public void replanLogBindsTheApprovedPlanToItsFailedPredecessor() throws Exception {
    UUID previous = UUID.randomUUID();
    UUID task = UUID.randomUUID();
    temp.newFolder(previous.toString());
    var dir = temp.newFolder(task.toString());
    var fs = new JvmBackupFileSystem();
    var history = new AppForgeHarnessHistory(fs, temp.getRoot());
    var plan = new java.util.HashMap<>(Map.of(
        "inputSha", INPUT, "skill", "apk-ad-removal", "recipe", AppForgeHarnessJob.RECIPE,
        "sourcePackage", AppForgeHarnessJob.SOURCE, "targetPackage", AppForgeHarnessJob.STANDARD_TARGET,
        "resource", AppForgeHarnessJob.AD_RESOURCE, "before", true, "after", false));
    plan.put("planner", "deepseek");
    plan.put("replanOf", previous.toString());
    plan.put("previousFailure", AppForgeHarnessJob.BUILD_REBUILD_FAILED);
    byte[] bytes = BackupJson.write(plan, 4096);
    String digest = AppForgeFixturePatch.digest(bytes);
    var output = Files.createDirectory(dir.toPath().resolve(AppForgeHarnessJob.OUTPUT_DIR));
    Files.write(output.resolve(AppForgeHarnessJob.APPROVED_PLAN), bytes);
    Files.writeString(dir.toPath().resolve(AppForgeHarnessJob.DECISION), "APPROVED\n" + digest);
    history.begin(task, INPUT, "apk-ad-removal", VERSION);
    history.advance(task, Phase.REVIEW, "", digest);
    history.advance(task, Phase.BUILDING, "", "");
    assertEquals(Map.of("errorCode", "APPFORGE_LOG_PLAN_UNVERIFIED"),
        AppForgeTaskLog.approvedPlan(fs, dir, history.read(task)));

    history.begin(previous, INPUT, "apk-ad-removal", VERSION);
    history.advance(previous, Phase.REVIEW, "", "c".repeat(64));
    history.advance(previous, Phase.BUILDING, "", "");
    history.advance(previous, Phase.FAILED, AppForgeHarnessJob.BUILD_REBUILD_FAILED, "");
    var projected = AppForgeTaskLog.approvedPlan(fs, dir, history.read(task));
    assertEquals(previous.toString(), projected.get("replanOf"));
    assertEquals(AppForgeHarnessJob.BUILD_REBUILD_FAILED, projected.get("previousFailure"));
  }

  @Test
  public void failedBuildExportsVerifiedApprovalWithoutAnInstallableArtifact() throws Exception {
    UUID task = UUID.randomUUID();
    var dir = temp.newFolder(task.toString());
    var fs = new JvmBackupFileSystem();
    var history = new AppForgeHarnessHistory(fs, temp.getRoot());
    byte[] original = {1, 2, 3, 4};
    String inputSha = AppForgeFixturePatch.digest(original);
    byte[] plan = BackupJson.write(Map.of(
        "inputSha", inputSha, "skill", "apk-ad-removal", "recipe", AppForgeHarnessJob.RECIPE,
        "sourcePackage", AppForgeHarnessJob.SOURCE, "targetPackage", AppForgeHarnessJob.STANDARD_TARGET,
        "resource", AppForgeHarnessJob.AD_RESOURCE, "before", true, "after", false,
        "debug", "/data/user/private"), 4096);
    String digest = AppForgeFixturePatch.digest(plan);
    var output = Files.createDirectory(dir.toPath().resolve(AppForgeHarnessJob.OUTPUT_DIR));
    var planFile = Files.write(output.resolve(AppForgeHarnessJob.APPROVED_PLAN), plan);
    history.begin(task, inputSha, "apk-ad-removal", VERSION);
    history.advance(task, Phase.REVIEW, "", digest);
    history.advance(task, Phase.BUILDING, "", "");
    assertTrue(AppForgeTaskLog.approvedPlan(fs, dir, history.read(task)).isEmpty());

    Files.writeString(dir.toPath().resolve(AppForgeHarnessJob.DECISION), "APPROVED\n" + digest);
    history.advance(task, Phase.FAILED, AppForgeHarnessJob.BUILD_REBUILD_FAILED, "");
    var failed = history.read(task);
    var report = AppForgeTaskLog.encode(failed, List.of(), SOURCE, AppForgeTaskLog.approvedPlan(fs, dir, failed));
    var fields = BackupJson.read(report.bytes(), 16384);
    assertEquals("FAILED", fields.get("phase"));
    assertEquals(digest, ((Map<?, ?>) fields.get("approvedPlan")).get("sha256"));
    assertFalse(fields.containsKey(AppForgeHarnessHistory.OUTPUT));
    assertEquals(List.of(), fields.get("installationAttempts"));
    assertFalse(new String(report.bytes(), StandardCharsets.UTF_8).contains("/data/user"));
    var recovery = AppForgeTaskLog.recovery(report, original);
    assertEquals(recovery.sha(), AppForgeTaskLog.recovery(report, original).sha());
    assertEquals(inputSha, recovery.inputSha());
    try (var zip = new java.util.zip.ZipInputStream(new java.io.ByteArrayInputStream(recovery.bytes()))) {
      assertEquals("original.apk", zip.getNextEntry().getName());
      assertArrayEquals(original, zip.readAllBytes());
      assertEquals("task-log.json", zip.getNextEntry().getName());
      assertArrayEquals(report.bytes(), zip.readAllBytes());
      assertNull(zip.getNextEntry());
    }
    assertEquals("APPFORGE_RECOVERY_INPUT_CHANGED", assertThrows(IOException.class,
        () -> AppForgeTaskLog.recovery(report, new byte[] {1, 2, 3, 5})).getMessage());
    Files.writeString(planFile, "{}");
    var rejected = AppForgeTaskLog.approvedPlan(fs, dir, failed);
    assertEquals(Map.of("errorCode", "APPFORGE_LOG_PLAN_UNVERIFIED"), rejected);
    var unverified = AppForgeTaskLog.encode(failed, List.of(), SOURCE, rejected);
    assertEquals("APPFORGE_RECOVERY_UNAVAILABLE", assertThrows(IOException.class,
        () -> AppForgeTaskLog.recovery(unverified, original)).getMessage());
  }

  @Test
  public void reportsKnownStageIntervalsAndOmitsClockRollbackAndInterruption() throws Exception {
    var task = new Task(UUID.randomUUID(), INPUT, "apk-ad-removal", "", List.of(
        new Event(Phase.ANALYZING, 100, "", ""), new Event(Phase.REVIEW, 160, "", "c".repeat(64)),
        new Event(Phase.BUILDING, 150, "", ""), new Event(Phase.INTERRUPTED, 400, "", "")), null);
    var legacySource = new java.util.HashMap<>(SOURCE);
    legacySource.remove("origin");
    var report = AppForgeTaskLog.encode(task, List.of(), legacySource, Map.of());
    var json = BackupJson.read(report.bytes(), 16384);
    assertFalse(json.containsKey("skillVersion"));
    assertFalse(((Map<?, ?>) json.get("input")).containsKey("origin"));
    var stages = (List<?>) json.get("stages");
    assertEquals(60L, ((Map<?, ?>) stages.get(0)).get("durationToNextMs"));
    for (int i = 1; i < stages.size(); i++)
      assertFalse(((Map<?, ?>) stages.get(i)).containsKey("durationToNextMs"));
  }

  @Test
  public void sourceSnapshotMustMatchTaskAndInputDigest() throws Exception {
    UUID id = UUID.randomUUID();
    var root = temp.newFolder().toPath();
    Files.write(root.resolve("task.json"), BackupJson.write(Map.of("taskId", id.toString(), "sha256", INPUT), 4096));
    assertEquals(INPUT, AppForgeApkStore.boundMetadata(root, id, INPUT).get("sha256"));
    assertThrows(IOException.class, () -> AppForgeApkStore.boundMetadata(root, id, ARTIFACT));
    assertThrows(IOException.class, () -> AppForgeApkStore.boundMetadata(root, UUID.randomUUID(), INPUT));
  }
}
