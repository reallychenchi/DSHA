package com.deepseekharness.app.skills;

import static org.junit.Assert.*;

import com.deepseekharness.app.backup.JvmBackupFileSystem;
import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import org.junit.Before;
import org.junit.Rule;
import org.junit.Test;
import org.junit.rules.TemporaryFolder;

public class SkillZipProjectionTest {
  private static final String DOCUMENT = "---\nname: example-skill\ndescription: Fixture\n---\nRead.\n";
  @Rule public TemporaryFolder temp = new TemporaryFolder();
  private SkillZipProjection projection;
  private SkillZipInbox inbox;
  private JvmBackupFileSystem fs;
  private SkillZipInbox.Version version;
  private Path target;

  @Before
  public void setup() throws Exception {
    Path files = temp.newFolder().toPath();
    Path home = Files.createDirectories(files.resolve("user-data-v5/dsh"));
    target = home.resolve("skills/example-skill");
    fs = new JvmBackupFileSystem();
    inbox = new SkillZipInbox(temp.newFolder().toPath());
    inbox.retain(SkillZipInbox.prepare(SkillZipTest.archive("SKILL.md", DOCUMENT,
        "references/sample.md", "resource", "assets/empty/", "")));
    version = inbox.list(fs).get(0);
    projection = new SkillZipProjection(fs, files.toFile(), inbox);
  }

  @Test
  public void movesExactVersionInAndOutOfTheProviderDirectory() throws Exception {
    assertFalse(projection.enabled(version));
    projection.setEnabled(version, true);
    projection.setEnabled(version, true);
    assertTrue(projection.enabled(version));
    assertEquals(DOCUMENT, Files.readString(target.resolve("SKILL.md")));
    assertEquals("resource", Files.readString(target.resolve("references/sample.md")));
    assertTrue(Files.isDirectory(target.resolve("assets/empty")));
    projection.setEnabled(version, false);
    assertFalse(Files.exists(target));
    assertFalse(projection.enabled(version));
    assertEquals(version, inbox.list(fs).get(0));
    projection.setEnabled(version, true);
    assertEquals(DOCUMENT, Files.readString(target.resolve("SKILL.md")));
  }

  @Test
  public void preservesExistingSameNameSkill() throws Exception {
    Files.createDirectories(target);
    Files.writeString(target.resolve("SKILL.md"), DOCUMENT + "Existing user content.");
    assertEquals("SKILL_EXISTS", assertThrows(IOException.class,
        () -> projection.setEnabled(version, true)).getMessage());
    assertTrue(Files.readString(target.resolve("SKILL.md")).endsWith("Existing user content."));
  }

  @Test
  public void preservesEditedProjection() throws Exception {
    projection.setEnabled(version, true);
    Path edited = target.resolve("references/sample.md");
    Files.writeString(edited, "changed!");
    assertEquals("SKILL_ZIP_PROJECTION_CHANGED", assertThrows(IOException.class,
        () -> projection.setEnabled(version, false)).getMessage());
    assertTrue(projection.enabled(version));
    assertEquals("changed!", Files.readString(edited));
  }
}
