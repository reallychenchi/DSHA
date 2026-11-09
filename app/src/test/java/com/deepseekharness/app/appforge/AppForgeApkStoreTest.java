package com.deepseekharness.app.appforge;

import static org.junit.Assert.*;

import com.deepseekharness.app.backup.BackupArchive;
import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.attribute.PosixFilePermission;
import java.util.List;
import java.util.concurrent.atomic.AtomicInteger;
import org.json.JSONObject;
import org.junit.Rule;
import org.junit.Test;
import org.junit.rules.TemporaryFolder;
import org.junit.runner.RunWith;
import org.robolectric.RobolectricTestRunner;
import org.robolectric.annotation.Config;

@RunWith(RobolectricTestRunner.class)
@Config(sdk = 35, manifest = Config.NONE, application = android.app.Application.class)
public class AppForgeApkStoreTest {
  @Rule public TemporaryFolder temporary = new TemporaryFolder();

  @Test
  public void verifiedTaskContainsReadOnlyCopyAndMetadata() throws Exception {
    Path original = temporary.newFile("installed.apk").toPath();
    byte[] bytes = {'P', 'K', 3, 4, 7};
    Files.write(original, bytes);
    Path tasks = temporary.newFolder().toPath();
    var source = source(original, 0, 1);
    var receipt = new AppForgeApkStore(tasks).extract(() -> source);
    Path task = tasks.resolve(receipt.taskId().toString());
    Path copy = task.resolve("input/base.apk");
    assertArrayEquals(bytes, Files.readAllBytes(copy));
    assertArrayEquals(bytes, Files.readAllBytes(original));
    if (Files.getFileStore(copy).supportsFileAttributeView("posix"))
      assertFalse(Files.getPosixFilePermissions(copy).contains(PosixFilePermission.OWNER_WRITE));
    else assertFalse(Files.isWritable(copy));
    assertEquals(BackupArchive.hex(AppForgeAppInventory.sha256().digest(bytes)), receipt.sha256());
    var metadata = new JSONObject(Files.readString(task.resolve("task.json")));
    assertEquals("EXTRACTED", metadata.getString("state"));
    assertEquals("installed", metadata.getString("origin"));
    assertEquals(receipt.sha256(), metadata.getString("sha256"));
    assertEquals("fixture-signer", metadata.getJSONArray("signerSha256").getString(0));
  }

  @Test
  public void changedInstallationNeverPublishesAnExtractedTask() throws Exception {
    Path original = temporary.newFile("installed.apk").toPath();
    Files.write(original, new byte[] {'P', 'K', 3, 4});
    Path tasks = temporary.newFolder().toPath();
    var calls = new AtomicInteger();
    assertEquals("APPFORGE_SOURCE_CHANGED", assertThrows(IOException.class,
        () -> new AppForgeApkStore(tasks).extract(
            () -> source(original, 0, calls.incrementAndGet()))).getMessage());
    assertArrayEquals(new String[0], tasks.toFile().list());
  }

  @Test
  public void splitInputIsRejectedBeforeOpeningAnyApk() throws Exception {
    Path tasks = temporary.newFolder().toPath();
    assertEquals("APPFORGE_SPLIT_UNSUPPORTED", assertThrows(IOException.class,
        () -> new AppForgeApkStore(tasks).extract(() -> source(tasks.resolve("missing.apk"), 1, 1)))
        .getMessage());
    assertArrayEquals(new String[0], tasks.toFile().list());
  }

  private static AppForgeAppInventory.Source source(Path apk, int splits, int update) {
    var app = new AppForgeAppInventory.Entry("cn.appforge.fixture", "Fixture", 1, "1.0", update, splits);
    return new AppForgeAppInventory.Source(app, apk.toFile(), 30, 34, List.of("fixture-signer"));
  }
}
