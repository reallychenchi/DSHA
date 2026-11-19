package com.deepseekharness.app.appforge;

import android.content.Context;
import androidx.annotation.RequiresApi;
import com.deepseekharness.app.appforge.AppForgeHarnessInstall.RuntimeResult;
import com.deepseekharness.app.backup.BackupJson;
import com.deepseekharness.app.util.AppForgeApkIntegrity;
import com.deepseekharness.app.util.AppForgeFixturePatch;
import com.deepseekharness.app.util.AppForgeStructuredPlan;
import com.deepseekharness.app.util.AppForgeStructuredRecipe;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.LinkOption;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.TreeMap;
import java.util.UUID;

/** 通用草稿只读取已签名任务；设备文件和完整补丁前置条件不会进入导出。 */
@RequiresApi(30)
final class AppForgeStructuredSkillComposer {
  private final Context context;
  AppForgeStructuredSkillComposer(Context context) { this.context = context.getApplicationContext(); }

  AppForgeSkillComposer.Draft compose(UUID task) throws Exception {
    var base = new AppForgeHarnessJob(context);
    var general = new AppForgeGeneralJob(context);
    var artifact = general.signedArtifact(task);
    var plan = general.approved(task);
    Path directory = base.task(task), output = directory.resolve(AppForgeHarnessJob.OUTPUT_DIR);
    var metadata = AppForgeApkStore.boundMetadata(directory, task, plan.inputSha());
    byte[] planBytes = small(output.resolve(AppForgeHarnessJob.APPROVED_PLAN), AppForgeStructuredPlan.LIMIT);
    if (!plan.equals(AppForgeStructuredPlan.read(planBytes, metadata))) throw mismatch();
    if (!(metadata.get("signerSha256") instanceof List<?> signers) || signers.size() != 1 || !(signers.get(0) instanceof String signer))
      throw new IOException("APPFORGE_DRAFT_SIGNER_UNSUPPORTED");
    Path original = directory.resolve("input/base.apk"), unsigned = output.resolve("unsigned.apk"), signed = output.resolve("signed.apk");
    if (!AppForgeApkIntegrity.hash(original, AppForgeApkIntegrity.MAX_APK_BYTES).equals(plan.inputSha())) throw mismatch();
    String outputSigner = AppForgeSigning.verifyGeneralDraftSource(original, signer, unsigned, signed, plan.sourcePackage(), plan.versionCode());
    var history = base.readHistory(task);
    if (history.output() == null || !outputSigner.equals(history.output().signerSha256())
        || !artifact.sha().equals(AppForgeApkIntegrity.hash(signed, AppForgeApkIntegrity.MAX_APK_BYTES))
        || !AppForgeApkIntegrity.hash(original, AppForgeApkIntegrity.MAX_APK_BYTES).equals(plan.inputSha())) throw mismatch();
    var receipt = new AppForgeHarnessInstall(context).currentForRuntime(task);
    return render(metadata, planBytes, AppForgeSkillComposer.observationForArtifact(receipt, plan.targetPackage(), artifact.sha()));
  }

  static AppForgeSkillComposer.Draft render(Map<String, ?> metadata, byte[] planBytes, RuntimeResult observation) throws IOException {
    var plan = AppForgeStructuredPlan.read(planBytes, metadata);
    if (!(metadata.get("signerSha256") instanceof List<?> signers) || signers.size() != 1 || !(signers.get(0) instanceof String signer))
      throw new IOException("APPFORGE_DRAFT_SIGNER_UNSUPPORTED");
    var fields = BackupJson.read(planBytes, AppForgeStructuredPlan.LIMIT);
    @SuppressWarnings("unchecked") var patch = (Map<String, Object>) fields.get("patch");
    @SuppressWarnings("unchecked") var changes = (List<Map<String, Object>>) patch.get("changes");
    var operations = new ArrayList<Map<String, Object>>();
    for (var change : changes) {
      @SuppressWarnings("unchecked") var facts = (Map<String, Object>) change.get("precondition");
      String kind = BackupJson.string(facts, "kind");
      var selector = new TreeMap<String, String>();
      for (String key : kind.equals("boolean-method") ? List.of("classDescriptor", "method") : List.of("name", "qualifier"))
        selector.put(key, BackupJson.string(facts, key));
      operations.add(new TreeMap<>(Map.of("type", kind, "selector", selector, "from", change.get("before"), "to", change.get("after"))));
    }
    String operationsSha = AppForgeFixturePatch.digest(BackupJson.write(Map.of("operations", operations), AppForgeStructuredRecipe.LIMIT));
    String id = AppForgeStructuredRecipe.GENERATED_PREFIX + plan.inputSha().substring(0, 12) + "-" + operationsSha.substring(0, 12);
    var recipe = new TreeMap<String, Object>();
    recipe.put("schemaVersion", 2); recipe.put("executor", AppForgeStructuredRecipe.EXECUTOR);
    recipe.put("id", id); recipe.put("title", "Apply verified APK changes");
    recipe.put("target", new TreeMap<>(Map.of("packageName", plan.sourcePackage(), "versionCodes", List.of(plan.versionCode()),
        "originalSignerSha256", signer, "apkSha256", plan.inputSha(), "apkStructure", "single-apk")));
    recipe.put("operations", operations);
    recipe.put("requiredTools", List.of("jadx", "apktool", "aapt2", "apksig"));
    recipe.put("toolVersions", new TreeMap<>(AppForgeToolchain.RECIPE_TOOL_VERSIONS));
    var validation = new TreeMap<String, Object>(Map.of("buildSigned", true, "testedDevices", observation == null ? 0 : 1,
        "effectVerified", observation == RuntimeResult.EFFECT_PASSED));
    if (observation != null) validation.put("manualObservation", observation.name());
    recipe.put("validation", validation);
    String json = AppForgeSkillComposer.recipeJson(recipe);
    String skill = """
        ---
        name: %s
        description: Apply reviewed structured changes to an exact authorized APK through AppForge managed tools.
        ---

        Executor: %s

        Match the Recipe to the installed package, version, original signer and exact APK digest.
        Load this enabled Skill and rescan the staged APK with appforge_analyze_apk.
        Match every logical selector and its original value exactly; stop on any mismatch.
        Show the new plan and wait for explicit approval before appforge_build_apk.
        Use the local host signer and Android installer, preserving the original app.
        Check launch and compare the requested changes and unrelated features on the device.
        This Recipe can be replayed locally without a model request; APKs and device paths are excluded.
        Tool versions are Recipe metadata, not per-tool historical execution receipts.
        """.formatted(id, AppForgeStructuredRecipe.EXECUTOR);
    var draft = new AppForgeSkillComposer.Draft(skill, json, observation, new AppForgeSkillComposer.Edits("", ""), null,
        "recipes/" + id + ".json");
    AppForgeSkillComposer.scan(draft.files(AppForgeSkillComposer.Format.COMBINED));
    return draft;
  }

  private static byte[] small(Path path, int maximum) throws IOException {
    if (!Files.isRegularFile(path, LinkOption.NOFOLLOW_LINKS)) throw mismatch();
    long size = Files.size(path);
    if (size > maximum) throw mismatch();
    try (var input = new java.io.DataInputStream(Files.newInputStream(path, LinkOption.NOFOLLOW_LINKS))) {
      byte[] bytes = new byte[(int) size]; input.readFully(bytes);
      if (input.read() != -1) throw mismatch();
      return bytes;
    }
  }
  private static IOException mismatch() { return new IOException("APPFORGE_DRAFT_EVIDENCE_MISMATCH"); }
}
