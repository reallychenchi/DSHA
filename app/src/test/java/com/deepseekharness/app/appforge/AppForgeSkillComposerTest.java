package com.deepseekharness.app.appforge;

import static org.junit.Assert.*;

import com.deepseekharness.app.appforge.AppForgeHarnessInstall.Outcome;
import com.deepseekharness.app.appforge.AppForgeHarnessInstall.Receipt;
import com.deepseekharness.app.appforge.AppForgeHarnessInstall.RuntimeCheck;
import com.deepseekharness.app.appforge.AppForgeHarnessInstall.RuntimeResult;
import com.deepseekharness.app.backup.BackupJson;
import com.deepseekharness.app.skills.SkillZip;
import com.deepseekharness.app.util.SensitiveData;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import org.junit.Test;

public class AppForgeSkillComposerTest {
  @Test
  public void modelFactsExcludeTaskIdentityInputDigestsAndExistingUserNotes() throws Exception {
    UUID task = UUID.randomUUID();
    var draft = AppForgeSkillComposer.render("a".repeat(64), "b".repeat(64), RuntimeResult.EFFECT_PASSED)
        .withEdits(new AppForgeSkillComposer.Edits("private-old-notes", "Old manual title"));
    var seed = AppForgeSkillComposer.modelSeed(task, draft);
    assertFalse(seed.factsJson().contains(task.toString()));
    assertFalse(seed.factsJson().contains("a".repeat(64)));
    assertFalse(seed.factsJson().contains("b".repeat(64)));
    assertFalse(seed.factsJson().contains("private-old-notes"));
    assertFalse(seed.factsJson().contains("Old manual title"));
    var facts = BackupJson.read(seed.factsJson().getBytes(StandardCharsets.UTF_8), 16384);
    assertTrue(facts.containsKey("recipeToolVersions"));
    assertEquals("EFFECT_PASSED", ((Map<?, ?>) facts.get("validation")).get("manualObservation"));
    var generated = draft.withEdits(new AppForgeSkillComposer.Edits("Review approval, preserve the original.", "Model title", seed.factsSha()));
    assertTrue(generated.edits().fromModel());
    assertTrue(generated.files(AppForgeSkillComposer.Format.SKILL).get("SKILL.md").contains("## DeepSeek notes"));
    var oldRecipe = BackupJson.read(draft.recipe().getBytes(StandardCharsets.UTF_8), 16384);
    var newRecipe = BackupJson.read(generated.recipe().getBytes(StandardCharsets.UTF_8), 16384);
    oldRecipe.remove("title"); newRecipe.remove("title");
    assertEquals(oldRecipe, newRecipe);
    var manual = generated.withEdits(new AppForgeSkillComposer.Edits("Edited by the user.", "User title"));
    assertFalse(manual.edits().fromModel());
    assertTrue(manual.files(AppForgeSkillComposer.Format.SKILL).get("SKILL.md").contains("## User notes"));
  }

  @Test
  public void modelSeedRejectsChangedVerificationFactsEditsAndSpoofedPayload() throws Exception {
    UUID task = UUID.randomUUID();
    var draft = AppForgeSkillComposer.render("a".repeat(64), "b".repeat(64));
    var original = AppForgeSkillComposer.modelSeed(task, draft);
    AppForgeSkillComposer.requireSameSeed(original, AppForgeSkillComposer.modelSeed(task, draft));
    var verified = AppForgeSkillComposer.modelSeed(task, AppForgeSkillComposer.render("a".repeat(64), "b".repeat(64), RuntimeResult.EFFECT_PASSED));
    var edited = AppForgeSkillComposer.modelSeed(task, draft.withEdits(new AppForgeSkillComposer.Edits("New user notes.", "")));
    var spoofed = new AppForgeSkillComposer.ModelSeed(task, draft, "{\"extra\":\"private-notes\"}", original.factsSha());
    for (var changed : List.of(verified, edited, spoofed))
      assertThrows(IOException.class, () -> AppForgeSkillComposer.requireSameSeed(original, changed));
    assertThrows(IOException.class, () -> draft.withEdits(new AppForgeSkillComposer.Edits("Text", "Title", "invalid")));
    assertThrows(IOException.class, () -> draft.withEdits(new AppForgeSkillComposer.Edits("", "Title", original.factsSha())));
  }

