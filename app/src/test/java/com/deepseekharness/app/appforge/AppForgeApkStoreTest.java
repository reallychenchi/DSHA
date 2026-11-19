package com.deepseekharness.app.appforge;

import static org.junit.Assert.*;

import android.net.Uri;
import com.deepseekharness.app.backup.BackupArchive;
import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.attribute.PosixFilePermission;
import java.util.List;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.atomic.AtomicLong;
import java.util.zip.ZipEntry;
import java.util.zip.ZipOutputStream;
import org.json.JSONObject;
import org.junit.Rule;
import org.junit.Test;
import org.junit.rules.TemporaryFolder;
import org.junit.runner.RunWith;
import org.robolectric.RobolectricTestRunner;
import org.robolectric.RuntimeEnvironment;
import org.robolectric.annotation.Config;
import org.robolectric.shadow.api.Shadow;
import org.robolectric.shadows.ShadowContentResolver;

@RunWith(RobolectricTestRunner.class)
@Config(sdk = 35, manifest = Config.NONE, application = android.app.Application.class)
public class AppForgeApkStoreTest {
  @Rule public TemporaryFolder temporary = new TemporaryFolder();

  @Test
  public void verifiedTaskContainsReadOnlyCopyAndMetadata() throws Exception {
    Path original = temporary.newFile("installed.apk").toPath();
    writeApk(original, "classes.dex", "lib/arm64-v8a/libone.so", "lib/arm64-v8a/libtwo.so",
        "assets/lib/x86/libignored.so", "lib/x86/subdir/libignored.so", "lib/x86/readme.txt");
    byte[] bytes = Files.readAllBytes(original);
    Path tasks = temporary.newFolder().toPath();
    var source = source(original, 0, 1);
    long started = System.currentTimeMillis();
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
    assertTrue(metadata.getLong(AppForgeApkStore.CREATED_AT) >= started);
    assertTrue(metadata.getLong(AppForgeApkStore.CREATED_AT) <= System.currentTimeMillis());
    assertEquals("EXTRACTED", metadata.getString("state"));
    assertEquals("installed", metadata.getString("origin"));
    assertEquals(receipt.sha256(), metadata.getString("sha256"));
    assertEquals("fixture-signer", metadata.getJSONArray("signerSha256").getString(0));
    assertEquals("[\"arm64-v8a\"]", metadata.getJSONArray("nativeLibraryAbis").toString());
  }

