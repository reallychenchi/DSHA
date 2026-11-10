package com.deepseekharness.app.skills;

import static org.junit.Assert.*;

import com.deepseekharness.app.backup.BackupJson;
import com.deepseekharness.app.backup.JvmBackupFileSystem;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import org.junit.Rule;
import org.junit.Test;
import org.junit.rules.TemporaryFolder;

public class ClawHubRegistryTest {
  private static final String DOCUMENT = "---\nname: owned-fixture\ndescription: Test\n---\nRead.\n";
  private static final String META = "{\"slug\":\"owned-fixture\",\"version\":\"1.2.3\"}";
  private static final ClawHubRegistry.Skill SELECTED =
      new ClawHubRegistry.Skill("fixture-owner", "owned-fixture", "Owned fixture", "");
  private static final ClawHubRegistry.Release RELEASE = new ClawHubRegistry.Release("1.2.3", "");
  @Rule public TemporaryFolder temp = new TemporaryFolder();

  @Test
  public void resolvesPublisherAndExactVersionAndPreservesOriginInInbox() throws Exception {
    var requests = new ArrayList<String>();
    byte[] zip = SkillZipTest.archive("SKILL.md", DOCUMENT, "references/help.md", "help", "_meta.json", META);
    var registry = new ClawHubRegistry((uri, accept, limit) -> {
      assertEquals("clawhub.ai", uri.getHost());
      requests.add(uri.getRawPath() + "?" + uri.getRawQuery());
      return switch (uri.getPath()) {
        case "/api/v1/search" -> json(Map.of("results", List.of(Map.of("ownerHandle", "fixture-owner",
            "slug", "owned-fixture", "displayName", "Owned fixture"))));
        case "/api/v1/skills/owned-fixture" -> json(Map.of("skill", Map.of("slug", "owned-fixture",
            "displayName", "Owned fixture"), "owner", Map.of("handle", "fixture-owner")));
        case "/api/v1/skills/owned-fixture/versions" ->
            json(Map.of("items", List.of(Map.of("version", "1.2.3")), "nextCursor", "next&limit=999"));
        case "/api/v1/skills/owned-fixture/versions/1.2.3" -> manifest();
        case "/api/v1/download" -> {
          assertEquals("application/zip", accept);
          assertEquals(SkillZip.MAX_ARCHIVE_BYTES, limit);
          yield new ClawHubRegistry.Reply("application/zip", zip);
        }
        default -> throw new AssertionError(uri);
      };
    });
    var found = registry.search("owned & fixture").get(0);
    assertEquals(SELECTED, registry.detail(found));
    var page = registry.releases(found, "");
    assertEquals(List.of(RELEASE), page.items());
    registry.releases(found, page.nextCursor());
    var downloaded = registry.download(found, RELEASE);
    assertEquals(SkillZipInbox.digest(zip), downloaded.sha);
    assertEquals(new SkillZipInbox.Origin("clawhub", "fixture-owner", "owned-fixture", "1.2.3"),
        downloaded.origin);
    var inbox = new SkillZipInbox(temp.newFolder().toPath());
    inbox.retain(downloaded);
    var saved = inbox.list(new JvmBackupFileSystem()).get(0);
    assertEquals(downloaded.origin, saved.origin());
    assertEquals(List.of("/api/v1/search?q=owned+%26+fixture&limit=20&nonSuspiciousOnly=true",
        "/api/v1/skills/owned-fixture?ownerHandle=fixture-owner",
        "/api/v1/skills/owned-fixture/versions?ownerHandle=fixture-owner&limit=20",
        "/api/v1/skills/owned-fixture/versions?ownerHandle=fixture-owner&limit=20&cursor=next%26limit%3D999",
        "/api/v1/skills/owned-fixture/versions/1.2.3?ownerHandle=fixture-owner",
        "/api/v1/download?slug=owned-fixture&ownerHandle=fixture-owner&version=1.2.3"), requests);
  }

