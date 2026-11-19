package com.deepseekharness.app.appforge;

import android.content.Context;
import android.net.Uri;
import android.system.ErrnoException;
import android.system.OsConstants;
import androidx.annotation.RequiresApi;
import com.android.apksig.ApkVerifier;
import com.android.apksig.apk.ApkUtils;
import com.android.apksig.internal.apk.AndroidBinXmlParser;
import com.android.apksig.util.DataSources;
import com.deepseekharness.app.backup.BackupArchive;
import com.deepseekharness.app.backup.BackupJson;
import java.io.DataInputStream;
import java.io.File;
import java.io.FileOutputStream;
import java.io.IOException;
import java.io.RandomAccessFile;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.LinkOption;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;
import java.nio.file.attribute.BasicFileAttributes;
import java.security.DigestInputStream;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.TreeSet;
import java.util.UUID;
import java.util.function.ToLongFunction;
import java.util.regex.Pattern;
import java.util.zip.ZipFile;
import org.json.JSONArray;
import org.json.JSONException;
import org.json.JSONObject;

/** 原始 APK 只读快照。只有完整核验后才发布 EXTRACTED 任务。 */
@RequiresApi(30)
public final class AppForgeApkStore {
  public static final String STORAGE_INSUFFICIENT = "APPFORGE_APK_STORAGE_INSUFFICIENT";
  static final String IMPORTED = "document";
  static final String INSTALLED = "installed";
  private static final int METADATA_LIMIT = 16 * 1024;
  private static final int MAX_ARCHIVE_ENTRIES = 4096;
  private static final int MAX_MANIFEST_BYTES = 1024 * 1024;
  private static final long MAX_ARCHIVE_CONTENT_BYTES = 128L * 1024 * 1024;
  static final String NATIVE_LIBRARY_ABIS = "nativeLibraryAbis";
  static final String CREATED_AT = "createdAtMs";
  private static final String ABI_NAME = "[a-z0-9][a-z0-9_-]{0,31}";
  private static final Pattern JNI_LIBRARY = Pattern.compile("lib/(" + ABI_NAME + ")/lib[^/\\\\]+\\.so");
  public record SplitReceipt(String name, String file, String sha256, long bytes) {}
  public record Receipt(UUID taskId, String packageName, String sha256, long bytes,
      List<SplitReceipt> splits) {}

  /** APK 集合只读取目录，条目尚未解包、验签或匹配设备。 */
  public record ApkSet(List<String> apkEntries, boolean hasTableOfContents) {
    public ApkSet {
      apkEntries = List.copyOf(apkEntries);
    }
  }

  public static final class UnsupportedApkSet extends IOException {
    private final ApkSet archive;
    private final AppForgeApkSetInspector.Result inspection;

    UnsupportedApkSet(ApkSet archive, AppForgeApkSetInspector.Result inspection) {
      super("APPFORGE_SPLIT_UNSUPPORTED");
      this.archive = archive;
      this.inspection = inspection;
    }

    public ApkSet archive() {
      return archive;
    }

    public AppForgeApkSetInspector.Result inspection() {
      return inspection;
    }
  }

  @FunctionalInterface
  interface SourceReader {
    AppForgeAppInventory.Source read() throws IOException;
  }

  private final Path tasks;
  private final ToLongFunction<Path> availableBytes;

  public AppForgeApkStore(Context context) {
    this(taskDirectory(context));
  }

  static Path taskDirectory(Context context) {
    return taskDirectory(context.getNoBackupFilesDir());
  }

  static Path taskDirectory(File noBackup) {
    return new File(noBackup, "appforge/tasks").toPath();
  }

  static Map<String, Object> boundMetadata(Path task, UUID id, String sha) throws IOException {
    Path metadata = task.resolve("task.json");
    if (!Files.isRegularFile(metadata, LinkOption.NOFOLLOW_LINKS))
      throw new IOException("APPFORGE_TASK_METADATA");
    long size = Files.size(metadata);
    if (size > METADATA_LIMIT) throw new IOException("APPFORGE_TASK_METADATA");
    byte[] bytes = new byte[(int) size];
    try (var input = new DataInputStream(Files.newInputStream(metadata, LinkOption.NOFOLLOW_LINKS))) {
      input.readFully(bytes);
      if (input.read() != -1) throw new IOException("APPFORGE_TASK_METADATA");
    }
    var fields = BackupJson.read(bytes, METADATA_LIMIT);
    if (!id.toString().equals(fields.get("taskId")) || !sha.equals(fields.get("sha256")))
      throw new IOException("APPFORGE_TASK_METADATA");
    return fields;
  }