  @Test
  public void changedInstallationNeverPublishesAnExtractedTask() throws Exception {
    Path original = temporary.newFile("installed.apk").toPath();
    writeApk(original, "classes.dex");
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

  @Test public void repairSnapshotRejectsChangedOriginalAndLeavesOnlyTheOldTask() throws Exception {
    Path original = temporary.newFile("source.apk").toPath(); writeApk(original, "classes.dex");
    Path tasks = temporary.newFolder().toPath(); var store = new AppForgeApkStore(tasks);
    var receipt = store.extract(() -> source(original, 0, 1));
    Path copy = tasks.resolve(receipt.taskId().toString()).resolve("input/base.apk");
    assertTrue(copy.toFile().setWritable(true)); Files.writeString(copy, "changed source snapshot");
    assertEquals("APPFORGE_HARNESS_INPUT_CHANGED", assertThrows(IOException.class, () -> store.resnapshot(
        RuntimeEnvironment.getApplication(), receipt.taskId(), receipt.sha256(), new AppForgeHarnessJob.Cancellation())).getMessage());
    assertEquals(1, tasks.toFile().list().length);
    assertTrue(Files.exists(original));
  }

  @Test public void cancelledRepairSnapshotDoesNotPublishOrReadBackTheApk() throws Exception {
    Path original = temporary.newFile("source.apk").toPath(); writeApk(original, "classes.dex");
    Path tasks = temporary.newFolder().toPath(); var store = new AppForgeApkStore(tasks);
    var receipt = store.extract(() -> source(original, 0, 1));
    var cancellation = new AppForgeHarnessJob.Cancellation(); assertTrue(cancellation.request());
    assertEquals("APPFORGE_HARNESS_CANCELLED", assertThrows(IOException.class, () -> store.resnapshot(
        RuntimeEnvironment.getApplication(), receipt.taskId(), receipt.sha256(), cancellation)).getMessage());
    assertEquals(1, tasks.toFile().list().length);
  }

  @Test
  public void documentApkSetReportsDirectoryWithoutPublishingATask() throws Exception {
    var archive = writeApk(temporary.newFile("selected.zip").toPath(),
        "splits/base-master.apk", "splits/base-arm64_v8a.apk", "standalones/standalone.APK", "toc.pb");
    byte[] original = Files.readAllBytes(archive);
    var uri = Uri.parse("content://fixture/selection");
    var context = RuntimeEnvironment.getApplication();
    ShadowContentResolver resolver = Shadow.extract(context.getContentResolver());
    resolver.registerInputStream(uri, Files.newInputStream(archive));
    var tasks = temporary.newFolder().toPath();

    var unsupported = assertThrows(AppForgeApkStore.UnsupportedApkSet.class,
        () -> new AppForgeApkStore(tasks).importDocument(context, uri, 4096, new AppForgeHarnessJob.Cancellation()));
    assertEquals("APPFORGE_SPLIT_UNSUPPORTED", unsupported.getMessage());
    assertEquals(List.of("splits/base-master.apk", "splits/base-arm64_v8a.apk",
        "standalones/standalone.APK"), unsupported.archive().apkEntries());
    assertTrue(unsupported.archive().hasTableOfContents());
    assertNull(unsupported.inspection().identity());
    assertEquals("APPFORGE_APKSET_COMPONENT_INVALID", unsupported.inspection().errorCode());
    assertArrayEquals(new String[0], tasks.toFile().list());
    assertArrayEquals(original, Files.readAllBytes(archive));
  }

  @Test
  public void generalDocumentCopyAcceptsMoreThanLegacyLimitAndRejectsExcessWithoutPublishing() throws Exception {
    var context = RuntimeEnvironment.getApplication();
    var uri = Uri.parse("content://fixture/general-reader.apk");
    ShadowContentResolver resolver = Shadow.extract(context.getContentResolver());
    byte[] bytes = new byte[9 * 1024 * 1024];
    bytes[bytes.length - 1] = 7;
    Path copied = temporary.newFile("general-copy.apk").toPath();
    resolver.registerInputStream(uri, new java.io.ByteArrayInputStream(bytes));
    var copy = AppForgeApkStore.copyDocument(context, uri, copied,
        com.deepseekharness.app.util.AppForgeApkIntegrity.MAX_APK_BYTES, new AppForgeHarnessJob.Cancellation());
    assertEquals(bytes.length, copy.bytes());
    assertArrayEquals(bytes, Files.readAllBytes(copied));
    assertEquals(BackupArchive.hex(AppForgeAppInventory.sha256().digest(bytes)), copy.sha());
    var tasks = temporary.newFolder().toPath();
    resolver.registerInputStream(uri, new java.io.ByteArrayInputStream(bytes));
    assertEquals("APPFORGE_IMPORT_LIMIT", assertThrows(IOException.class,
        () -> new AppForgeApkStore(tasks).importDocument(context, uri, 8 * 1024 * 1024,
            new AppForgeHarnessJob.Cancellation())).getMessage());
    assertArrayEquals(new String[0], tasks.toFile().list());
  }

  @Test
  public void cancelledDocumentCopyClosesTheProviderAndLeavesNoTask() throws Exception {
    var context = RuntimeEnvironment.getApplication();
    var uri = Uri.parse("content://fixture/cancelled.apk");
    ShadowContentResolver resolver = Shadow.extract(context.getContentResolver());
    var closed = new java.util.concurrent.atomic.AtomicBoolean();
    var input = new java.io.ByteArrayInputStream(new byte[1024]) {
      @Override public void close() throws IOException { closed.set(true); super.close(); }
    };
    resolver.registerInputStream(uri, input);
    var cancellation = new AppForgeHarnessJob.Cancellation();
    cancellation.request();
    var tasks = temporary.newFolder().toPath();
    assertEquals("APPFORGE_HARNESS_CANCELLED", assertThrows(IOException.class,
        () -> new AppForgeApkStore(tasks).importDocument(context, uri,
            com.deepseekharness.app.util.AppForgeApkIntegrity.MAX_APK_BYTES, cancellation)).getMessage());
    assertTrue(closed.get());
    assertArrayEquals(new String[0], tasks.toFile().list());
  }

  @Test
  public void archiveDirectorySeparatesStandaloneCollectionsAndInvalidInputs() throws Exception {
    var standalone = writeApk(temporary.newFile("single.apk").toPath(), "AndroidManifest.xml", "assets/example.apk");
    assertNull(AppForgeApkStore.inspectDocumentArchive(standalone));
    var collection = writeApk(temporary.newFile("collection.zip").toPath(), "base.apk");
    assertFalse(AppForgeApkStore.inspectDocumentArchive(collection).hasTableOfContents());
    var invalid = writeApk(temporary.newFile("invalid.apks").toPath(), "base.apk", "../escaped.apk");
    assertEquals("APPFORGE_IMPORT_APK_INVALID", assertThrows(IOException.class,
        () -> AppForgeApkStore.inspectDocumentArchive(invalid)).getMessage());
    var oversize = writeApk(temporary.newFile("oversize.apks").toPath(),
        java.util.stream.IntStream.rangeClosed(0, 4096).mapToObj(i -> "split-" + i + ".apk").toArray(String[]::new));
    assertEquals("APPFORGE_IMPORT_ARCHIVE_LIMIT", assertThrows(IOException.class,
        () -> AppForgeApkStore.inspectDocumentArchive(oversize)).getMessage());
  }

  @Test
  public void lowSpaceRejectsWholeSplitSnapshotBeforeStagingAndCanRetry() throws Exception {
    var base = writeApk(temporary.newFile("base.apk").toPath(), "classes.dex");
    var alpha = writeApk(temporary.newFile("alpha.apk").toPath(), "assets/a");
    var beta = writeApk(temporary.newFile("beta.apk").toPath(), "assets/b");
    var inputs = List.of(base, alpha, beta);
    var original = List.of(Files.readAllBytes(base), Files.readAllBytes(alpha), Files.readAllBytes(beta));
    long required = original.stream().mapToLong(bytes -> bytes.length).sum();
    Path tasks = temporary.newFolder().toPath();
    var available = new AtomicLong(required - 1);
    var store = new AppForgeApkStore(tasks, path -> {
      assertEquals(tasks, path);
      return available.get();
    });
    var source = splitSource(base, alpha, beta, 1);
    assertEquals(AppForgeApkStore.STORAGE_INSUFFICIENT,
        assertThrows(IOException.class, () -> store.extract(() -> source, true)).getMessage());
    assertArrayEquals(new String[0], tasks.toFile().list());
    for (int i = 0; i < inputs.size(); i++) assertArrayEquals(original.get(i), Files.readAllBytes(inputs.get(i)));
    available.set(required);
    var receipt = store.extract(() -> source, true);
    assertEquals(2, receipt.splits().size());
    assertArrayEquals(new String[]{receipt.taskId().toString()}, tasks.toFile().list());
  }

  @Test
  public void splitSnapshotStoresBaseAndEachVerifiedPart() throws Exception {
    var original = writeApk(temporary.newFile("installed.apk").toPath(), "classes.dex");
    var alpha = writeApk(temporary.newFile("alpha.apk").toPath(), "lib/x86_64/libalpha.so");
    var beta = writeApk(temporary.newFile("beta.apk").toPath(), "lib/arm64-v8a/libbeta.so");
    Path tasks = temporary.newFolder().toPath();
    var source = splitSource(original, alpha, beta, 1);
    var receipt = new AppForgeApkStore(tasks).extract(() -> source, true);
    Path task = tasks.resolve(receipt.taskId().toString());
    var metadata = new JSONObject(Files.readString(task.resolve("task.json")));
    assertEquals("EXTRACTED", metadata.getString("state"));
    assertArrayEquals(Files.readAllBytes(original), Files.readAllBytes(task.resolve("input/base.apk")));
    assertEquals("[\"arm64-v8a\",\"x86_64\"]", metadata.getJSONArray("nativeLibraryAbis").toString());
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
      assertEquals(List.of("x86_64", "arm64-v8a").get(i), row.getJSONArray("nativeLibraryAbis").getString(0));
    }
    assertFalse(metadata.toString().contains(alpha.toString()));
  }