  @Test
  public void rejectsChangedMissingAndExtraFiles() throws Exception {
    for (byte[] zip : List.of(
        SkillZipTest.archive("SKILL.md", DOCUMENT, "references/help.md", "evil"),
        SkillZipTest.archive("SKILL.md", DOCUMENT),
        SkillZipTest.archive("SKILL.md", DOCUMENT, "references/help.md", "help", "extra.sh", "evil"),
        SkillZipTest.archive("SKILL.md", DOCUMENT, "references/help.md", "help", "_meta.json",
            "{\"slug\":\"owned-fixture\",\"version\":\"2.0.0\"}"))) {
      var registry = new ClawHubRegistry((uri, accept, limit) -> uri.getPath().endsWith("/download")
          ? new ClawHubRegistry.Reply("application/zip", zip) : manifest());
      assertEquals("SKILL_REGISTRY_INTEGRITY", assertThrows(IOException.class,
          () -> registry.download(SELECTED, RELEASE)).getMessage());
    }
  }

  @Test
  public void acceptsLongRegistryDescriptionWithoutChangingBackupLimit() throws Exception {
    String body = "{\"skill\":{\"slug\":\"owned-fixture\",\"displayName\":\"Owned fixture\","
        + "\"description\":\"" + "x".repeat(40_000) + "\"},\"owner\":{\"handle\":\"fixture-owner\"}}";
    byte[] bytes = body.getBytes(StandardCharsets.UTF_8);
    assertEquals("METADATA_LIMIT", assertThrows(IOException.class,
        () -> BackupJson.read(bytes, bytes.length)).getMessage());
    var registry = new ClawHubRegistry((uri, accept, limit) ->
        new ClawHubRegistry.Reply("application/json", bytes));
    assertEquals(SELECTED, registry.detail(SELECTED));
    byte[] longSummary = body.replace("\"description\"", "\"summary\"").getBytes(StandardCharsets.UTF_8);
    var invalid = new ClawHubRegistry((uri, accept, limit) ->
        new ClawHubRegistry.Reply("application/json", longSummary));
    assertEquals("SKILL_REGISTRY_RESPONSE", assertThrows(IOException.class,
        () -> invalid.detail(SELECTED)).getMessage());
  }

  @Test
  public void preservesRegistryVersionWithVPrefix() throws Exception {
    String version = "v2.42.0";
    var release = new ClawHubRegistry.Release(version, "");
    var registry = new ClawHubRegistry((uri, accept, limit) -> switch (uri.getPath()) {
      case "/api/v1/skills/owned-fixture/versions" -> json(Map.of("items", List.of(Map.of("version", version))));
      case "/api/v1/skills/owned-fixture/versions/v2.42.0" -> json(Map.of(
          "skill", Map.of("slug", "owned-fixture"),
          "version", Map.of("version", version, "files", List.of(file("SKILL.md", DOCUMENT)))));
      case "/api/v1/download" -> {
        assertTrue(uri.getRawQuery().endsWith("&version=" + version));
        yield new ClawHubRegistry.Reply("application/zip", SkillZipTest.archive("SKILL.md", DOCUMENT));
      }
      default -> throw new AssertionError(uri);
    });
    assertEquals(List.of(release), registry.releases(SELECTED, "").items());
    assertEquals(version, registry.download(SELECTED, release).origin.release());
  }

  @Test
  public void otherVersionUsesSavedIdentityAndPreservesPinnedVersion() throws Exception {
    byte[] zip = SkillZipTest.archive("SKILL.md", DOCUMENT, "references/help.md", "help", "_meta.json", META);
    var requests = new ArrayList<String>();
    var registry = new ClawHubRegistry((uri, accept, limit) -> {
      requests.add(uri.getPath());
      assertTrue(uri.getRawQuery().contains("ownerHandle=fixture-owner"));
      return switch (uri.getPath()) {
        case "/api/v1/skills/owned-fixture" -> json(Map.of("skill", Map.of("slug", "owned-fixture",
            "displayName", "Owned fixture"), "owner", Map.of("handle", "fixture-owner")));
        case "/api/v1/skills/owned-fixture/versions/1.2.3" -> manifest();
        case "/api/v1/download" -> new ClawHubRegistry.Reply("application/zip", zip);
        default -> throw new AssertionError(uri);
      };
    });
    var inbox = new SkillZipInbox(temp.newFolder().toPath());
    var fs = new JvmBackupFileSystem();
    var pinned = SkillZipInbox.prepare(SkillZipTest.archive("SKILL.md", DOCUMENT),
        new SkillZipInbox.Origin("clawhub", "fixture-owner", "owned-fixture", "1.2.2"));
    inbox.retain(pinned);
    var saved = inbox.list(fs).get(0);
    assertEquals(SELECTED, registry.detail(saved.origin()));
    assertEquals("SKILL_REGISTRY_VERSION", assertThrows(IOException.class, () -> registry.downloadOtherVersion(
        saved, new ClawHubRegistry.Release("1.2.2", ""))).getMessage());
    assertEquals("SKILL_REGISTRY_IDENTITY", assertThrows(IOException.class, () -> registry.detail(
        new SkillZipInbox.Origin("github", "fixture-owner", "owned-fixture", "1.2.2"))).getMessage());
    assertEquals(List.of("/api/v1/skills/owned-fixture"), requests);
    var renamed = new SkillZipInbox.Version("different-local-name", saved.sha(), saved.origin());
    assertEquals("SKILL_REGISTRY_IDENTITY", assertThrows(IOException.class,
        () -> registry.downloadOtherVersion(renamed, RELEASE)).getMessage());
    var update = registry.downloadOtherVersion(saved, RELEASE);
    assertEquals("1.2.3", update.origin.release());
    assertEquals(List.of(saved), inbox.list(fs));
    inbox.retain(update);
    assertTrue(inbox.list(fs).contains(saved));
    assertEquals(2, inbox.list(fs).size());
  }