  AppForgeApkStore(Path tasks) {
    this(tasks, path -> path.toFile().getUsableSpace());
  }

  AppForgeApkStore(Path tasks, ToLongFunction<Path> availableBytes) {
    this.tasks = tasks;
    this.availableBytes = availableBytes;
  }

  public Receipt extract(AppForgeAppInventory inventory, AppForgeAppInventory.Entry entry)
      throws IOException {
    return extract(() -> inventory.source(entry));
  }

  Receipt extract(SourceReader sources) throws IOException {
    return extract(sources, false);
  }

  public Receipt snapshotSplit(AppForgeAppInventory inventory, AppForgeAppInventory.Entry entry)
      throws IOException {
    return extract(() -> inventory.source(entry, true), true);
  }

  Receipt extract(SourceReader sources, boolean splitSnapshot) throws IOException {
    var source = sources.read();
    int splitCount = source.entry().splitCount();
    if (!splitSnapshot && splitCount != 0) throw new IOException("APPFORGE_SPLIT_UNSUPPORTED");
    if (splitSnapshot && (splitCount == 0 || splitCount != source.splits().size()))
      throw new IOException("APPFORGE_SPLIT_METADATA");
    UUID id = UUID.randomUUID();
    Files.createDirectories(tasks);
    long snapshotBytes = Files.size(source.apk().toPath());
    for (var split : source.splits()) snapshotBytes = Math.addExact(snapshotBytes, Files.size(split.apk().toPath()));
    if (availableBytes.applyAsLong(tasks) < snapshotBytes) throw new IOException(STORAGE_INSUFFICIENT);
    Path stage = Files.createDirectory(tasks.resolve(".staging-" + id));
    long createdAt = System.currentTimeMillis();
    Path input = stage.resolve("input");
    Path apk = input.resolve("base.apk");
    Path manifest = stage.resolve("task.json");
    var createdSplits = new ArrayList<Path>();
    try {
      Files.createDirectory(input);
      var base = copyVerified(source.apk().toPath(), apk);
      var splits = new ArrayList<SplitReceipt>();
      for (int i = 0; i < splitCount; i++) {
        var split = source.splits().get(i);
        String file = "split-" + (i + 1) + ".apk";
        Path destination = input.resolve(file);
        createdSplits.add(destination);
        var copy = copyVerified(split.apk().toPath(), destination);
        if (!destination.toFile().setReadOnly()) throw new IOException("APPFORGE_INPUT_READ_ONLY_FAILED");
        splits.add(new SplitReceipt(split.name(), "input/" + file, copy.sha(), copy.bytes()));
      }
      var receipt = new Receipt(id, source.entry().packageName(), base.sha(), base.bytes(), List.copyOf(splits));
      publish(stage, apk, manifest, receipt, source, INSTALLED, sources, createdAt);
      return receipt;
    } catch (IOException | RuntimeException failure) {
      for (Path split : createdSplits) cleanup(failure, split);
      cleanup(failure, manifest, apk, input, stage);
      if (failure instanceof IOException io) throw storageFailure(io);
      throw failure;
    }
  }

  record Copy(String sha, long bytes) {}

  private static Copy copyVerified(Path original, Path destination) throws IOException {
    var before = Files.readAttributes(original, BasicFileAttributes.class, LinkOption.NOFOLLOW_LINKS);
    if (!before.isRegularFile() || before.size() == 0) throw new IOException("APPFORGE_SOURCE_UNAVAILABLE");
    var digest = AppForgeAppInventory.sha256();
    long bytes = 0;
    try (var stream = new DigestInputStream(Files.newInputStream(original, LinkOption.NOFOLLOW_LINKS), digest);
        var output = new FileOutputStream(destination.toFile())) {
      byte[] buffer = new byte[64 * 1024];
      for (int count; (count = stream.read(buffer)) != -1; ) {
        output.write(buffer, 0, count);
        bytes += count;
      }
      output.getFD().sync();
    }
    String sha = BackupArchive.hex(digest.digest());
    if (bytes != before.size() || Files.size(destination) != bytes || !sha.equals(hash(destination)))
      throw new IOException("APPFORGE_COPY_MISMATCH");
    var after = Files.readAttributes(original, BasicFileAttributes.class, LinkOption.NOFOLLOW_LINKS);
    if (!after.isRegularFile() || before.size() != after.size()
        || !before.lastModifiedTime().equals(after.lastModifiedTime())
        || !java.util.Objects.equals(before.fileKey(), after.fileKey()) || !sha.equals(hash(original)))
      throw new IOException("APPFORGE_SOURCE_CHANGED");
    return new Copy(sha, bytes);
  }

