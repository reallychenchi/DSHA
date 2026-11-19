package com.deepseekharness.app.util;

import static org.junit.Assert.*;
import com.deepseekharness.app.backup.BackupJson;
import java.io.IOException;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import org.junit.Test;

public class AppForgeStructuredPlanTest {
  private static final String SHA = "a".repeat(64);
  private static Map<String, Object> snapshot() { return Map.of("packageName", "org.example.reader", "versionCode", 7, "sha256", SHA); }
  private static Map<String, Object> plan() {
    var fact = Map.of("kind", "boolean-method", "value", true, "supported", true, "classDescriptor", "Lorg/example/Reader;",
        "method", "showSponsoredCard()Z", "fileSha256", SHA, "methodSha256", SHA);
    var change = Map.of("candidateId", SHA, "before", true, "after", false, "precondition", fact);
    var patch = Map.of("schema", 2, "inputSha256", SHA, "sourcePackage", "org.example.reader", "analysisSha256", SHA,
        "identity", Map.of("sourcePackage", "org.example.reader", "targetPackage", "org.example.reader.appforge", "manifestSha256", SHA),
        "changes", List.of(change));
    var result = new LinkedHashMap<String, Object>();
    result.putAll(Map.of("schema", 2, "recipe", AppForgeStructuredPlan.RECIPE, "skill", AppForgeStructuredPlan.SKILL,
        "planner", "deepseek", "sourcePackage", "org.example.reader", "targetPackage", "org.example.reader.appforge",
        "versionCode", 7, "inputSha", SHA, "skillSha", SHA, "payloadSha", SHA));
    result.put("analysisSha", SHA); result.put("replansUsed", 0); result.put("patch", patch);
    result.put("selections", List.of(Map.of("candidateId", SHA, "after", false)));
    return result;
  }
  private static AppForgeStructuredPlan read(Map<String, Object> value) throws IOException {
    return AppForgeStructuredPlan.read(BackupJson.write(value, AppForgeStructuredPlan.LIMIT), snapshot());
  }
  @Test public void versionSevenAndMethodChangeAreBoundToNativeSnapshot() throws Exception {
    var source = plan(); var result = read(source);
    assertEquals(7, result.versionCode());
    assertEquals("org.example.reader.appforge", result.targetPackage());
    assertEquals(false, result.changes().get(0).after());
    assertEquals(AppForgeFixturePatch.digest(BackupJson.write(source, AppForgeStructuredPlan.LIMIT)), result.digest());
  }
  @Test public void repairIsPartOfTheApprovedDigestAndCannotTurnARecipeIntoAModelRun() throws Exception {
    var source = plan(); var old = read(source);
    var context = new AppForgeBuildReplan.Context(java.util.UUID.randomUUID(), "b".repeat(64));
    source.put("repair", context.fields());
    var repaired = read(source);
    assertEquals(context, repaired.repair()); assertNotEquals(old.digest(), repaired.digest());
    source.put("planner", "recipe"); source.put("archiveSha", SHA); source.put("recipeSha", SHA);
    assertThrows(IOException.class, () -> read(source));
    source.put("planner", "deepseek"); source.remove("archiveSha"); source.remove("recipeSha");
    source.put("repair", Map.of("previousTask", context.previousTask().toString(), "previousPlanSha256", SHA,
        "failureCode", "APPFORGE_NATIVE_SIGNING_FAILED"));
    assertThrows(IOException.class, () -> read(source));
  }
  @Test public void modelCannotChooseAnOverwritePackageOrDifferentSourceOrVersion() throws Exception {
    for (var entry : Map.of("targetPackage", "org.example.reader", "sourcePackage", "org.other", "versionCode", 1).entrySet()) {
      var value = plan(); value.put(entry.getKey(), entry.getValue());
      assertThrows(IOException.class, () -> read(value));
    }
  }
  @Test public void unboundSelectionsAndExtraModelCommandsAreRejected() throws Exception {
    var invalidCommand = plan(); invalidCommand.put("selections", List.of(Map.of("candidateId", SHA, "after", false, "command", "echo anything")));
    assertThrows(IOException.class, () -> read(invalidCommand));
    var mismatch = plan(); mismatch.put("selections", List.of(Map.of("candidateId", SHA, "after", true)));
    assertThrows(IOException.class, () -> read(mismatch));
  }
  @Test public void analysisAndInputHashesAndCorrectionBudgetRemainBound() throws Exception {
    for (var entry : Map.of("analysisSha", "b".repeat(64), "inputSha", "b".repeat(64), "replansUsed", 3).entrySet()) {
      var value = plan(); value.put(entry.getKey(), entry.getValue());
      assertThrows(IOException.class, () -> read(value));
    }
  }
  @Test public void packageDerivationIsBoundedAndDoesNotReuseTheSource() throws Exception {
    assertEquals("org.example.reader.appforge", AppForgePackageIdentity.coexist("org.example.reader"));
    for (String source : List.of("one", "../other", "a." + "b".repeat(247)))
      assertThrows(IOException.class, () -> AppForgePackageIdentity.coexist(source));
  }

  @Test public void recipeProvenanceRequiresItsArchiveAndDocumentBindingAndCannotClaimModelRetries() throws Exception {
    var value = plan(); value.put("planner", "recipe"); value.put("skill", "reader-verified-recipe");
    assertThrows(IOException.class, () -> read(value));
    value.put("archiveSha", "b".repeat(64)); value.put("recipeSha", "c".repeat(64));
    var result = read(value);
    assertTrue(result.provenance().fromRecipe());
    assertEquals("reader-verified-recipe", result.provenance().skillName());
    assertEquals("b".repeat(64), result.provenance().archiveSha());
    value.put("replansUsed", 1);
    assertThrows(IOException.class, () -> read(value));
    var forgedModel = plan(); forgedModel.put("archiveSha", "b".repeat(64));
    assertThrows(IOException.class, () -> read(forgedModel));
  }
}
