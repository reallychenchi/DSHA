package com.deepseekharness.app.util;

import com.deepseekharness.app.backup.BackupArchive;
import java.io.Closeable;
import java.io.DataInputStream;
import java.io.EOFException;
import java.io.File;
import java.io.IOException;
import java.io.InputStream;
import java.nio.ByteBuffer;
import java.nio.channels.FileChannel;
import java.nio.file.StandardOpenOption;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.util.Arrays;
import java.util.UUID;

/** 单 APK 任务仅持有一个文件句柄。调用方的文件名不会参与宿主路径解析。 */
public final class AppForgeWorkspace implements Closeable {
  public static final String INPUT = "input.apk";
  private static final long MAX_BYTES = 64L * 1024 * 1024;
  private static final byte[] ZIP_HEADER = {'P', 'K', 3, 4};
  private final UUID id = UUID.randomUUID();
  private final FileChannel apk;

  private AppForgeWorkspace(FileChannel apk) {
    this.apk = apk;
  }

  public static AppForgeWorkspace stage(File cache, InputStream source) throws IOException {
    byte[] header = new byte[ZIP_HEADER.length];
    try {
      new DataInputStream(source).readFully(header);
    } catch (EOFException shortInput) {
      throw new IOException("APPFORGE_APK_HEADER", shortInput);
    }
    if (!Arrays.equals(header, ZIP_HEADER)) throw new IOException("APPFORGE_APK_HEADER");
    File slot = new File(cache, "appforge-task-" + UUID.randomUUID() + ".apk");
    // Linux 在返回句柄前移除文件名。CREATE_NEW 不允许接管既有文件或链接。
    FileChannel file = FileChannel.open(slot.toPath(), StandardOpenOption.CREATE_NEW,
        StandardOpenOption.READ, StandardOpenOption.WRITE, StandardOpenOption.DELETE_ON_CLOSE);
    try {
      if (slot.exists()) throw new IOException("APPFORGE_WORKSPACE_UNLINK_FAILED");
      byte[] buffer = new byte[64 * 1024];
      var prefix = ByteBuffer.wrap(header);
      while (prefix.hasRemaining()) file.write(prefix);
      long size = header.length;
      for (int count; (count = source.read(buffer)) != -1; ) {
        size += count;
        if (size > MAX_BYTES) throw new IOException("APPFORGE_APK_SIZE");
        ByteBuffer chunk = ByteBuffer.wrap(buffer, 0, count);
        while (chunk.hasRemaining()) file.write(chunk);
      }
      return new AppForgeWorkspace(file);
    } catch (IOException | RuntimeException failure) {
      try {
        file.close();
      } catch (IOException close) {
        failure.addSuppressed(close);
      }
      throw failure;
    }
  }

  public UUID id() {
    return id;
  }

  public String inspect(String file) throws IOException {
    if (!INPUT.equals(file)) throw new IOException("APPFORGE_APK_PATH_REJECTED");
    MessageDigest digest;
    try {
      digest = MessageDigest.getInstance("SHA-256");
    } catch (NoSuchAlgorithmException impossible) {
      throw new IllegalStateException(impossible);
    }
    ByteBuffer buffer = ByteBuffer.allocate(64 * 1024);
    long size = 0;
    int count;
    while ((count = apk.read(buffer, size)) > 0) {
      digest.update(buffer.array(), 0, count);
      size += count;
      buffer.clear();
    }
    return "SHA-256 " + BackupArchive.hex(digest.digest()) + "\n" + size + " B";
  }

  @Override
  public void close() throws IOException {
    apk.close();
  }
}
