package com.deepseekharness.app.appforge;

import com.deepseekharness.app.util.AppForgeFixturePatch;
import com.deepseekharness.app.util.SkillDocument;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.util.LinkedHashMap;
import java.util.Map;

/** 本机 dry-run 不读取账号或访问网络。 */
public final class AppForgePublishPlan {
  public static final String LICENSE = "MIT-0";
  private final String slug, version, zipSha, displayName, changelog;
  private final Map<String, String> files;
  private final Map<String, String> digests;

  private AppForgePublishPlan(String slug, String version, String zipSha, Map<String, String> files,
      String displayName, String changelog) {
    this.slug = slug;
    this.version = version;
    this.zipSha = zipSha;
    this.files = files;
    this.displayName = displayName;
    this.changelog = changelog;
    var hashes = new LinkedHashMap<String, String>();
    files.forEach((name, text) -> hashes.put(name, AppForgeFixturePatch.digest(text.getBytes(StandardCharsets.UTF_8))));
    digests = java.util.Collections.unmodifiableMap(hashes);
  }

  public static AppForgePublishPlan dryRun(AppForgeSkillComposer.Draft draft,
      AppForgeSkillComposer.Format format, String version) throws IOException {
    if (!validVersion(version)) throw new IOException("APPFORGE_PUBLISH_VERSION");
    var files = draft.files(format);
    String skill = files.get("SKILL.md");
    if (skill == null) throw new IOException("APPFORGE_PUBLISH_SKILL_REQUIRED");
    var document = SkillDocument.parse(skill.getBytes(StandardCharsets.UTF_8));
    if (!document.name.equals(AppForgeSkillComposer.AD_SKILL)
        && !document.name.equals(AppForgeSkillComposer.LABEL_SKILL))
      throw new IOException("APPFORGE_PUBLISH_SKILL_REQUIRED");
    byte[] zip = draft.zip(format);
    boolean label = document.name.equals(AppForgeSkillComposer.LABEL_SKILL);
    return new AppForgePublishPlan(document.name, version, AppForgeFixturePatch.digest(zip), files,
        label ? "AppForge Owned Fixture Rename" : "AppForge Owned Ad Recipe",
        label ? "Rename the launcher label of the managed AppForge test fixture."
            : "Disable the banner in the managed AppForge test fixture.");
  }

  static boolean validVersion(String version) {
    return version.length() <= 64
        && version.matches("(?:0|[1-9][0-9]*)\\.(?:0|[1-9][0-9]*)\\.(?:0|[1-9][0-9]*)");
  }

  public String slug() { return slug; }
  public String version() { return version; }
  public String zipSha() { return zipSha; }
  public String displayName() { return displayName; }
  public String changelog() { return changelog; }
  public Map<String, String> digests() { return digests; }
  public String fileText(String name) { return files.get(name); }
  Map<String, String> files() { return files; }
}
