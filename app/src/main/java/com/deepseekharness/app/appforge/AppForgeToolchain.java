package com.deepseekharness.app.appforge;

import android.content.Context;
import androidx.annotation.RequiresApi;
import com.deepseekharness.app.backup.AndroidBackupFileSystem;
import com.deepseekharness.app.backup.BackupArchive;
import com.deepseekharness.app.backup.BackupFileSystem;
import com.deepseekharness.app.backup.BackupLimits;
import com.deepseekharness.app.core.DiagnosticLog;
import com.deepseekharness.app.runtime.TarGzipExtractor;
import com.deepseekharness.app.util.AppForgeFixturePatch;
import java.io.ByteArrayOutputStream;
import java.io.File;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.util.HashMap;
import java.util.HashSet;
import java.util.Map;
import java.util.Set;
import java.util.regex.Pattern;

/** 只从当前 APK 部署工具。候选目录校验完成前不会传给任务。 */
@RequiresApi(30)
final class AppForgeToolchain {
  // 配方声明随受管锁维护；它不替代 F11 的逐工具实际执行回执。
  static final Map<String, String> RECIPE_TOOL_VERSIONS = Map.of("jadx", "1.5.6", "apktool", "3.0.3", "aapt2", "ReVanced v1.1.0");
  static final String ERROR = "APPFORGE_HARNESS_TOOLCHAIN_INVALID";
  private static final String GUEST_PARENT = "opt/appforge-toolchains";
  private static final String INDEX = "appforge-toolchain.index";
  private static final String ARCHIVE = "appforge-toolchain.bin";
  private static final int INDEX_LIMIT = 64 * 1024;
  private static final Pattern ROW = Pattern.compile("([0-9]{1,9}) ([a-f0-9]{64}) ([01]) ([a-zA-Z0-9_./+-]+)");
  private static final Set<String> REQUIRED = Set.of("jre/bin/java", "bin/aapt2", "lib/apktool.jar", "lib/jadx.jar");
  private record Member(long size, String digest, boolean executable) {}

  private final BackupFileSystem fs = new AndroidBackupFileSystem();
  private final Map<String, Member> files = new HashMap<>();
  private final Set<String> directories = new HashSet<>();
  private final Context context;
  private final File rootfs;
  private final AppForgeHarnessJob.Cancellation cancellation;

  private AppForgeToolchain(Context context, File rootfs, AppForgeHarnessJob.Cancellation cancellation) {
    this.context = context;
    this.rootfs = rootfs;
    this.cancellation = cancellation;
  }

  static String prepare(Context context, File rootfs, AppForgeHarnessJob.Cancellation cancellation)
      throws IOException {
    try {
      return new AppForgeToolchain(context, rootfs, cancellation).prepare();
    } catch (AppForgeHarnessJob.Cancelled cancelled) {
      throw cancelled;
    } catch (IOException failure) {
      DiagnosticLog.record(context, ERROR, failure.getClass().getSimpleName());
      throw new IOException(ERROR, failure);
    }
  }

  private String prepare() throws IOException {
    byte[] index;
    try (var input = context.getAssets().open(INDEX); var output = new ByteArrayOutputStream()) {
      byte[] block = new byte[4096];
      for (int size; (size = input.read(block)) != -1; ) {
        if (output.size() + size > INDEX_LIMIT) throw new IOException("TOOLCHAIN_INDEX_LIMIT");
        output.write(block, 0, size);
      }
      index = output.toByteArray();
    }
    readIndex(index);
    String identity = AppForgeFixturePatch.digest(index);
    File root = rootfs.getCanonicalFile();
    fs.parents(root, GUEST_PARENT);
    File parent = fs.child(root, GUEST_PARENT);
    if (fs.stat(parent).type.equals("MISSING")) fs.directory(parent);
    File active = fs.child(parent, identity);
    String guestDirectory = "/" + GUEST_PARENT + "/" + identity;
    if (!fs.stat(active).type.equals("MISSING")) {
      verify(active);
      return guestDirectory;
    }
    String temporaryName = "stage-" + identity;
    File temporary = fs.child(parent, temporaryName);
    fs.removeOwned(parent, temporaryName);
    fs.directory(temporary);
    try (var input = context.getAssets().open(ARCHIVE)) {
      cancellation.check();
      TarGzipExtractor.extractAuto(input, temporary, 0);
      verify(temporary);
      cancellation.check();
      fs.move(temporary, active);
      DiagnosticLog.record(context, "APPFORGE_TOOLCHAIN_READY", identity);
      return guestDirectory;
    } catch (IOException failure) {
      try {
        fs.removeOwned(parent, temporaryName);
      } catch (IOException cleanup) {
        failure.addSuppressed(cleanup);
      }
      throw failure;
    }
  }

  private void readIndex(byte[] index) throws IOException {
    for (String line : new String(index, StandardCharsets.US_ASCII).split("\n")) {
      var row = ROW.matcher(line);
      if (!row.matches()) throw new IOException("TOOLCHAIN_INDEX_FORMAT");
      String name = row.group(4);
      BackupLimits.path(name);
      var member = new Member(Long.parseLong(row.group(1)), row.group(2), row.group(3).equals("1"));
      if (files.putIfAbsent(name, member) != null) throw new IOException("TOOLCHAIN_INDEX_DUPLICATE");
      for (int slash = name.lastIndexOf('/'); slash > 0; slash = name.lastIndexOf('/', slash - 1))
        directories.add(name.substring(0, slash));
    }
    if (!files.keySet().containsAll(REQUIRED)) throw new IOException("TOOLCHAIN_INDEX_REQUIRED");
  }

  private void verify(File root) throws IOException {
    if (verifyDirectory(root, "") != files.size()) throw new IOException("TOOLCHAIN_FILES_MISSING");
  }

  private int verifyDirectory(File folder, String prefix) throws IOException {
    int verified = 0;
    for (String name : fs.list(folder)) {
      cancellation.check();
      String path = prefix + name;
      File child = fs.child(folder, name);
      var node = fs.stat(child);
      if (node.type.equals("DIRECTORY") && directories.contains(path)) {
        verified += verifyDirectory(child, path + "/");
      } else {
        Member expected = files.get(path);
        if (!node.type.equals("FILE") || expected == null || node.size != expected.size
            || ((node.mode & 0100) != 0) != expected.executable)
          throw new IOException("TOOLCHAIN_MEMBER_MISMATCH");
        MessageDigest digest = sha256();
        try (var input = fs.read(child, node)) {
          byte[] block = new byte[64 * 1024];
          for (int size; (size = input.read(block)) != -1; ) {
            cancellation.check();
            digest.update(block, 0, size);
          }
        }
        if (!BackupArchive.hex(digest.digest()).equals(expected.digest))
          throw new IOException("TOOLCHAIN_DIGEST_MISMATCH");
        verified++;
      }
    }
    return verified;
  }

  private static MessageDigest sha256() {
    try {
      return MessageDigest.getInstance("SHA-256");
    } catch (NoSuchAlgorithmException impossible) {
      throw new AssertionError(impossible);
    }
  }
}
