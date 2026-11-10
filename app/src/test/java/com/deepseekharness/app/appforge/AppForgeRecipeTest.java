package com.deepseekharness.app.appforge;

import static org.junit.Assert.*;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.util.List;
import org.junit.Test;

public class AppForgeRecipeTest {
  private static final String SOURCE = AppForgeHarnessJob.SOURCE;
  private static final String SIGNER = "a".repeat(64);
  private static final String INPUT = "b".repeat(64);

  @Test
  public void exactMatchRequiresVersionSignerAndInputBytes() throws Exception {
    var recipe = parse(json());
    assertEquals(AppForgeRecipe.Match.EXACT, recipe.match(SOURCE, 1, List.of(SIGNER), INPUT));
    assertEquals(AppForgeRecipe.Match.VERSION_UNSUPPORTED, recipe.match(SOURCE, 2, List.of(SIGNER), INPUT));
    var laterRecipe = parse(json().replace("\"versionCodes\":[1]", "\"versionCodes\":[2]"));
    assertEquals(AppForgeRecipe.Match.VERSION_REVIEW, laterRecipe.match(SOURCE, 1, List.of(SIGNER), INPUT));
    assertEquals(AppForgeRecipe.Match.VERSION_UNSUPPORTED, laterRecipe.match(SOURCE, 2, List.of(SIGNER), INPUT));
    assertEquals(AppForgeRecipe.Match.SIGNER_MISMATCH,
        recipe.match(SOURCE, 1, List.of(SIGNER, "c".repeat(64)), INPUT));
    assertEquals(AppForgeRecipe.Match.INPUT_MISMATCH,
        recipe.match(SOURCE, 1, List.of(SIGNER), "d".repeat(64)));
    assertEquals(AppForgeRecipe.Match.UNSUPPORTED, recipe.match("other.application", 1, List.of(SIGNER), INPUT));
  }

  @Test
  public void refusesUnexpectedArgumentsAndNeverRunsUnknownOperation() throws Exception {
    assertThrows(IOException.class, () -> parse(json().replace("\"to\":false", "\"to\":true")));
    assertThrows(IOException.class, () -> parse(json().replace("\"from\":true", "\"from\":true,\"command\":\"sh\"")));
    var unknown = parse(json().replace("fixture-ad-flag-off", "custom-tool"));
    assertEquals(AppForgeRecipe.Match.UNSUPPORTED, unknown.match(SOURCE, 1, List.of(SIGNER), INPUT));
  }

  private static AppForgeRecipe parse(String json) throws IOException {
    return AppForgeRecipe.parse(json.getBytes(StandardCharsets.UTF_8));
  }

  private static String json() {
    return """
        {"schemaVersion":1,"id":"fixture-ad","title":"Fixture ad",
         "target":{"packageName":"%s","versionCodes":[1],"originalSignerSha256":"%s",
                   "apkSha256":"%s","apkStructure":"single-apk"},
         "operations":[{"type":"fixture-ad-flag-off","resource":"fixture_ad_enabled","from":true,"to":false}]}
        """.formatted(SOURCE, SIGNER, INPUT);
  }
}
