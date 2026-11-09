package com.deepseekharness.app.skills;

import static org.junit.Assert.*;

import java.io.IOException;
import java.util.List;
import org.junit.Test;

public class GitHubSkillImportTest {
  private static final String URL = "https://github.com/reallychenchi/DSHA";

  @Test
  public void acceptsBranchesTagsCommitsAndRoot() throws Exception {
    assertEquals(new GitHubSkillImport.Request("reallychenchi", "DSHA", "refs/heads/team/main", "skill/path"),
        GitHubSkillImport.parse(URL + ".git/", "team/main", "skill/path"));
    assertEquals("refs/tags/v1.2.3", GitHubSkillImport.parse(URL, "refs/tags/v1.2.3", ".").ref());
    assertEquals("", GitHubSkillImport.parse(URL, "HEAD", ".").directory());
    String commit = "0a80669cc8d32b500b53974914ead371134278d3";
    assertEquals(commit, GitHubSkillImport.parse(URL, commit, "skills").ref());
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
