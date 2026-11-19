package com.deepseekharness.app.appforge;

import static org.junit.Assert.*;
import com.deepseekharness.app.backup.BackupJson;
import com.deepseekharness.app.util.AppForgeStructuredPlan;
import com.deepseekharness.app.util.AppForgeStructuredRecipe;
import com.deepseekharness.app.util.SkillDocument;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import org.junit.Test;

public class AppForgeStructuredSkillComposerTest {
  private static final String SHA = "a".repeat(64);
  private static Map<String, Object> metadata() {
    return new LinkedHashMap<>(Map.of("packageName", "org.example.reader", "versionCode", 7,
        "sha256", SHA, "signerSha256", List.of("b".repeat(64))));
  }
  private static byte[] plan() throws IOException {
    var facts = Map.of("kind", "boolean-method", "value", true, "supported", true,
        "classDescriptor", "Lorg/example/Reader;", "method", "showSponsoredCard()Z", "fileSha256", SHA,
        "methodSha256", SHA, "file", "/root/private/decoded/Reader.smali");
    var patch = Map.of("schema", 2, "inputSha256", SHA, "sourcePackage", "org.example.reader", "analysisSha256", SHA,
        "identity", Map.of("sourcePackage", "org.example.reader", "targetPackage", "org.example.reader.appforge", "manifestSha256", SHA),
        "changes", List.of(Map.of("candidateId", SHA, "before", true, "after", false, "precondition", facts)));
    var fields = new LinkedHashMap<String, Object>();
    fields.putAll(Map.of("schema", 2, "recipe", AppForgeStructuredPlan.RECIPE, "skill", AppForgeStructuredPlan.SKILL,
        "planner", "deepseek", "sourcePackage", "org.example.reader", "targetPackage", "org.example.reader.appforge",
        "versionCode", 7, "inputSha", SHA, "skillSha", SHA, "payloadSha", SHA));
    fields.putAll(Map.of("analysisSha", SHA, "replansUsed", 0, "patch", patch,
        "selections", List.of(Map.of("candidateId", SHA, "after", false))));
    return BackupJson.write(fields, AppForgeStructuredPlan.LIMIT);
  }

  @Test public void portableDraftOmitsTaskPathsAndTransientBindingsAndIsDeterministic() throws Exception {
    var draft = AppForgeStructuredSkillComposer.render(metadata(), plan(), AppForgeHarnessInstall.RuntimeResult.EFFECT_PASSED);
    assertTrue(draft.structured());
    var recipe = AppForgeStructuredRecipe.read(draft.recipe().getBytes(StandardCharsets.UTF_8));
    assertEquals(7L, recipe.versions().get(0).longValue());
    assertEquals(false, recipe.operations().get(0).after());
    assertEquals("showSponsoredCard()Z", recipe.operations().get(0).selector().get("method"));
    assertTrue(AppForgeStructuredRecipe.generatedPath(draft.recipePath()));
    assertEquals(recipe.id(), SkillDocument.parse(draft.skill().getBytes(StandardCharsets.UTF_8)).name);
    for (String forbidden : List.of("/root/", "candidateId", "analysisSha", "payloadSha", "fileSha256", "methodSha256"))
      assertFalse(forbidden, draft.recipe().contains(forbidden));
    assertArrayEquals(draft.zip(AppForgeSkillComposer.Format.COMBINED),
        AppForgeStructuredSkillComposer.render(metadata(), plan(), AppForgeHarnessInstall.RuntimeResult.EFFECT_PASSED)
            .zip(AppForgeSkillComposer.Format.COMBINED));
  }

  @Test public void editsPreservePortableOperationsAndModelFactsExcludeNotesAndOriginalSigner() throws Exception {
    var base = AppForgeStructuredSkillComposer.render(metadata(), plan(), AppForgeHarnessInstall.RuntimeResult.EFFECT_PASSED);
    var edited = base.withEdits(new AppForgeSkillComposer.Edits("Keep the article available.", "Reader verified plan"));
    assertEquals(base.recipePath(), edited.recipePath());
    assertEquals(AppForgeStructuredRecipe.read(base.recipe().getBytes(StandardCharsets.UTF_8)).operations(),
        AppForgeStructuredRecipe.read(edited.recipe().getBytes(StandardCharsets.UTF_8)).operations());
    var seed = AppForgeSkillComposer.modelSeed(UUID.randomUUID(), edited);
    var facts = BackupJson.read(seed.factsJson().getBytes(StandardCharsets.UTF_8), 16384);
    assertEquals(2L, facts.get("schemaVersion"));
    assertEquals("org.example.reader", facts.get("sourcePackage"));
    assertFalse(seed.factsJson().contains("Keep the article"));
    assertFalse(seed.factsJson().contains("b".repeat(64)));
    assertFalse(seed.factsJson().contains("/root/"));
    assertThrows(IOException.class, () -> edited.withEdits(new AppForgeSkillComposer.Edits("Read /data/user/0/private", "Reader")));
  }

  @Test public void observationsMustComeFromTheCurrentTaskAndUnknownMultiSignerInputsCannotBePublishedAsVerified() throws Exception {
    for (var observation : java.util.Arrays.asList(null, AppForgeHarnessInstall.RuntimeResult.STARTED,
        AppForgeHarnessInstall.RuntimeResult.EFFECT_FAILED, AppForgeHarnessInstall.RuntimeResult.EFFECT_PASSED)) {
      var draft = AppForgeStructuredSkillComposer.render(metadata(), plan(), observation);
      var recipe = BackupJson.read(draft.recipe().getBytes(StandardCharsets.UTF_8), 16384);
      var validation = (Map<?, ?>) recipe.get("validation");
      assertEquals(observation == null ? 0L : 1L, validation.get("testedDevices"));
      assertEquals(observation == AppForgeHarnessInstall.RuntimeResult.EFFECT_PASSED, validation.get("effectVerified"));
    }
    var multiple = metadata(); multiple.put("signerSha256", List.of(SHA, "b".repeat(64)));
    assertThrows(IOException.class, () -> AppForgeStructuredSkillComposer.render(multiple, plan(), null));
  }
}
