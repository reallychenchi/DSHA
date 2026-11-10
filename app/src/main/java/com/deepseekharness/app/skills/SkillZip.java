package com.deepseekharness.app.skills;

import com.android.apksig.apk.ApkUtils;
import com.android.apksig.internal.zip.CentralDirectoryRecord;
import com.android.apksig.internal.zip.LocalFileRecord;
import com.android.apksig.util.DataSinks;
import com.android.apksig.util.DataSources;
import com.android.apksig.zip.ZipFormatException;
import com.deepseekharness.app.util.SkillDocument;
import com.deepseekharness.app.util.AppForgeText;
import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.OutputStream;
import java.nio.ByteBuffer;
import java.nio.ByteOrder;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.zip.CRC32;

/** 只读预检。归档内容在通过检查前不会写入任何技能目录。 */
public final class SkillZip {
  public static final int MAX_ARCHIVE_BYTES = 8 * 1024 * 1024;
  private static final int MAX_EXPANDED_BYTES = 16 * 1024 * 1024;
  private static final int MAX_FILE_BYTES = 4 * 1024 * 1024;
  private static final int MAX_ENTRIES = 128;
  private static final int CENTRAL_HEADER_BYTES = 46;
  private static final int EXTERNAL_ATTRIBUTES_OFFSET = 38;
  private static final String DOCUMENT = "SKILL.md";
  static final String PROJECTION_MARKER = ".appforge-archive-sha256";

  private SkillZip() {}

  public record Preview(SkillDocument document, List<String> files, List<String> codeFiles,
      boolean declaresTools) {}

  public static Preview inspect(byte[] bytes) throws IOException {
    return parse(bytes, null);
  }

  static Map<String, byte[]> unpack(byte[] bytes) throws IOException {
    Map<String, byte[]> files = new java.util.LinkedHashMap<>();
    parse(bytes, files);
    return files;
  }

  private static Preview parse(byte[] bytes, Map<String, byte[]> output) throws IOException {
    if (bytes.length == 0 || bytes.length > MAX_ARCHIVE_BYTES)
      throw new IOException("SKILL_ZIP_SIZE");
    try {
      return read(bytes, output);
    } catch (ZipFormatException invalid) {
      throw new IOException("SKILL_ZIP_FORMAT");
    }
  }

