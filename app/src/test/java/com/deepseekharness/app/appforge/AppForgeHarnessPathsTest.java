package com.deepseekharness.app.appforge;

import static org.junit.Assert.*;
import com.deepseekharness.app.backup.JvmBackupFileSystem;
import java.io.IOException;
import java.nio.file.Files;
import java.util.UUID;
import org.junit.Rule;
import org.junit.Test;
import org.junit.rules.TemporaryFolder;

public class AppForgeHarnessPathsTest {
  @Rule public TemporaryFolder temporary = new TemporaryFolder();

  @Test public void frameworkAliasIsResolvedBeforeStrictReceiptReads() throws Exception {
    var physical = temporary.newFolder("physical").toPath();
    var app = Files.createDirectory(physical.resolve("qa.app"));
    Files.createDirectories(app.resolve("files/linux/ubuntu/root/.appforge-jobs"));
    var alias = physical.resolveSibling("framework-alias");
    Files.createSymbolicLink(alias, physical);
    UUID id = UUID.randomUUID();
    var work = AppForgeHarnessJob.work(new JvmBackupFileSystem(), alias.resolve("qa.app").toFile(),
        alias.resolve("qa.app/files").toFile(), id);
    assertEquals(app.toRealPath().resolve("files/linux/ubuntu/root/.appforge-jobs").resolve(id.toString()), work);
  }

  @Test public void appControlledParentLinksRemainRejected() throws Exception {
    var app = temporary.newFolder("app").toPath();
    var files = Files.createDirectory(app.resolve("files"));
    var outside = temporary.newFolder("outside").toPath();
    Files.createDirectories(outside.resolve("ubuntu/root/.appforge-jobs"));
    Files.createSymbolicLink(files.resolve("linux"), outside);
    assertEquals("PARENT_LINK_OR_MISSING", assertThrows(IOException.class,
        () -> AppForgeHarnessJob.work(new JvmBackupFileSystem(), app.toFile(), files.toFile(), UUID.randomUUID())).getMessage());
  }

  @Test public void frameworkFilesRootMustRemainAnOwnedDirectory() throws Exception {
    var app = temporary.newFolder("app").toPath();
    var outside = temporary.newFolder("outside").toPath();
    Files.createSymbolicLink(app.resolve("files"), outside);
    assertEquals("COLD_PACKAGE_FILES_LINK_OR_MISSING", assertThrows(IOException.class,
        () -> AppForgeHarnessJob.work(new JvmBackupFileSystem(), app.toFile(), app.resolve("files").toFile(), UUID.randomUUID())).getMessage());
  }

  @Test public void jobsRootLinkIsRejectedBeforeAnyTaskIsCreated() throws Exception {
    var app = temporary.newFolder("app").toPath();
    var files = Files.createDirectory(app.resolve("files"));
    var root = Files.createDirectories(files.resolve("linux/ubuntu/root"));
    Files.createSymbolicLink(root.resolve(".appforge-jobs"), temporary.newFolder("outside").toPath());
    assertEquals("APPFORGE_HARNESS_WORKSPACE_LINK", assertThrows(IOException.class,
        () -> AppForgeHarnessJob.work(new JvmBackupFileSystem(), app.toFile(), files.toFile(), UUID.randomUUID())).getMessage());
  }

  @Test public void nativeTaskRootResolvesOnlyTheFrameworkAuthority() throws Exception {
    var app = temporary.newFolder("app").toPath();
    Files.createDirectory(app.resolve("no_backup"));
    var alias = app.resolveSibling("framework-alias");
    Files.createSymbolicLink(alias, app);
    UUID id = UUID.randomUUID();
    assertEquals(app.toRealPath().resolve("no_backup/appforge/tasks").resolve(id.toString()),
        AppForgeHarnessJob.task(new JvmBackupFileSystem(), alias.toFile(), alias.resolve("no_backup").toFile(), id));
  }

  @Test public void nativeTaskRootLinkOrOutsideAuthorityRemainsRejected() throws Exception {
    var app = temporary.newFolder("app").toPath();
    var outside = temporary.newFolder("outside").toPath();
    Files.createSymbolicLink(app.resolve("no_backup"), outside);
    var fs = new JvmBackupFileSystem();
    assertEquals("APPFORGE_TASK_PRIVATE_ROOT", assertThrows(IOException.class,
        () -> AppForgeHarnessJob.task(fs, app.toFile(), app.resolve("no_backup").toFile(), UUID.randomUUID())).getMessage());
    assertEquals("APPFORGE_TASK_PRIVATE_ROOT", assertThrows(IOException.class,
        () -> AppForgeHarnessJob.task(fs, app.toFile(), outside.resolve("no_backup").toFile(), UUID.randomUUID())).getMessage());
  }
}