  @Test
  public void refusesDifferentPublisherAndGitHubHandoff() throws Exception {
    var registry = new ClawHubRegistry((uri, accept, limit) -> {
      if (uri.getPath().endsWith("/download")) return json(Map.of("sourceRef", "public-github"));
      if (uri.getPath().endsWith("/1.2.3")) return manifest();
      return json(Map.of("skill", Map.of("slug", "owned-fixture", "displayName", "Owned fixture"),
          "owner", Map.of("handle", "different-owner")));
    });
    assertEquals("SKILL_REGISTRY_IDENTITY", assertThrows(IOException.class,
        () -> registry.detail(SELECTED)).getMessage());
    assertEquals("SKILL_REGISTRY_GITHUB_SOURCE", assertThrows(IOException.class,
        () -> registry.download(SELECTED, RELEASE)).getMessage());
  }

  @Test
  public void publicProofMatchesSubmittedManifestAndVerifiesDownloadedBytes() throws Exception {
    byte[] archive = SkillZipTest.archive("SKILL.md", DOCUMENT, "references/help.md", "help", "_meta.json", META);
    var submitted = Map.of("SKILL.md", file("SKILL.md", DOCUMENT).get("sha256"),
        "references/help.md", file("references/help.md", "help").get("sha256"));
    var downloads = new ArrayList<String>();
    var registry = new ClawHubRegistry((uri, accept, limit) -> {
      assertTrue(uri.getRawQuery().contains("ownerHandle=fixture-owner"));
      if (uri.getPath().endsWith("/1.2.3")) return manifest();
      if (uri.getPath().endsWith("/download")) {
        downloads.add(uri.getRawQuery());
        return new ClawHubRegistry.Reply("application/zip", archive);
      }
      return json(Map.of("skill", Map.of("slug", "owned-fixture", "displayName", "Owned fixture"),
          "owner", Map.of("handle", "fixture-owner")));
    });
    assertEquals("APPFORGE_PUBLISH_CONTENT_MISMATCH", assertThrows(IOException.class,
        () -> registry.verifyPublicArchive(SELECTED.owner(), SELECTED.slug(), RELEASE.version(),
            Map.of("SKILL.md", submitted.get("SKILL.md")))).getMessage());
    assertTrue(downloads.isEmpty());
    assertEquals(SkillZipInbox.digest(archive),
        registry.verifyPublicArchive(SELECTED.owner(), SELECTED.slug(), RELEASE.version(), submitted));
    assertEquals(List.of("slug=owned-fixture&ownerHandle=fixture-owner&version=1.2.3"), downloads);
  }

  private static ClawHubRegistry.Reply manifest() throws IOException {
    return json(Map.of("skill", Map.of("slug", "owned-fixture"), "version", Map.of(
        "version", "1.2.3", "files", List.of(file("SKILL.md", DOCUMENT), file("references/help.md", "help")))));
  }

  private static Map<String, String> file(String path, String content) {
    return Map.of("path", path, "sha256", SkillZipInbox.digest(content.getBytes(StandardCharsets.UTF_8)));
  }

  private static ClawHubRegistry.Reply json(Map<String, ?> data) throws IOException {
    return new ClawHubRegistry.Reply("application/json", BackupJson.write(data, 4096));
  }
}
