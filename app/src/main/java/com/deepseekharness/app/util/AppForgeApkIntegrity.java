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
  private static final int V1_METADATA_ENTRIES = 3;
  static final String JAR_MANIFEST = "META-INF/MANIFEST.MF";
  private static final java.util.regex.Pattern V1_METADATA_NAME =
      java.util.regex.Pattern.compile("META-INF/[A-Za-z0-9_-]{1,8}\\.(?:SF|RSA|DSA|EC)");
  static final String PAYLOAD_MISMATCH = "APPFORGE_SIGNED_PAYLOAD_MISMATCH";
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
    samePayload(unsigned, signed, Set.of());
  }

  // 仅由已完成密码学验签的签名协作者传入；默认比较仍不排除任何条目。
  static void samePayload(Path unsigned, Path signed, Set<String> signatureMetadata) throws IOException {
    if (!signatureMetadata.isEmpty() && (signatureMetadata.size() != V1_METADATA_ENTRIES
        || !signatureMetadata.contains(JAR_MANIFEST)
        || signatureMetadata.stream().anyMatch(name -> !name.equals(JAR_MANIFEST)
            && !V1_METADATA_NAME.matcher(name).matches())))
      throw new IOException(PAYLOAD_MISMATCH);
    try (var before = new ZipFile(unsigned.toFile()); var after = new ZipFile(signed.toFile())) {
      Set<String> names = names(before, signatureMetadata.size());
      Set<String> resultNames = names(after, signatureMetadata.size());
      if (!resultNames.containsAll(signatureMetadata)) throw new IOException(PAYLOAD_MISMATCH);
      names.removeAll(signatureMetadata);
      resultNames.removeAll(signatureMetadata);
      if (names.size() > MAX_ENTRIES || !names.equals(resultNames)) throw new IOException(PAYLOAD_MISMATCH);
      long total = 0;
      byte[] left = new byte[8192], right = new byte[8192];
      for (String name : names) {
        var source = before.getEntry(name);
        var result = after.getEntry(name);
        if (source.getSize() < 0 || source.getSize() != result.getSize()
            || source.isDirectory() != result.isDirectory()
            || source.getSize() > MAX_CONTENT_BYTES - total) throw new IOException(PAYLOAD_MISMATCH);
        total += source.getSize();
        long observed = 0;
        try (var a = before.getInputStream(source); var b = after.getInputStream(result)) {
          for (int n; (n = a.read(left)) != -1; ) {
            observed += n;
            if (observed > source.getSize()) throw new IOException(PAYLOAD_MISMATCH);
            int at = 0;
            while (at < n) {
              int read = b.read(right, at, n - at);
              if (read < 0) throw new IOException(PAYLOAD_MISMATCH);
              at += read;
            }
            for (int i = 0; i < n; i++) if (left[i] != right[i]) throw new IOException(PAYLOAD_MISMATCH);
          }
          if (observed != source.getSize() || b.read() != -1) throw new IOException(PAYLOAD_MISMATCH);
        }
      }
    }
  }

  private static Set<String> names(ZipFile zip, int metadataEntries) throws IOException {
    if (zip.size() < 1 || zip.size() > MAX_ENTRIES + metadataEntries) throw new IOException(PAYLOAD_MISMATCH);
    var names = new HashSet<String>();
    var entries = zip.entries();
    while (entries.hasMoreElements()) {
      String name = entries.nextElement().getName();
      if (name.isEmpty() || name.startsWith("/") || name.contains("\\") || !names.add(name))
        throw new IOException(PAYLOAD_MISMATCH);
      for (String part : name.split("/", -1)) if (part.equals("..") || part.equals(".")) throw new IOException(PAYLOAD_MISMATCH);
    }
    return names;
  }

  private static MessageDigest sha256() {
    try { return MessageDigest.getInstance("SHA-256"); }
    catch (NoSuchAlgorithmException impossible) { throw new IllegalStateException(impossible); }
  }
}
