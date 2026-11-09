package com.deepseekharness.app.appforge;

import android.content.Context;
import androidx.annotation.RequiresApi;
import com.deepseekharness.app.backup.BackupArchive;
import java.io.File;
import java.io.FileOutputStream;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.LinkOption;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;
import java.nio.file.attribute.BasicFileAttributes;
import java.security.DigestInputStream;
import java.util.UUID;
import org.json.JSONArray;
import org.json.JSONException;
import org.json.JSONObject;

/** 原始 APK 只读快照。只有完整核验后才发布 EXTRACTED 任务。 */
@RequiresApi(30)
public final class AppForgeApkStore {
  public record Receipt(UUID taskId, String packageName, String sha256, long bytes) {}

  @FunctionalInterface
  interface SourceReader {
    AppForgeAppInventory.Source read() throws IOException;
  }

  private final Path tasks;

  public AppForgeApkStore(Context context) {
    this(taskDirectory(context));
  }

  static Path taskDirectory(Context context) {
    return new File(context.getNoBackupFilesDir(), "appforge/tasks").toPath();
  }

  AppForgeApkStore(Path tasks) {
    this.tasks = tasks;
  }

  public Receipt extract(AppForgeAppInventory inventory, AppForgeAppInventory.Entry entry)
      throws IOException {
    return extract(() -> inventory.source(entry));
  }

  Receipt extract(SourceReader sources) throws IOException {
    var source = sources.read();
    if (source.entry().splitCount() != 0) throw new IOException("APPFORGE_SPLIT_UNSUPPORTED");
    Path original = source.apk().toPath();
    var initialAttributes = Files.readAttributes(original, BasicFileAttributes.class, LinkOption.NOFOLLOW_LINKS);
    if (!initialAttributes.isRegularFile() || initialAttributes.size() == 0)
      throw new IOException("APPFORGE_SOURCE_UNAVAILABLE");
    UUID id = UUID.randomUUID();
    Files.createDirectories(tasks);
    Path stage = Files.createDirectory(tasks.resolve(".staging-" + id));
    Path input = stage.resolve("input");
    Path apk = input.resolve("base.apk");
    Path manifest = stage.resolve("task.json");
    try {
      Files.createDirectory(input);
      var digest = AppForgeAppInventory.sha256();
      long bytes = 0;
      try (var stream = new DigestInputStream(Files.newInputStream(original), digest);
          var output = new FileOutputStream(apk.toFile())) {
        byte[] buffer = new byte[64 * 1024];
        for (int count; (count = stream.read(buffer)) != -1; ) {
          output.write(buffer, 0, count);
          bytes += count;
        }
        output.getFD().sync();
      }
      String sha = BackupArchive.hex(digest.digest());
      if (bytes != initialAttributes.size() || Files.size(apk) != bytes || !sha.equals(hash(apk)))
        throw new IOException("APPFORGE_COPY_MISMATCH");
      var finalAttributes = Files.readAttributes(original, BasicFileAttributes.class, LinkOption.NOFOLLOW_LINKS);
      if (!finalAttributes.isRegularFile()
          || initialAttributes.size() != finalAttributes.size()
          || !initialAttributes.lastModifiedTime().equals(finalAttributes.lastModifiedTime())
          || !java.util.Objects.equals(initialAttributes.fileKey(), finalAttributes.fileKey())
          || !sha.equals(hash(original)))
        throw new IOException("APPFORGE_SOURCE_CHANGED");
      if (!apk.toFile().setReadOnly()) throw new IOException("APPFORGE_INPUT_READ_ONLY_FAILED");
      var receipt = new Receipt(id, source.entry().packageName(), sha, bytes);
      try (var output = new FileOutputStream(manifest.toFile())) {
        output.write(metadata(receipt, source).getBytes(StandardCharsets.UTF_8));
        output.getFD().sync();
      }
      if (!source.equals(sources.read())) throw new IOException("APPFORGE_SOURCE_CHANGED");
      Files.move(stage, tasks.resolve(id.toString()), StandardCopyOption.ATOMIC_MOVE);
      return receipt;
    } catch (IOException | RuntimeException failure) {
      try {
        Files.deleteIfExists(manifest);
        Files.deleteIfExists(apk);
        Files.deleteIfExists(input);
        Files.deleteIfExists(stage);
      } catch (IOException cleanup) {
        failure.addSuppressed(cleanup);
      }
      throw failure;
    }
  }

  private static String hash(Path path) throws IOException {
    var digest = AppForgeAppInventory.sha256();
    try (var input = new DigestInputStream(Files.newInputStream(path), digest)) {
      byte[] buffer = new byte[64 * 1024];
      while (input.read(buffer) != -1) {
        // DigestInputStream 对已读取字节更新摘要。
      }
    }
    return BackupArchive.hex(digest.digest());
  }

  private static String metadata(Receipt receipt, AppForgeAppInventory.Source source)
      throws IOException {
    var entry = source.entry();
    try {
      return new JSONObject()
          .put("schemaVersion", 1)
          .put("taskId", receipt.taskId().toString())
          .put("state", "EXTRACTED")
          .put("packageName", receipt.packageName())
          .put("versionCode", entry.versionCode())
          .put("versionName", entry.versionName() == null ? JSONObject.NULL : entry.versionName())
          .put("minSdk", source.minSdk())
          .put("targetSdk", source.targetSdk())
          .put("signerSha256", new JSONArray(source.signers()))
          .put("sha256", receipt.sha256())
          .put("size", receipt.bytes())
          .put("apk", "input/base.apk")
          .toString();
    } catch (JSONException failure) {
      throw new IOException("APPFORGE_TASK_METADATA", failure);
    }
  }
}
