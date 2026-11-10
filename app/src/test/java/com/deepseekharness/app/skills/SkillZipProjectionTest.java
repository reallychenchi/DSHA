package com.deepseekharness.app.skills;

import static org.junit.Assert.*;

import com.deepseekharness.app.backup.JvmBackupFileSystem;
import com.deepseekharness.app.backup.BackupJson;
import java.io.File;
import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import java.util.Map;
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
  private Path files;

  @Before
  public void setup() throws Exception {
    files = temp.newFolder().toPath();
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
    assertTrue(projection.setEnabled(version, true));
    assertFalse(projection.setEnabled(version, true));
    assertTrue(projection.enabled(version));
    assertEquals(DOCUMENT, Files.readString(target.resolve("SKILL.md")));
    assertEquals("resource", Files.readString(target.resolve("references/sample.md")));
    assertTrue(Files.isDirectory(target.resolve("assets/empty")));
    assertTrue(projection.setEnabled(version, false));
    assertFalse(projection.setEnabled(version, false));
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

  @Test
  public void reviewsChangesSwitchesRollsBackAndUninstallsOnlyInactiveVersion() throws Exception {
    var second = second();
    projection.setEnabled(version, true);
    var review = projection.review(version, second);
    assertEquals(List.of("scripts/run.sh"), review.executable());
    assertTrue(review.added().contains("scripts/run.sh"));
    assertTrue(review.changed().contains("SKILL.md"));
    assertTrue(review.declarations().stream().anyMatch(change ->
        change.name().equals("allowed-tools") && change.after().contains("Bash")));
    projection.switchVersion(version, second);
    assertTrue(projection.enabled(second));
    assertFalse(projection.enabled(version));
    assertEquals("SKILL_ZIP_DISABLE_FIRST", assertThrows(IOException.class,
        () -> projection.uninstall(second)).getMessage());
    projection.switchVersion(second, version);
    projection.uninstall(second);
    assertEquals(List.of(version), inbox.list(fs));
    assertEquals(DOCUMENT, Files.readString(target.resolve("SKILL.md")));
  }

  @Test
  public void separatesScriptReplacementsFromOrdinaryFileChanges() throws Exception {
    var before = SkillZipInbox.prepare(SkillZipTest.archive("SKILL.md", DOCUMENT,
        "scripts/run.sh", "echo old", "scripts/helper.sh", "echo helper",
        "scripts/retired.sh", "echo retired", "references/sample.md", "old note"));
    var after = SkillZipInbox.prepare(SkillZipTest.archive("SKILL.md", DOCUMENT,
        "scripts/run.sh", "echo new", "scripts/helper.sh", "echo helper",
        "scripts/new.sh", "echo added", "references/sample.md", "new note"));
    inbox.retain(before);
    inbox.retain(after);
    var oldVersion = inbox.version(fs, before.sha);
    var newVersion = inbox.version(fs, after.sha);
    projection.setEnabled(oldVersion, true);
    var review = projection.review(oldVersion, newVersion);
    assertEquals(List.of("references/sample.md", "scripts/run.sh"), review.changed());
    assertEquals(List.of("scripts/new.sh"), review.executable());
    assertEquals(List.of("scripts/run.sh"), review.changedExecutable());
    assertEquals(List.of("scripts/retired.sh"), review.removedExecutable());
    projection.switchVersion(oldVersion, newVersion);
    var rollback = projection.review(newVersion, oldVersion);
    assertEquals(List.of("scripts/retired.sh"), rollback.executable());
    assertEquals(List.of("scripts/run.sh"), rollback.changedExecutable());
    assertEquals(List.of("scripts/new.sh"), rollback.removedExecutable());
  }

  @Test
  public void restoresCurrentVersionWhenSecondMoveFails() throws Exception {
    var second = second();
    projection.setEnabled(version, true);
    var fault = new JvmBackupFileSystem() {
      @Override public void move(File source, File to) throws IOException {
        if (to.toPath().equals(target) && source.getParentFile().getName().equals(second.sha()))
          throw new IOException("TEST_MOVE_FAILURE");
        super.move(source, to);
      }
    };
    var failing = new SkillZipProjection(fault, files.toFile(), inbox);
    assertEquals("TEST_MOVE_FAILURE", assertThrows(IOException.class,
        () -> failing.switchVersion(version, second)).getMessage());
    assertTrue(projection.enabled(version));
    assertFalse(projection.enabled(second));
  }

  @Test
  public void recoversInterruptedSwitchWithoutActivatingCandidate() throws Exception {
    var second = second();
    projection.setEnabled(version, true);
    fs.atomic(inbox.rootDirectory(), ".switch-" + version.name(),
        BackupJson.write(Map.of("from", version.sha(), "to", second.sha()), 4096));
    fs.move(target.toFile(), fs.child(inbox.versionDirectory(fs, version), "inactive"));
    projection.recoverSwitches();
    assertTrue(projection.enabled(version));
    assertFalse(projection.enabled(second));
    assertFalse(Files.exists(inbox.rootDirectory().toPath().resolve(".switch-" + version.name())));
  }

  private SkillZipInbox.Version second() throws IOException {
    var prepared = SkillZipInbox.prepare(SkillZipTest.archive("SKILL.md",
        DOCUMENT.replace("\n---\n", "\nallowed-tools: Bash\n---\n"),
        "scripts/run.sh", "echo fixture"));
    inbox.retain(prepared);
    return inbox.version(fs, prepared.sha);
  }
}
