package com.deepseekharness.app.appforge;

import static org.junit.Assert.*;

import com.deepseekharness.app.skills.SkillZip;
import com.deepseekharness.app.util.SensitiveData;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.util.List;
import java.util.Map;
import org.junit.Test;

public class AppForgeSkillComposerTest {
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
