package com.deepseekharness.app.util;

import com.deepseekharness.app.backup.BackupArchive;
import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.OutputStream;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.util.HashSet;
import java.util.Set;
import java.util.zip.ZipEntry;
import java.util.zip.CRC32;
import java.util.zip.ZipInputStream;
import java.util.zip.ZipOutputStream;

/** 单夹具资源补丁。APK 摘要绑定后才解释固定的资源表布局。 */
public final class AppForgeFixturePatch {
  public static final String PACKAGE = "cn.appforge.sprint0.closeout";
  public static final String INSTALL_PACKAGE = "cn.appforge.sprint1.modified";
  public static final String INPUT_SHA =
      "77de674c025be4a1525f7d1ce560069412cfd7ad88960f35a3877d2a8e9ae198";
  public static final String RESOURCE = "string/fixture_message";
  public static final String BEFORE = "AppForge fixture rebuilt";
  public static final String AFTER = "AppForge fixture patched";
  private static final String RESOURCES = "resources.arsc";
  private static final Set<String> PAYLOAD = Set.of("classes.dex", "AndroidManifest.xml", RESOURCES);
  private static final Set<String> SIGNATURES =
      Set.of("META-INF/FIXTURE.SF", "META-INF/FIXTURE.RSA", "META-INF/MANIFEST.MF");

  private AppForgeFixturePatch() {}

  public static String digest(byte[] bytes) {
    try {
      return BackupArchive.hex(MessageDigest.getInstance("SHA-256").digest(bytes));
    } catch (NoSuchAlgorithmException impossible) {
      throw new IllegalStateException(impossible);
    }
  }

  public static void verifyInput(byte[] input) throws IOException {
    if (!INPUT_SHA.equals(digest(input))) throw new IOException("APPFORGE_PATCH_INPUT_MISMATCH");
  }

  public static void writeUnsigned(byte[] input, OutputStream destination) throws IOException {
    verifyInput(input);
    var seen = new HashSet<String>();
    try (var source = new ZipInputStream(new ByteArrayInputStream(input));
        var output = new ZipOutputStream(destination)) {
      for (ZipEntry entry; (entry = source.getNextEntry()) != null; ) {
        String name = entry.getName();
        if (!seen.add(name)) throw new IOException("APPFORGE_PATCH_ARCHIVE_MISMATCH");
        if (SIGNATURES.contains(name)) continue;
        if (!PAYLOAD.contains(name)) throw new IOException("APPFORGE_PATCH_ARCHIVE_MISMATCH");
        var bytes = new ByteArrayOutputStream();
        byte[] buffer = new byte[8192];
        for (int count; (count = source.read(buffer)) != -1; ) bytes.write(buffer, 0, count);
        byte[] payload = bytes.toByteArray();
        if (RESOURCES.equals(name)) payload = replace(payload);
        var replacement = new ZipEntry(name);
        replacement.setTime(315532800000L);
        if (entry.getMethod() == ZipEntry.STORED) {
          var crc = new CRC32();
          crc.update(payload);
          replacement.setMethod(ZipEntry.STORED);
          replacement.setSize(payload.length);
          replacement.setCrc(crc.getValue());
        }
        output.putNextEntry(replacement);
        output.write(payload);
        output.closeEntry();
      }
      if (!seen.containsAll(PAYLOAD)) throw new IOException("APPFORGE_PATCH_ARCHIVE_MISMATCH");
    }
  }

  static byte[] replace(byte[] table) throws IOException {
    return replaceUnique(table, stringPoolEntry(BEFORE), stringPoolEntry(AFTER));
  }

  public static byte[] forSideBySideInstall(String name, byte[] payload) throws IOException {
    if (!"AndroidManifest.xml".equals(name) && !RESOURCES.equals(name)) return payload;
    return replaceUnique(payload, PACKAGE.getBytes(StandardCharsets.UTF_16LE),
        INSTALL_PACKAGE.getBytes(StandardCharsets.UTF_16LE));
  }

  private static byte[] replaceUnique(byte[] table, byte[] before, byte[] after) throws IOException {
    int match = -1;
    for (int at = 0; at <= table.length - before.length; at++) {
      if (matches(table, at, before)) {
        if (match >= 0) throw new IOException("APPFORGE_PATCH_RESOURCE_AMBIGUOUS");
        match = at;
      }
    }
    if (match < 0 || before.length != after.length)
      throw new IOException("APPFORGE_PATCH_RESOURCE_MISMATCH");
    byte[] result = table.clone();
    System.arraycopy(after, 0, result, match, after.length);
    return result;
  }

  private static boolean matches(byte[] table, int at, byte[] entry) {
    for (int i = 0; i < entry.length; i++) {
      if (table[at + i] != entry[i]) return false;
    }
    return true;
  }

  private static byte[] stringPoolEntry(String value) {
    byte[] text = value.getBytes(StandardCharsets.UTF_8);
    byte[] entry = new byte[text.length + 3];
    entry[0] = (byte) value.length();
    entry[1] = (byte) text.length;
    System.arraycopy(text, 0, entry, 2, text.length);
    return entry;
  }
}
