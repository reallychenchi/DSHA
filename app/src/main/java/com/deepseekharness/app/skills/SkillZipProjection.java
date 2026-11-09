package com.deepseekharness.app.skills;

import androidx.annotation.RequiresApi;
import com.deepseekharness.app.backup.BackupControl;
import com.deepseekharness.app.backup.BackupFileSystem;
import java.io.File;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.util.Arrays;
import java.util.HashMap;
import java.util.Map;
import java.util.UUID;

/** 原子切换已审核归档的技能目录，收件回执保持不可变。 */
@RequiresApi(30)
public final class SkillZipProjection {
  private static final String INACTIVE = "inactive";
  private final BackupFileSystem fs;
  private final SkillImports imports;
  private final SkillZipInbox inbox;

  public SkillZipProjection(BackupFileSystem fs, File files, SkillZipInbox inbox) {
    this.fs = fs;
    this.imports = new SkillImports(fs, files);
    this.inbox = inbox;
  }

  public boolean enabled(SkillZipInbox.Version version) throws IOException {
    File skills = fs.child(imports.home(), "skills");
    if (fs.stat(skills).type.equals("MISSING")) return false;
    File destination = fs.child(skills, version.name());
    if (!fs.stat(destination).type.equals("DIRECTORY")) return false;
    File marker = fs.child(destination, SkillZip.PROJECTION_MARKER);
    if (fs.stat(marker).type.equals("MISSING")) return false;
    return Arrays.equals(markerBytes(version), fs.small(marker, 64));
  }

  /** 调用方持有环境任务及维护锁。已有的普通技能和修改过的投影保留。 */
  public void setEnabled(SkillZipInbox.Version version, boolean requested) throws IOException {
    File directory = inbox.versionDirectory(fs, version);
    byte[] archive = inbox.archive(fs, version);
    Map<String, byte[]> contents = SkillZip.unpack(archive);
    var document = com.deepseekharness.app.util.SkillDocument.parse(contents.get("SKILL.md"));
    if (!version.name().equals(document.name)) throw new IOException("SKILL_ZIP_RECEIPT");
    Map<String, byte[]> expected = tree(contents);
    expected.put(SkillZip.PROJECTION_MARKER, markerBytes(version));
    File skills = fs.child(imports.home(), "skills");
    boolean active = enabled(version);
    if (!requested && !active) return;
    if (requested && active) {
      requireExact(fs.child(skills, version.name()), expected);
      return;
    }
    File inactive = fs.child(directory, INACTIVE);
    if (!requested) {
      File destination = fs.child(skills, version.name());
      requireExact(destination, expected);
      fs.move(destination, inactive);
      return;
    }

    imports.rejectName(version.name(), new BackupControl(null));
    if (fs.stat(skills).type.equals("MISSING")) fs.directory(skills);
    if (fs.stat(inactive).type.equals("MISSING")) createInactive(directory, inactive, expected);
    else requireExact(inactive, expected);
    fs.move(inactive, fs.child(skills, version.name()));
  }

  private void createInactive(File directory, File inactive, Map<String, byte[]> expected)
      throws IOException {
    String stageName = ".projection-" + UUID.randomUUID();
    File stage = fs.child(directory, stageName);
    fs.directory(stage);
    try {
      for (var entry : expected.entrySet()) {
        if (entry.getValue() == null) continue;
        fs.parents(stage, entry.getKey());
        try (var output = fs.create(fs.child(stage, entry.getKey()))) {
          output.write(entry.getValue());
        }
      }
      for (var entry : expected.entrySet()) {
        if (entry.getValue() != null) continue;
        fs.parents(stage, entry.getKey());
        File member = fs.child(stage, entry.getKey());
        if (fs.stat(member).type.equals("MISSING")) fs.directory(member);
      }
      requireExact(stage, expected);
      fs.syncDirectory(stage);
      fs.move(stage, inactive);
    } catch (IOException failure) {
      try {
        fs.removeOwned(directory, stageName);
      } catch (IOException cleanup) {
        failure.addSuppressed(cleanup);
      }
      throw failure;
    }
  }

  private static Map<String, byte[]> tree(Map<String, byte[]> contents) {
    Map<String, byte[]> tree = new HashMap<>();
    for (var entry : contents.entrySet()) {
      String key = entry.getKey();
      boolean directory = key.endsWith("/");
      String path = directory ? key.substring(0, key.length() - 1) : key;
      tree.put(path, directory ? null : entry.getValue());
      for (int slash = path.lastIndexOf('/'); slash >= 0; slash = path.lastIndexOf('/', slash - 1))
        tree.putIfAbsent(path.substring(0, slash), null);
    }
    return tree;
  }

  private void requireExact(File root, Map<String, byte[]> expected) throws IOException {
    var remaining = new HashMap<>(expected);
    inspectDirectory(root, "", remaining);
    if (!remaining.isEmpty()) throw new IOException("SKILL_ZIP_PROJECTION_CHANGED");
  }

  private void inspectDirectory(File directory, String prefix, Map<String, byte[]> remaining)
      throws IOException {
    if (!fs.stat(directory).type.equals("DIRECTORY"))
      throw new IOException("SKILL_ZIP_PROJECTION_CHANGED");
    for (String name : fs.list(directory)) {
      String relative = prefix + name;
      if (!remaining.containsKey(relative)) throw new IOException("SKILL_ZIP_PROJECTION_CHANGED");
      File member = fs.child(directory, name);
      byte[] expected = remaining.remove(relative);
      if (expected == null) inspectDirectory(member, relative + "/", remaining);
      else if (!Arrays.equals(expected, fs.small(member, expected.length)))
        throw new IOException("SKILL_ZIP_PROJECTION_CHANGED");
    }
  }

  private static byte[] markerBytes(SkillZipInbox.Version version) {
    return version.sha().getBytes(StandardCharsets.US_ASCII);
  }
}