  Receipt importDocument(Context context, Uri uri, long maxBytes, AppForgeHarnessJob.Cancellation cancellation)
      throws Exception {
    UUID id = UUID.randomUUID();
    Files.createDirectories(tasks);
    Path stage = Files.createDirectory(tasks.resolve(".staging-" + id));
    long createdAt = System.currentTimeMillis();
    Path input = stage.resolve("input");
    Path apk = input.resolve("base.apk");
    Path manifest = stage.resolve("task.json");
    try {
      Files.createDirectory(input);
      var copy = copyDocument(context, uri, apk, maxBytes, cancellation);
      var source = documentSource(context, apk, cancellation);
      var receipt = new Receipt(id, source.entry().packageName(), copy.sha(), copy.bytes(), List.of());
      publish(stage, apk, manifest, receipt, source, IMPORTED, null, createdAt);
      return receipt;
    } catch (Exception failure) {
      cleanup(failure, manifest, apk, input, stage);
      if (failure instanceof IOException io) throw storageFailure(io);
      throw failure;
    }
  }

  /** 修复只复制原始快照，不读取上次已修改/解包的目录，也不延长系统 URI 授权。 */
  Receipt resnapshot(Context context, UUID previous, String expected, AppForgeHarnessJob.Cancellation cancellation)
      throws Exception {
    Path old = tasks.resolve(previous.toString());
    var prior = boundMetadata(old, previous, expected);
    String origin = BackupJson.string(prior, "origin");
    if (!IMPORTED.equals(origin) && !INSTALLED.equals(origin)) throw new IOException("APPFORGE_TASK_METADATA");
    Path original = old.resolve("input/base.apk");
    if (!Files.isRegularFile(original, LinkOption.NOFOLLOW_LINKS) || Files.size(original) > com.deepseekharness.app.util.AppForgeApkIntegrity.MAX_APK_BYTES)
      throw new IOException("APPFORGE_GENERAL_APK_LIMIT");
    Files.createDirectories(tasks);
    if (availableBytes.applyAsLong(tasks) < Files.size(original)) throw new IOException(STORAGE_INSUFFICIENT);
    UUID id = UUID.randomUUID();
    Path stage = Files.createDirectory(tasks.resolve(".staging-" + id)), input = stage.resolve("input");
    Path apk = input.resolve("base.apk"), manifest = stage.resolve("task.json");
    try {
      cancellation.check();
      Files.createDirectory(input);
      var copy = copyVerified(original, apk);
      if (!expected.equals(copy.sha())) throw new IOException("APPFORGE_HARNESS_INPUT_CHANGED");
      var source = documentSource(context, apk, cancellation);
      if (!source.entry().packageName().equals(prior.get("packageName"))
          || source.entry().versionCode() != BackupJson.number(prior, "versionCode")
          || !source.signers().equals(prior.get("signerSha256"))) throw new IOException("APPFORGE_TASK_METADATA");
      cancellation.check();
      var receipt = new Receipt(id, source.entry().packageName(), copy.sha(), copy.bytes(), List.of());
      publish(stage, apk, manifest, receipt, source, origin, null, System.currentTimeMillis());
      return receipt;
    } catch (Exception failure) {
      cleanup(failure, manifest, apk, input, stage);
      if (failure instanceof IOException io) throw storageFailure(io);
      throw failure;
    }
  }

  static Copy copyDocument(Context context, Uri uri, Path apk, long maxBytes,
      AppForgeHarnessJob.Cancellation cancellation) throws IOException {
    if (!"content".equals(uri.getScheme())) throw new IOException("APPFORGE_SOURCE_UNAVAILABLE");
    var digest = AppForgeAppInventory.sha256();
    long bytes = 0;
    var raw = context.getContentResolver().openInputStream(uri);
    if (raw == null) throw new IOException("APPFORGE_SOURCE_UNAVAILABLE");
    try (var stream = new DigestInputStream(raw, digest);
         var output = new FileOutputStream(apk.toFile())) {
      byte[] buffer = new byte[64 * 1024];
      for (int count; (count = stream.read(buffer)) != -1; ) {
        cancellation.check();
        bytes += count;
        if (bytes > maxBytes) throw new IOException("APPFORGE_IMPORT_LIMIT");
        output.write(buffer, 0, count);
      }
      output.getFD().sync();
    } catch (IOException failure) {
      throw storageFailure(failure);
    }
    String sha = BackupArchive.hex(digest.digest());
    if (bytes == 0 || Files.size(apk) != bytes || !sha.equals(hash(apk)))
      throw new IOException("APPFORGE_COPY_MISMATCH");
    return new Copy(sha, bytes);
  }

