package com.deepseekharness.app.appforge;

import android.content.Context;
import androidx.annotation.RequiresApi;
import com.deepseekharness.app.backup.AndroidBackupFileSystem;
import com.deepseekharness.app.backup.BackupArchive;
import com.deepseekharness.app.backup.BackupJson;
import com.deepseekharness.app.skills.SkillZipInbox;
import com.deepseekharness.app.skills.SkillZipProjection;
import com.deepseekharness.app.util.AppForgeFixturePatch;
import com.deepseekharness.app.util.AppForgeApkIntegrity;
import com.deepseekharness.app.util.SkillDocument;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;
import java.util.Map;

/** 从已启用的受管 Skill 读取 Recipe，用本机 APK 证据给出匹配结果。 */
@RequiresApi(30)
public final class AppForgeRecipeDiscovery {
  private static final int MAX_APK = 8 * 1024 * 1024;
  private final AndroidBackupFileSystem fs = new AndroidBackupFileSystem();
  private final SkillZipInbox inbox;
  private final SkillZipProjection projection;

  public record Choice(SkillZipInbox.Version version, String path, AppForgeRecipe recipe,
      String recipeSha, String skillSha, AppForgeRecipe.Match status) {
    public String binding() {
      return version.sha() + ":" + recipeSha + ":" + skillSha;
    }
  }

  public record Results(List<Choice> choices, int invalidCount) {}
  public record Review(String recipe, String skill) {}
  public record Reference(String skill, String archiveSha, String path, String recipeSha, String skillSha) {
    public Map<String, String> fields() { return Map.of("skill", skill, "archiveSha", archiveSha, "path", path, "recipeSha", recipeSha, "skillSha", skillSha); }
    public static Reference of(Choice choice) {
      return new Reference(choice.version().name(), choice.version().sha(), choice.path(), choice.recipeSha(), choice.skillSha());
    }
    public static Reference read(Map<String, ?> fields) throws IOException {
      var reference = new Reference(BackupJson.string(fields, "skill"), BackupJson.string(fields, "archiveSha"), BackupJson.string(fields, "path"),
          BackupJson.string(fields, "recipeSha"), BackupJson.string(fields, "skillSha"));
      if (!fields.keySet().equals(java.util.Set.of("skill", "archiveSha", "path", "recipeSha", "skillSha"))
          || !reference.skill.matches("[a-z0-9]+(?:-[a-z0-9]+)*") || reference.skill.length() > 64
          || !reference.path.matches("recipes/[a-z0-9]+(?:-[a-z0-9]+)*\\.json")
          || !reference.archiveSha.matches("[a-f0-9]{64}") || !reference.recipeSha.matches("[a-f0-9]{64}")
          || !reference.skillSha.matches("[a-f0-9]{64}")) throw new IOException("APPFORGE_RECIPE_SKILL_CHANGED");
      return reference;
    }
  }
  record BoundDocuments(byte[] recipe, byte[] skill, SkillDocument document) {}

  public AppForgeRecipeDiscovery(Context context) throws IOException {
    inbox = new SkillZipInbox(context.getNoBackupFilesDir().getCanonicalFile().toPath());
    projection = new SkillZipProjection(fs, context.getFilesDir().getCanonicalFile(), inbox);
  }

