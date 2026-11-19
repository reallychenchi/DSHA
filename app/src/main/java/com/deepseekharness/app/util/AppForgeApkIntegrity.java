package com.deepseekharness.app.util;

import com.deepseekharness.app.backup.BackupArchive;
import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.LinkOption;
import java.nio.file.Path;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.util.HashSet;
import java.util.Set;
import java.util.zip.ZipFile;

/** 有界流式核验，不把通用 APK 的所有载荷一次性载入内存。 */
public final class AppForgeApkIntegrity {
  public static final long MAX_APK_BYTES = 64L * 1024 * 1024;
  private static final long MAX_CONTENT_BYTES = 128L * 1024 * 1024;
  private static final int MAX_ENTRIES = 4096;
  private static final String INVALID = "APPFORGE_SIGNED_PAYLOAD_MISMATCH";
  private AppForgeApkIntegrity() {}

  public static String hash(java.io.InputStream input, long maximum) throws IOException {
    return transfer(input, null, maximum);
  }

  public static String copy(java.io.InputStream input, java.io.OutputStream output, long maximum) throws IOException {
    if (output == null) throw new IllegalArgumentException("output");
    return transfer(input, output, maximum);
  }

  private static String transfer(java.io.InputStream input, java.io.OutputStream output, long maximum) throws IOException {
    var digest = sha256();
    byte[] buffer = new byte[8192];
    long count = 0;
    for (int size; (size = input.read(buffer)) != -1; ) {
      count += size;
      if (count > maximum) throw new IOException("APPFORGE_HARNESS_APK_INVALID");
      digest.update(buffer, 0, size);
      if (output != null) output.write(buffer, 0, size);
    }
    return BackupArchive.hex(digest.digest());
  }

  public static String hash(Path file, long maximum) throws IOException {
    if (!Files.isRegularFile(file, LinkOption.NOFOLLOW_LINKS) || Files.size(file) > maximum)
      throw new IOException("APPFORGE_HARNESS_APK_INVALID");
    var digest = sha256();
    long count = 0;
    try (var input = Files.newInputStream(file, LinkOption.NOFOLLOW_LINKS)) {
      byte[] buffer = new byte[8192];
      for (int size; (size = input.read(buffer)) != -1; ) {
        count += size;
        if (count > maximum) throw new IOException("APPFORGE_HARNESS_APK_INVALID");
        digest.update(buffer, 0, size);
      }
    }
    if (count != Files.size(file)) throw new IOException("APPFORGE_HARNESS_INPUT_CHANGED");
    return BackupArchive.hex(digest.digest());
  }

  public static void samePayload(Path unsigned, Path signed) throws IOException {
    try (var before = new ZipFile(unsigned.toFile()); var after = new ZipFile(signed.toFile())) {
      Set<String> names = names(before);
      if (!names.equals(names(after))) throw new IOException(INVALID);
      long total = 0;
      byte[] left = new byte[8192], right = new byte[8192];
      for (String name : names) {
        var source = before.getEntry(name);
        var result = after.getEntry(name);
        if (source.getSize() < 0 || source.getSize() != result.getSize()
            || source.isDirectory() != result.isDirectory()
            || source.getSize() > MAX_CONTENT_BYTES - total) throw new IOException(INVALID);
        total += source.getSize();
        long observed = 0;
        try (var a = before.getInputStream(source); var b = after.getInputStream(result)) {
          for (int n; (n = a.read(left)) != -1; ) {
            observed += n;
            if (observed > source.getSize()) throw new IOException(INVALID);
            int at = 0;
            while (at < n) {
              int read = b.read(right, at, n - at);
              if (read < 0) throw new IOException(INVALID);
              at += read;
            }
            for (int i = 0; i < n; i++) if (left[i] != right[i]) throw new IOException(INVALID);
          }
          if (observed != source.getSize() || b.read() != -1) throw new IOException(INVALID);
        }
      }
    }
  }

  private static Set<String> names(ZipFile zip) throws IOException {
    if (zip.size() < 1 || zip.size() > MAX_ENTRIES) throw new IOException(INVALID);
    var names = new HashSet<String>();
    var entries = zip.entries();
    while (entries.hasMoreElements()) {
      String name = entries.nextElement().getName();
      if (name.isEmpty() || name.startsWith("/") || name.contains("\\") || !names.add(name))
        throw new IOException(INVALID);
      for (String part : name.split("/", -1)) if (part.equals("..") || part.equals(".")) throw new IOException(INVALID);
    }
    return names;
  }

  private static MessageDigest sha256() {
    try { return MessageDigest.getInstance("SHA-256"); }
    catch (NoSuchAlgorithmException impossible) { throw new IllegalStateException(impossible); }
  }
}