  @Test
  public void missingOrChangedSplitDoesNotPublishPartialSnapshot() throws Exception {
    var original = writeApk(temporary.newFile("installed.apk").toPath(), "classes.dex");
    var alpha = writeApk(temporary.newFile("alpha.apk").toPath(), "lib/arm64-v8a/libalpha.so");
    var beta = temporary.getRoot().toPath().resolve("beta.apk");
    Path tasks = temporary.newFolder().toPath();
    var store = new AppForgeApkStore(tasks);
    assertThrows(IOException.class, () -> store.extract(() -> splitSource(original, alpha, beta, 1), true));
    assertArrayEquals(new String[0], tasks.toFile().list());
    writeApk(beta, "resources.arsc");
    var before = List.of(Files.readAllBytes(original), Files.readAllBytes(alpha), Files.readAllBytes(beta));
    var calls = new AtomicInteger();
    assertEquals("APPFORGE_SOURCE_CHANGED", assertThrows(IOException.class,
        () -> store.extract(() -> splitSource(original, alpha, beta, calls.incrementAndGet()), true)).getMessage());
    assertArrayEquals(new String[0], tasks.toFile().list());
    assertArrayEquals(before.get(0), Files.readAllBytes(original));
    assertArrayEquals(before.get(1), Files.readAllBytes(alpha));
    assertArrayEquals(before.get(2), Files.readAllBytes(beta));
  }

  @Test
  public void recordsEmptyAbisForValidApkWithoutLibraries() throws Exception {
    var original = writeApk(temporary.newFile("installed.apk").toPath(), "classes.dex");
    Path tasks = temporary.newFolder().toPath();
    var receipt = new AppForgeApkStore(tasks).extract(() -> source(original, 0, 1));
    var metadata = new JSONObject(Files.readString(tasks.resolve(receipt.taskId().toString()).resolve("task.json")));
    assertEquals(0, metadata.getJSONArray("nativeLibraryAbis").length());
  }

  private static Path writeApk(Path file, String... entries) throws IOException {
    try (var zip = new ZipOutputStream(Files.newOutputStream(file))) {
      for (String name : entries) {
        zip.putNextEntry(new ZipEntry(name));
        zip.write(1);
        zip.closeEntry();
      }
    }
    return file;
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