  private static IOException storageFailure(IOException failure) {
    if (failure.getCause() instanceof ErrnoException errno && errno.errno == OsConstants.ENOSPC)
      return new IOException(STORAGE_INSUFFICIENT, failure);
    return failure;
  }

  private void publish(Path stage, Path apk, Path manifest, Receipt receipt,
      AppForgeAppInventory.Source source, String origin, SourceReader installed, long createdAt) throws IOException {
    if (!apk.toFile().setReadOnly()) throw new IOException("APPFORGE_INPUT_READ_ONLY_FAILED");
    byte[] record = metadata(stage, apk, receipt, source, origin, createdAt).getBytes(StandardCharsets.UTF_8);
    if (record.length > METADATA_LIMIT) throw new IOException("APPFORGE_TASK_METADATA");
    try (var output = new FileOutputStream(manifest.toFile())) {
      output.write(record);
      output.getFD().sync();
    }
    if (installed != null && !source.equals(installed.read())) throw new IOException("APPFORGE_SOURCE_CHANGED");
    Files.move(stage, tasks.resolve(receipt.taskId().toString()), StandardCopyOption.ATOMIC_MOVE);
  }

  private static void cleanup(Exception failure, Path... files) {
    for (Path file : files) {
      try {
        Files.deleteIfExists(file);
      } catch (IOException cleanup) {
        failure.addSuppressed(cleanup);
      }
    }
  }

  private static AppForgeAppInventory.Source documentSource(Context context, Path apk,
      AppForgeHarnessJob.Cancellation cancellation) throws Exception {
    ApkSet archive = inspectDocumentArchive(apk);
    if (archive != null) throw new UnsupportedApkSet(archive,
        AppForgeApkSetInspector.inspect(apk, archive, android.os.Build.VERSION.SDK_INT, cancellation));
    requireStandalone(apk);
    var verified = new ApkVerifier.Builder(apk.toFile())
        .setMaxCheckedPlatformVersion(android.os.Build.VERSION.SDK_INT).build().verify();
    if (!verified.isVerified() || verified.getSignerCertificates().isEmpty())
      throw new IOException("APPFORGE_IMPORT_SIGNATURE");
    var info = context.getPackageManager().getPackageArchiveInfo(apk.toString(), 0);
    if (info == null || info.applicationInfo == null) throw new IOException("APPFORGE_IMPORT_APK_INVALID");
    if (info.splitNames != null && info.splitNames.length != 0) throw new IOException("APPFORGE_SPLIT_UNSUPPORTED");
    var entry = new AppForgeAppInventory.Entry(info.packageName, info.packageName,
        info.getLongVersionCode(), info.versionName, 0, 0);
    var signers = new java.util.ArrayList<String>();
    for (var certificate : verified.getSignerCertificates())
      signers.add(BackupArchive.hex(AppForgeAppInventory.sha256().digest(certificate.getEncoded())));
    signers.sort(String::compareTo);
    return new AppForgeAppInventory.Source(entry, apk.toFile(), info.applicationInfo.minSdkVersion,
        info.applicationInfo.targetSdkVersion, java.util.List.copyOf(signers));
  }

  static ApkSet inspectDocumentArchive(Path apk) throws IOException {
    try (var zip = new ZipFile(apk.toFile())) {
      var manifest = zip.getEntry("AndroidManifest.xml");
      if (zip.size() > MAX_ARCHIVE_ENTRIES
          || (manifest != null && (manifest.getSize() <= 0 || manifest.getSize() > MAX_MANIFEST_BYTES)))
        throw new IOException("APPFORGE_IMPORT_ARCHIVE_LIMIT");
      long remaining = MAX_ARCHIVE_CONTENT_BYTES;
      var names = new java.util.HashSet<String>();
      var apkEntries = new ArrayList<String>();
      boolean hasTableOfContents = false;
      var entries = zip.entries();
      while (entries.hasMoreElements()) {
        var entry = entries.nextElement();
        String name = entry.getName();
        if (!names.add(name) || name.isEmpty() || name.startsWith("/") || name.indexOf('\\') >= 0
            || java.util.Arrays.asList(name.split("/")).contains(".."))
          throw new IOException("APPFORGE_IMPORT_APK_INVALID");
        if (entry.getSize() < 0 || entry.getSize() > remaining)
          throw new IOException("APPFORGE_IMPORT_ARCHIVE_LIMIT");
        remaining -= entry.getSize();
        if (manifest == null && !entry.isDirectory() && entry.getSize() > 0) {
          if (name.toLowerCase(java.util.Locale.ROOT).endsWith(".apk")) apkEntries.add(name);
          if ("toc.pb".equals(name)) hasTableOfContents = true;
        }
      }
      if (manifest != null) return null;
      if (apkEntries.isEmpty()) throw new IOException("APPFORGE_IMPORT_APK_INVALID");
      return new ApkSet(apkEntries, hasTableOfContents);
    } catch (java.util.zip.ZipException malformed) {
      throw new IOException("APPFORGE_IMPORT_APK_INVALID", malformed);
    }
  }

