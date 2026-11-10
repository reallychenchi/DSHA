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

  @Test
  public void splitSnapshotStoresBaseAndEachVerifiedPart() throws Exception {
    var original = Files.writeString(temporary.newFile("installed.apk").toPath(), "base");
    var alpha = Files.writeString(temporary.newFile("alpha.apk").toPath(), "split alpha");
    var beta = Files.writeString(temporary.newFile("beta.apk").toPath(), "split beta");
    Path tasks = temporary.newFolder().toPath();
    var source = splitSource(original, alpha, beta, 1);
    var receipt = new AppForgeApkStore(tasks).extract(() -> source, true);
    Path task = tasks.resolve(receipt.taskId().toString());
    var metadata = new JSONObject(Files.readString(task.resolve("task.json")));
    assertEquals("EXTRACTED", metadata.getString("state"));
    assertEquals("base", Files.readString(task.resolve("input/base.apk")));
    var expected = List.of(alpha, beta);
    for (int i = 0; i < expected.size(); i++) {
      var split = receipt.splits().get(i);
      assertEquals(source.splits().get(i).name(), split.name());
      assertEquals("input/split-" + (i + 1) + ".apk", split.file());
      byte[] bytes = Files.readAllBytes(expected.get(i));
      var copy = task.resolve(split.file());
      assertArrayEquals(bytes, Files.readAllBytes(copy));
      assertEquals(BackupArchive.hex(AppForgeAppInventory.sha256().digest(bytes)), split.sha256());
      assertFalse(Files.getPosixFilePermissions(copy).contains(PosixFilePermission.OWNER_WRITE));
      var row = metadata.getJSONArray("splits").getJSONObject(i);
      assertEquals(split.name(), row.getString("name"));
      assertEquals(split.file(), row.getString("apk"));
      assertEquals(split.sha256(), row.getString("sha256"));
      assertEquals(bytes.length, row.getLong("size"));
    }
    assertFalse(metadata.toString().contains(alpha.toString()));
  }

  @Test
  public void missingOrChangedSplitDoesNotPublishPartialSnapshot() throws Exception {
    var original = Files.writeString(temporary.newFile("installed.apk").toPath(), "base");
    var alpha = Files.writeString(temporary.newFile("alpha.apk").toPath(), "split alpha");
    var beta = temporary.getRoot().toPath().resolve("beta.apk");
    Path tasks = temporary.newFolder().toPath();
    var store = new AppForgeApkStore(tasks);
    assertThrows(IOException.class, () -> store.extract(() -> splitSource(original, alpha, beta, 1), true));
    assertArrayEquals(new String[0], tasks.toFile().list());
    Files.writeString(beta, "split beta");
    var calls = new AtomicInteger();
    assertEquals("APPFORGE_SOURCE_CHANGED", assertThrows(IOException.class,
        () -> store.extract(() -> splitSource(original, alpha, beta, calls.incrementAndGet()), true)).getMessage());
    assertArrayEquals(new String[0], tasks.toFile().list());
    assertEquals("base", Files.readString(original));
    assertEquals("split alpha", Files.readString(alpha));
    assertEquals("split beta", Files.readString(beta));
  }

  private static AppForgeAppInventory.Source splitSource(Path base, Path alpha, Path beta, int update) {
    var app = new AppForgeAppInventory.Entry("cn.appforge.fixture", "Fixture", 1, "1.0", update, 2);
    return new AppForgeAppInventory.Source(app, base.toFile(), 30, 34, List.of("fixture-signer"), List.of(
        new AppForgeAppInventory.Split("alpha", alpha.toFile()),
        new AppForgeAppInventory.Split("beta", beta.toFile())));
  }

  private static AppForgeAppInventory.Source source(Path apk, int splits, int update) {
    var app = new AppForgeAppInventory.Entry("cn.appforge.fixture", "Fixture", 1, "1.0", update, splits);
    return new AppForgeAppInventory.Source(app, apk.toFile(), 30, 34, List.of("fixture-signer"));
  }
}