  @Test
  public void userNotesChangeSkillExportAndDryRunWithoutChangingRecipeEvidence() throws Exception {
    var format = AppForgeSkillComposer.Format.COMBINED;
    var base = AppForgeSkillComposer.render("a".repeat(64), "b".repeat(64),
        AppForgeHarnessInstall.RuntimeResult.EFFECT_PASSED);
    var edited = base.withEdits(new AppForgeSkillComposer.Edits(
        "Compare both article views.\r\nKeep the original app.", "Compare fixture banners"));

    assertEquals("Compare both article views.\nKeep the original app.", edited.edits().notes());
    var generated = BackupJson.read(base.recipe().getBytes(StandardCharsets.UTF_8), 16 * 1024);
    var changed = BackupJson.read(edited.recipe().getBytes(StandardCharsets.UTF_8), 16 * 1024);
    assertEquals("Compare fixture banners", changed.remove("title"));
    generated.remove("title");
    assertEquals(generated, changed);
    assertEquals(base.manualObservation(), edited.manualObservation());
    assertTrue(edited.files(format).get("SKILL.md").contains("## User notes\n\n" + edited.edits().notes()));
    assertArrayEquals(base.zip(format), base.withEdits(new AppForgeSkillComposer.Edits("", "")).zip(format));
    assertNotEquals(AppForgePublishPlan.dryRun(base, format, "1.0.0").zipSha(),
        AppForgePublishPlan.dryRun(edited, format, "1.0.0").zipSha());
  }

  @Test
  public void userNotesMustPassSizeAndSensitiveContentChecks() throws Exception {
    var base = AppForgeSkillComposer.render("a".repeat(64), "b".repeat(64));
    assertEquals("APPFORGE_DRAFT_EDIT_FORMAT", assertThrows(IOException.class, () -> base.withEdits(
        new AppForgeSkillComposer.Edits("字".repeat(AppForgeSkillComposer.MAX_NOTES_BYTES), ""))).getMessage());
    assertEquals("APPFORGE_DRAFT_SENSITIVE", assertThrows(IOException.class,
        () -> base.withEdits(new AppForgeSkillComposer.Edits("Copy from /data/user/0/private-file", ""))).getMessage());
    assertEquals("APPFORGE_DRAFT_SENSITIVE", assertThrows(IOException.class,
        () -> base.withEdits(new AppForgeSkillComposer.Edits("", "Cookie: session=fixture"))).getMessage());
  }
  @Test
  public void generatesImportableCombinedZipWithNoRuntimeClaim() throws Exception {
    String signer = "a".repeat(64), input = "b".repeat(64);
    var draft = AppForgeSkillComposer.render(signer, input);
    var format = AppForgeSkillComposer.Format.COMBINED;
    byte[] archive = draft.zip(format);
    assertArrayEquals(archive, AppForgeSkillComposer.render(signer, input).zip(format));
    var preview = SkillZip.inspect(archive);
    assertEquals("appforge-owned-ad-recipe", preview.document().name);
    assertEquals(List.of("SKILL.md", "recipes/owned-fixture-ad-off.json"), preview.files());
    var parsed = AppForgeRecipe.parse(draft.recipe().getBytes(StandardCharsets.UTF_8));
    assertEquals(AppForgeRecipe.Match.EXACT,
        parsed.match(AppForgeHarnessJob.SOURCE, 1, List.of(signer), input));
    assertTrue(draft.recipe().contains("\"adGoneVerified\": false"));
    assertTrue(draft.recipe().contains("\"testedDevices\": 0"));
    assertEquals(1, draft.files(AppForgeSkillComposer.Format.SKILL).size());
    assertEquals(1, draft.files(AppForgeSkillComposer.Format.RECIPE).size());
  }

