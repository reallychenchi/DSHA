package com.deepseekharness.app.util;

import static org.junit.Assert.*;

import java.io.ByteArrayInputStream;
import java.io.IOException;
import java.nio.file.Files;
import org.junit.Rule;
import org.junit.Test;
import org.junit.rules.TemporaryFolder;

public class AppForgeWorkspaceTest {
  @Rule public TemporaryFolder temporary = new TemporaryFolder();

  @Test
  public void onlyStagedHandleCanBeRead() throws Exception {
    var cache = temporary.newFolder();
    var outside = temporary.newFile("input.apk");
    byte[] input = {'P', 'K', 3, 4, 7};
    Files.write(outside.toPath(), input);
    try (var workspace = AppForgeWorkspace.stage(cache, new ByteArrayInputStream(input))) {
      assertArrayEquals(new String[0], cache.list());
      String receipt = workspace.inspect(AppForgeWorkspace.INPUT);
      assertEquals(
          "SHA-256 " + com.deepseekharness.app.backup.BackupArchive.hex(
              java.security.MessageDigest.getInstance("SHA-256").digest(input)) + "\n5 B", receipt);
      Files.createSymbolicLink(cache.toPath().resolve("link.apk"), outside.toPath());
      for (String path : new String[] {"../input.apk", outside.getAbsolutePath(), "link.apk", "./input.apk"}) {
        assertEquals("APPFORGE_APK_PATH_REJECTED",
            assertThrows(IOException.class, () -> workspace.inspect(path)).getMessage());
      }
      assertEquals(receipt, workspace.inspect(AppForgeWorkspace.INPUT));
    }
  }

  @Test
  public void badInputLeavesNoStagingFile() throws Exception {
    var cache = temporary.newFolder();
    assertEquals("APPFORGE_APK_HEADER", assertThrows(IOException.class,
        () -> AppForgeWorkspace.stage(cache, new ByteArrayInputStream(new byte[] {1, 2}))).getMessage());
    assertArrayEquals(new String[0], cache.list());
  }
}