  public Results find(AppForgeAppInventory inventory, AppForgeAppInventory.Entry selected) throws IOException {
    var source = inventory.source(selected);
    String legacyDigest = null, structuredDigest = null;
    var results = new ArrayList<Choice>();
    int invalid = 0;
    for (var version : inbox.list(fs)) {
      if (!projection.enabled(version)) continue;
      var files = projection.snapshot(version);
      byte[] document = files.get("SKILL.md");
      var skill = SkillDocument.parse(document);
      for (var entry : files.entrySet()) {
        String path = entry.getKey();
        if (!path.matches("recipes/[a-z0-9]+(?:-[a-z0-9]+)*\\.json")) continue;
        AppForgeRecipe recipe;
        try {
          recipe = AppForgeRecipe.parse(entry.getValue());
        } catch (IOException invalidRecipe) {
          invalid++;
          continue;
        }
        if (!recipe.packageName().equals(selected.packageName())) continue;
        String digest = "";
        if (recipe.structured() != null) {
          if (structuredDigest == null) structuredDigest = AppForgeApkIntegrity.hash(source.apk().toPath(), AppForgeApkIntegrity.MAX_APK_BYTES);
          digest = structuredDigest;
        } else if (AppForgeHarnessJob.SOURCE.equals(selected.packageName())) {
          if (legacyDigest == null) legacyDigest = inputSha(source);
          digest = legacyDigest;
        }
        var status = skill.modelInvocable
            ? recipe.match(selected.packageName(), selected.versionCode(), source.signers(), digest)
            : AppForgeRecipe.Match.UNSUPPORTED;
        results.add(new Choice(version, path, recipe, AppForgeFixturePatch.digest(entry.getValue()),
            AppForgeFixturePatch.digest(document), status));
      }
    }
    results.sort(Comparator.comparing(Choice::status).thenComparing(choice -> choice.recipe.id()));
    return new Results(List.copyOf(results), invalid);
  }

  void requireMatch(AppForgeAppInventory inventory, AppForgeAppInventory.Entry selected,
      Choice choice, String extractedSha) throws IOException {
    var source = inventory.source(selected);
    if (choice.recipe.match(selected.packageName(), selected.versionCode(), source.signers(), extractedSha)
        != AppForgeRecipe.Match.EXACT) throw new IOException("APPFORGE_RECIPE_INPUT_CHANGED");
  }

  byte[] verifySkill(Choice choice) throws IOException {
    var bound = bindDocuments(choice, projection.snapshot(choice.version));
    if (!bound.document.modelInvocable) throw new IOException("APPFORGE_RECIPE_SKILL_CHANGED");
    return bound.skill;
  }

  Choice resolve(Reference reference) throws IOException {
    Reference.read(reference.fields());
    var versions = inbox.list(fs).stream().filter(version -> version.sha().equals(reference.archiveSha())
        && version.name().equals(reference.skill())).collect(java.util.stream.Collectors.toList());
    if (versions.size() != 1) throw new IOException("APPFORGE_RECIPE_SKILL_CHANGED");
    var version = versions.get(0);
    var files = projection.snapshot(version);
    byte[] recipe = files.get(reference.path());
    if (recipe == null) throw new IOException("APPFORGE_RECIPE_SKILL_CHANGED");
    var choice = new Choice(version, reference.path(), AppForgeRecipe.parse(recipe), reference.recipeSha(), reference.skillSha(), AppForgeRecipe.Match.UNSUPPORTED);
    verifySkill(choice);
    return choice;
  }

  public Review review(Choice choice) throws IOException {
    var bound = bindDocuments(choice, projection.snapshot(choice.version));
    return new Review(new String(bound.recipe, StandardCharsets.UTF_8),
        new String(bound.skill, StandardCharsets.UTF_8));
  }

  static BoundDocuments bindDocuments(Choice choice, Map<String, byte[]> files) throws IOException {
    byte[] recipe = files.get(choice.path), document = files.get("SKILL.md");
    if (recipe == null || document == null || !choice.recipeSha.equals(AppForgeFixturePatch.digest(recipe))
        || !choice.skillSha.equals(AppForgeFixturePatch.digest(document))
        || !choice.recipe.equals(AppForgeRecipe.parse(recipe)))
      throw new IOException("APPFORGE_RECIPE_SKILL_CHANGED");
    var skill = SkillDocument.parse(document);
    if (!choice.version.name().equals(skill.name))
      throw new IOException("APPFORGE_RECIPE_SKILL_CHANGED");
    return new BoundDocuments(recipe, document, skill);
  }

  private static String inputSha(AppForgeAppInventory.Source source) throws IOException {
    var digest = AppForgeAppInventory.sha256();
    long total = 0;
    try (var input = Files.newInputStream(source.apk().toPath())) {
      byte[] buffer = new byte[8192];
      for (int read; (read = input.read(buffer)) != -1;) {
        total += read;
        if (total > MAX_APK) throw new IOException("APPFORGE_HARNESS_APK_INVALID");
        digest.update(buffer, 0, read);
      }
    }
    return BackupArchive.hex(digest.digest());
  }
}