  private static Preview read(byte[] bytes, Map<String, byte[]> output)
      throws IOException, ZipFormatException {
    var source = DataSources.asDataSource(ByteBuffer.wrap(bytes));
    var zip = ApkUtils.findZipSections(source);
    ByteBuffer eocd = zip.getZipEndOfCentralDirectory().order(ByteOrder.LITTLE_ENDIAN);
    int count = zip.getZipCentralDirectoryRecordCount();
    if (count < 1 || count > MAX_ENTRIES || eocd.getShort(4) != 0 || eocd.getShort(6) != 0
        || Short.toUnsignedInt(eocd.getShort(8)) != count)
      throw new IOException("SKILL_ZIP_FORMAT");
    long start = zip.getZipCentralDirectoryOffset();
    int size = Math.toIntExact(zip.getZipCentralDirectorySizeBytes());
    if (start + size != zip.getZipEndOfCentralDirectoryOffset())
      throw new IOException("SKILL_ZIP_FORMAT");
    ByteBuffer central = source.getByteBuffer(start, size).order(ByteOrder.LITTLE_ENDIAN);
    Map<String, Boolean> paths = new HashMap<>();
    List<String> files = new ArrayList<>();
    List<String> codeFiles = new ArrayList<>();
    SkillDocument document = null;
    long expanded = 0;
    for (int i = 0; i < count; i++) {
      if (central.remaining() < CENTRAL_HEADER_BYTES) throw new IOException("SKILL_ZIP_FORMAT");
      int mode = central.getInt(central.position() + EXTERNAL_ATTRIBUTES_OFFSET) >>> 16;
      var entry = CentralDirectoryRecord.getRecord(central);
      String name = entry.getName();
      boolean directory = name.endsWith("/");
      String path = directory ? name.substring(0, name.length() - 1) : name;
      int type = mode & 0170000;
      if (type != 0 && type != (directory ? 0040000 : 0100000))
        throw new IOException("SKILL_ZIP_ENTRY_TYPE");
      if ((entry.getGpFlags() & (1 | 64)) != 0
          || (entry.getCompressionMethod() != 0 && entry.getCompressionMethod() != 8))
        throw new IOException("SKILL_ZIP_FORMAT");
      checkPath(path);
      if (path.equals(PROJECTION_MARKER) || path.startsWith(PROJECTION_MARKER + "/"))
        throw new IOException("SKILL_ZIP_PATH");
      if (paths.putIfAbsent(path, directory) != null) throw new IOException("SKILL_ZIP_PATH");
      long length = entry.getUncompressedSize();
      expanded += length;
      if (length > MAX_FILE_BYTES || expanded > MAX_EXPANDED_BYTES
          || (directory && length != 0) || (DOCUMENT.equals(path) && length > SkillDocument.MAX_BYTES))
        throw new IOException("SKILL_ZIP_SIZE");
      var content = new CheckedContent((int) length, output != null || DOCUMENT.equals(path));
      LocalFileRecord.outputUncompressedData(source, entry, start, DataSinks.asDataSink(content));
      if (content.count != length || content.crc.getValue() != entry.getCrc32())
        throw new IOException("SKILL_ZIP_INTEGRITY");
      if (output != null) output.put(name, content.document.toByteArray());
      if (directory) continue;
      files.add(path);
      if (DOCUMENT.equals(path)) document = SkillDocument.parse(content.document.toByteArray());
      if (isCode(path, mode)) codeFiles.add(path);
    }
    if (central.hasRemaining()) throw new IOException("SKILL_ZIP_FORMAT");
    for (String path : paths.keySet()) {
      for (int slash = path.lastIndexOf('/'); slash >= 0; slash = path.lastIndexOf('/', slash - 1)) {
        if (Boolean.FALSE.equals(paths.get(path.substring(0, slash))))
          throw new IOException("SKILL_ZIP_PATH");
      }
    }
    if (document == null) throw new IOException("SKILL_ZIP_DOCUMENT");
    if (document.name.length() > 64 || document.description.length() > 1024)
      throw new IOException("SKILL_ZIP_DOCUMENT");
    files.sort(String::compareTo);
    codeFiles.sort(String::compareTo);
    return new Preview(document, List.copyOf(files), List.copyOf(codeFiles), document.declaresTools);
  }

  private static void checkPath(String path) throws IOException {
    if (path.getBytes(StandardCharsets.UTF_8).length > 512 || path.contains("\\")
        || path.contains(":") || path.indexOf('\ufffd') >= 0
        || path.codePoints().anyMatch(c -> Character.isISOControl(c)
            || Character.getType(c) == Character.FORMAT))
      throw new IOException("SKILL_ZIP_PATH");
    String[] parts = path.split("/", -1);
    if (parts.length > com.deepseekharness.app.backup.BackupLimits.DEPTH)
      throw new IOException("SKILL_ZIP_PATH");
    for (String part : parts) {
      if (AppForgeText.isBlank(part) || part.equals(".") || part.equals("..")
          || part.getBytes(StandardCharsets.UTF_8).length > 255)
        throw new IOException("SKILL_ZIP_PATH");
    }
  }

  private static boolean isCode(String path, int mode) {
    String lower = path.toLowerCase(Locale.ROOT);
    return (mode & 0111) != 0 || lower.startsWith("scripts/")
        || lower.matches(".*\\.(sh|bash|zsh|py|js|mjs|cjs|ts|rb|pl|php|jar|dex|apk|so|wasm|exe|bat|cmd|ps1)");
  }

  private static final class CheckedContent extends OutputStream {
    final int limit;
    final CRC32 crc = new CRC32();
    final ByteArrayOutputStream document;
    int count;

    CheckedContent(int limit, boolean keepDocument) {
      this.limit = limit;
      document = keepDocument ? new ByteArrayOutputStream(limit) : null;
    }

    @Override
    public void write(int value) throws IOException {
      if (count == limit) throw new IOException("SKILL_ZIP_SIZE");
      count++;
      crc.update(value);
      if (document != null) document.write(value);
    }

    @Override
    public void write(byte[] bytes, int offset, int length) throws IOException {
      if (length > limit - count) throw new IOException("SKILL_ZIP_SIZE");
      count += length;
      crc.update(bytes, offset, length);
      if (document != null) document.write(bytes, offset, length);
    }
  }
}