  @Test
  public void renameDraftMatchesOnlyItsApprovedOperationAndPublishesSeparateEvidence() throws Exception {
    String signer = "a".repeat(64), input = "b".repeat(64);
    var change = AppForgeHarnessJob.Change.LABEL;
    var draft = AppForgeSkillComposer.render(signer, input, RuntimeResult.EFFECT_PASSED, change);
    var format = AppForgeSkillComposer.Format.COMBINED;
    var files = List.of("SKILL.md", "recipes/owned-fixture-label.json");
    assertEquals(files, SkillZip.inspect(draft.zip(format)).files());
    var plan = AppForgePublishPlan.dryRun(draft, format, "1.0.0");
    assertEquals("appforge-owned-label-recipe", plan.slug());
    assertEquals(files, List.copyOf(plan.digests().keySet()));
    var recipe = AppForgeRecipe.parse(draft.recipe().getBytes(StandardCharsets.UTF_8));
    assertEquals(change, recipe.change());
    assertEquals(AppForgeRecipe.Match.EXACT, recipe.match(AppForgeHarnessJob.SOURCE, 1, List.of(signer), input));
    assertEquals(AppForgeRecipe.Match.INPUT_MISMATCH,
        recipe.match(AppForgeHarnessJob.SOURCE, 1, List.of(signer), "c".repeat(64)));
    assertThrows(IOException.class, () -> AppForgeRecipe.parse(
        draft.recipe().replace(change.after.toString(), "Unapproved label").getBytes(StandardCharsets.UTF_8)));
    assertTrue(draft.recipe().contains("\"labelVerified\": true"));
    assertFalse(draft.recipe().contains("adGoneVerified"));
  }

  @Test
  public void exportsOnlyManualEvidenceForTheExactSignedArtifact() throws Exception {
    String signer = "a".repeat(64), input = "b".repeat(64), output = "c".repeat(64);
    UUID task = UUID.randomUUID(), attempt = UUID.randomUUID();
    var check = new RuntimeCheck(RuntimeResult.EFFECT_PASSED, 123456789);
    var receipt = new Receipt(task, attempt, "harness-1.apk", output, "", output,
        Outcome.INSTALLED, 1, 2, "-1", 0, 2, AppForgeHarnessJob.STANDARD_TARGET, check);
    var observation = AppForgeSkillComposer.observationForArtifact(receipt, receipt.targetPackage(), output);
    assertEquals(RuntimeResult.EFFECT_PASSED, observation);
    assertNull(AppForgeSkillComposer.observationForArtifact(receipt, AppForgeHarnessJob.LEGACY_TARGET, output));
    assertNull(AppForgeSkillComposer.observationForArtifact(receipt, receipt.targetPackage(), input));
    assertNull(AppForgeSkillComposer.observationForArtifact(null, receipt.targetPackage(), output));

    for (var result : RuntimeResult.values()) {
      var draft = AppForgeSkillComposer.render(signer, input, result);
      var json = BackupJson.read(draft.recipe().getBytes(StandardCharsets.UTF_8), 16 * 1024);
      assertEquals(Map.of("manualObservation", result.name(), "testedDevices", 1L,
          "buildSigned", true, "adGoneVerified", result == RuntimeResult.EFFECT_PASSED), json.get("validation"));
      assertFalse(draft.recipe().contains(attempt.toString()));
      assertFalse(draft.recipe().contains(Long.toString(check.recordedAt())));
      assertEquals(List.of("SKILL.md", "recipes/owned-fixture-ad-off.json"),
          SkillZip.inspect(draft.zip(AppForgeSkillComposer.Format.COMBINED)).files());
    }
  }

  @Test
  public void rejectsSecretPrivatePathAndUnexpectedFile() throws Exception {
    assertThrows(IOException.class, () -> AppForgeSkillComposer.scan(Map.of("base.apk", "fixture")));
    assertThrows(IOException.class, () -> AppForgeSkillComposer.scan(Map.of("SKILL.md", "/root/secret.md")));
    assertThrows(IOException.class, () -> AppForgeSkillComposer.scan(Map.of("SKILL.md", "Cookie: session=fixture")));
    String known = "fixture-known-secret-for-tests";
    SensitiveData.registerKnownSecret(known);
    try {
      assertThrows(IOException.class, () -> AppForgeSkillComposer.scan(Map.of("SKILL.md", known)));
    } finally {
      SensitiveData.forgetKnownSecret(known);
    }
  }
}