  private static void requireStandalone(Path apk) throws Exception {
    try (var file = new RandomAccessFile(apk.toFile(), "r")) {
      var xml = new AndroidBinXmlParser(ApkUtils.getAndroidManifest(DataSources.asDataSource(file)));
      while (xml.next() != AndroidBinXmlParser.EVENT_END_DOCUMENT) {
        if (xml.getEventType() != AndroidBinXmlParser.EVENT_START_ELEMENT) continue;
        if ("uses-split".equals(xml.getName())) throw new IOException("APPFORGE_SPLIT_UNSUPPORTED");
        for (int i = 0; i < xml.getAttributeCount(); i++) {
          String name = xml.getAttributeName(i);
          if (("manifest".equals(xml.getName()) && "split".equals(name))
              || "requiredSplitTypes".equals(name)
              || ("isSplitRequired".equals(name) && xml.getAttributeBooleanValue(i)))
            throw new IOException("APPFORGE_SPLIT_UNSUPPORTED");
        }
      }
    } catch (com.android.apksig.apk.ApkFormatException | AndroidBinXmlParser.XmlParserException invalid) {
      throw new IOException("APPFORGE_IMPORT_APK_INVALID", invalid);
    }
  }

  static String hash(Path path) throws IOException {
    var digest = AppForgeAppInventory.sha256();
    try (var input = new DigestInputStream(Files.newInputStream(path), digest)) {
      byte[] buffer = new byte[64 * 1024];
      while (input.read(buffer) != -1) {
        // DigestInputStream 对已读取字节更新摘要。
      }
    }
    return BackupArchive.hex(digest.digest());
  }

  static boolean validAbiName(String abi) {
    return abi.matches(ABI_NAME);
  }

  private static TreeSet<String> nativeLibraryAbis(Path apk) throws IOException {
    var abis = new TreeSet<String>();
    try (var zip = new ZipFile(apk.toFile())) {
      var entries = zip.entries();
      while (entries.hasMoreElements()) {
        var entry = entries.nextElement();
        var path = JNI_LIBRARY.matcher(entry.getName());
        if (!entry.isDirectory() && path.matches()) abis.add(path.group(1));
      }
    } catch (java.util.zip.ZipException invalid) {
      throw new IOException("APPFORGE_INPUT_APK_INVALID", invalid);
    }
    return abis;
  }

  private static String metadata(Path stage, Path apk, Receipt receipt,
      AppForgeAppInventory.Source source, String origin, long createdAt) throws IOException {
    var entry = source.entry();
    try {
      var metadata = new JSONObject()
          .put("schemaVersion", 1)
          .put("taskId", receipt.taskId().toString())
          .put("state", "EXTRACTED")
          .put(CREATED_AT, createdAt)
          .put("origin", origin)
          .put("packageName", receipt.packageName())
          .put("versionCode", entry.versionCode())
          .put("versionName", entry.versionName() == null ? JSONObject.NULL : entry.versionName())
          .put("minSdk", source.minSdk())
          .put("targetSdk", source.targetSdk())
          .put("signerSha256", new JSONArray(source.signers()))
          .put("sha256", receipt.sha256())
          .put("size", receipt.bytes())
          .put("apk", "input/base.apk");
      var abis = nativeLibraryAbis(apk);
      if (!receipt.splits().isEmpty()) {
        var splits = new JSONArray();
        for (var split : receipt.splits()) {
          var splitAbis = nativeLibraryAbis(stage.resolve(split.file()));
          abis.addAll(splitAbis);
          splits.put(new JSONObject().put("name", split.name()).put("apk", split.file())
              .put("sha256", split.sha256()).put("size", split.bytes())
              .put(NATIVE_LIBRARY_ABIS, new JSONArray(splitAbis)));
        }
        metadata.put("splits", splits);
      }
      metadata.put(NATIVE_LIBRARY_ABIS, new JSONArray(abis));
      return metadata.toString();
    } catch (JSONException failure) {
      throw new IOException("APPFORGE_TASK_METADATA", failure);
    }
  }
}
