package com.deepseekharness.app.skills;

import static org.junit.Assert.*;

import java.io.IOException;
import java.util.List;
import org.junit.Test;

public class GitHubSkillImportTest {
  private static final String URL = "https://github.com/reallychenchi/DSHA";
  private static final String COMMIT = "0a80669cc8d32b500b53974914ead371134278d3";

  @Test
  public void acceptsBranchesTagsCommitsAndRoot() throws Exception {
    assertEquals(new GitHubSkillImport.Request("reallychenchi", "DSHA", "refs/heads/team/main", "skill/path"),
        GitHubSkillImport.parse(URL + ".git/", "team/main", "skill/path"));
    assertEquals("refs/tags/v1.2.3", GitHubSkillImport.parse(URL, "refs/tags/v1.2.3", ".").ref());
    assertEquals("", GitHubSkillImport.parse(URL, "HEAD", ".").directory());
    assertEquals("HEAD", GitHubSkillImport.parse(URL, "", ".").ref());
    assertEquals(COMMIT, GitHubSkillImport.parse(URL, COMMIT, "skills").ref());
  }

  @Test
  public void pinnedFolderLinkResolvesToTheSameRequestAsThreeFields() throws Exception {
    String tree = URL + "/tree/" + COMMIT;
    assertEquals(GitHubSkillImport.parse(URL, COMMIT, "agent-skills/device-shell"),
        GitHubSkillImport.parse(tree + "/agent-skills/device-shell", "", ""));
    assertEquals(GitHubSkillImport.parse(URL, COMMIT, "."), GitHubSkillImport.parse(tree + "/", "", ""));
    assertEquals("skill name/示例",
        GitHubSkillImport.parse(tree + "/skill%20name/%E7%A4%BA%E4%BE%8B", "", "").directory());
  }

  @Test
  public void pinnedLinkRejectsAmbiguousInputsAndEncodedPathEscapes() {
    String tree = URL + "/tree/" + COMMIT;
    for (String url : List.of(tree + "/skills/%2e%2e", tree + "/skills%2Fexample",
        tree + "/skills/%5Cexample", tree + "//skills", tree + "/skills?tab=readme",
        URL + "/tree/main/skills", URL + "/blob/" + COMMIT + "/SKILL.md"))
      assertThrows(IOException.class, () -> GitHubSkillImport.parse(url, "", ""));
    assertThrows(IOException.class, () -> GitHubSkillImport.parse(tree + "/skills", "HEAD", ""));
    assertThrows(IOException.class, () -> GitHubSkillImport.parse(tree + "/skills", "", "another-folder"));
  }

  @Test
  public void refusesAlternateOriginsOptionsAndEscapingDirectories() {
    for (String url : List.of("http://github.com/owner/repo", "https://github.com.evil.test/owner/repo",
        "https://name@github.com/owner/repo", "https://github.com:443/owner/repo",
        URL + "/tree/main", URL + "?token=secret", URL + "#fragment"))
      assertEquals("SKILL_GITHUB_INPUT", assertThrows(IOException.class,
          () -> GitHubSkillImport.parse(url, "HEAD", ".")).getMessage());
    for (String directory : List.of("../escape", "skills//path", "/path", "C:/path", "a\\b"))
      assertThrows(IOException.class, () -> GitHubSkillImport.parse(URL, "main", directory));
    for (String ref : List.of("--upload-pack", "HEAD~1", "refs/heads/a..b", "main;id"))
      assertThrows(IOException.class, () -> GitHubSkillImport.parse(URL, ref, "."));
  }
}
