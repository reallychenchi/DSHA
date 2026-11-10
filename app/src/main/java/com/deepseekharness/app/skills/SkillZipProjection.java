package com.deepseekharness.app.skills;

import androidx.annotation.RequiresApi;
import com.deepseekharness.app.backup.BackupControl;
import com.deepseekharness.app.backup.BackupFileSystem;
import com.deepseekharness.app.backup.BackupJson;
import com.deepseekharness.app.util.SkillDocument;
import java.io.File;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.util.Arrays;
import java.util.HashMap;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.TreeSet;
import java.util.UUID;

/** 原子切换已审核归档的技能目录，收件回执保持不可变。 */
@RequiresApi(30)
public final class SkillZipProjection {
  private static final String INACTIVE = "inactive";
  private static final String SWITCH = ".switch-";
  private static final int RECORD_LIMIT = 4096;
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

  /** 只返回当前启用且与审核归档逐文件一致的版本。 */
  public Map<String, byte[]> snapshot(SkillZipInbox.Version version) throws IOException {
    if (!enabled(version)) throw new IOException("APPFORGE_RECIPE_SKILL_CHANGED");
    var files = SkillZip.unpack(inbox.archive(fs, version));
    var expected = tree(files);
    expected.put(SkillZip.PROJECTION_MARKER, markerBytes(version));
    requireExact(activePath(version), expected);
    return files;
  }

  public record Declaration(String name, String before, String after) {}
  public record Review(List<String> added, List<String> removed, List<String> changed,
      List<String> executable, List<String> changedExecutable, List<String> removedExecutable,
      List<Declaration> declarations) {}

  public Review review(SkillZipInbox.Version current, SkillZipInbox.Version candidate) throws IOException {
    requirePair(current, candidate);
    byte[] oldZip = inbox.archive(fs, current), newZip = inbox.archive(fs, candidate);
    var old = SkillZip.unpack(oldZip);
    var next = SkillZip.unpack(newZip);
    var added = new ArrayList<String>();
    var removed = new ArrayList<String>();
    var changed = new ArrayList<String>();
    var paths = new TreeSet<>(old.keySet());
    paths.addAll(next.keySet());
    for (String path : paths) {
      if (!old.containsKey(path)) added.add(path);
      else if (!next.containsKey(path)) removed.add(path);
      else if (!Arrays.equals(old.get(path), next.get(path))) changed.add(path);
    }
    var before = SkillZip.inspect(oldZip);
    var after = SkillZip.inspect(newZip);
    var executable = new ArrayList<>(after.codeFiles());
    executable.removeAll(before.codeFiles());
    var changedExecutable = new ArrayList<>(after.codeFiles());
    changedExecutable.retainAll(before.codeFiles());
    changedExecutable.retainAll(changed);
    var removedExecutable = new ArrayList<>(before.codeFiles());
    removedExecutable.removeAll(after.codeFiles());
    var declarations = new ArrayList<Declaration>();
    var keys = new TreeSet<>(before.document().declarations.keySet());
    keys.addAll(after.document().declarations.keySet());
    for (String key : keys) {
      String a = before.document().declarations.getOrDefault(key, "");
      String b = after.document().declarations.getOrDefault(key, "");
      if (!a.equals(b)) declarations.add(new Declaration(key, a, b));
    }
    if (before.document().modelInvocable != after.document().modelInvocable)
      declarations.add(new Declaration("model-invocable", String.valueOf(before.document().modelInvocable),
          String.valueOf(after.document().modelInvocable)));
    if (before.document().userInvocable != after.document().userInvocable)
      declarations.add(new Declaration("user-invocable", String.valueOf(before.document().userInvocable),
          String.valueOf(after.document().userInvocable)));
    return new Review(List.copyOf(added), List.copyOf(removed), List.copyOf(changed),
        List.copyOf(executable), List.copyOf(changedExecutable), List.copyOf(removedExecutable),
        List.copyOf(declarations));
  }

  public void switchVersion(SkillZipInbox.Version current, SkillZipInbox.Version candidate)
      throws IOException {
    requirePair(current, candidate);
    File root = inbox.rootDirectory();
    String recordName = SWITCH + current.name();
    File record = fs.child(root, recordName);
    if (!fs.stat(record).type.equals("MISSING")) throw new IOException("SKILL_ZIP_SWITCH_PENDING");
    File destination = activePath(current);
    Map<String, byte[]> previous = expected(current);
    requireExact(destination, previous);
    File oldSlot = fs.child(inbox.versionDirectory(fs, current), INACTIVE);
    if (!fs.stat(oldSlot).type.equals("MISSING")) throw new IOException("SKILL_ZIP_SWITCH_CONFLICT");
    File directory = inbox.versionDirectory(fs, candidate);
    File nextSlot = fs.child(directory, INACTIVE);
    var next = expected(candidate);
    if (fs.stat(nextSlot).type.equals("MISSING")) createInactive(directory, nextSlot, next);
    else requireExact(nextSlot, next);
    fs.atomic(root, recordName, BackupJson.write(
        Map.of("from", current.sha(), "to", candidate.sha()), RECORD_LIMIT));
    try {
      fs.move(destination, oldSlot);
      fs.move(nextSlot, destination);
    } catch (IOException failure) {
      try {
        recover(record);
        if (enabled(candidate)) return;
      } catch (IOException recovery) {
        failure.addSuppressed(recovery);
      }
      throw failure;
    }
    clearRecord(record);
  }

  /** 中断在启用前则恢复旧版。已发布新版时只清理日志。 */
  public void recoverSwitches() throws IOException {
    File root = inbox.rootDirectory();
    if (fs.stat(root).type.equals("MISSING")) return;
    for (String name : fs.list(root))
      if (name.matches("\\.switch-[a-z0-9]+(?:-[a-z0-9]+)*")) recover(fs.child(root, name));
  }

  private void recover(File record) throws IOException {
    var journal = BackupJson.read(fs.small(record, RECORD_LIMIT), RECORD_LIMIT);
    var previous = inbox.version(fs, BackupJson.string(journal, "from"));
    var next = inbox.version(fs, BackupJson.string(journal, "to"));
    if (!record.getName().equals(SWITCH + previous.name()) || !sameSeries(previous, next))
      throw new IOException("SKILL_ZIP_SWITCH_CONFLICT");
    File target = activePath(previous);
    if (enabled(next)) requireExact(target, expected(next));
    else if (enabled(previous)) requireExact(target, expected(previous));
    else {
      if (!fs.stat(target).type.equals("MISSING")) throw new IOException("SKILL_ZIP_SWITCH_CONFLICT");
      File inactive = fs.child(inbox.versionDirectory(fs, previous), INACTIVE);
      requireExact(inactive, expected(previous));
      fs.move(inactive, target);
    }
    clearRecord(record);
  }

  private void clearRecord(File record) throws IOException {
    fs.delete(record);
    fs.syncDirectory(record.getParentFile());
  }

  public void uninstall(SkillZipInbox.Version version) throws IOException {
    File directory = inbox.versionDirectory(fs, version);
    if (enabled(version)) throw new IOException("SKILL_ZIP_DISABLE_FIRST");
    File inactive = fs.child(directory, INACTIVE);
    var expected = expected(version);
    if (!fs.stat(inactive).type.equals("MISSING")) requireExact(inactive, expected);
    for (String name : fs.list(directory))
      if (!List.of("receipt.json", "skill.zip", INACTIVE).contains(name))
        throw new IOException("SKILL_ZIP_PROJECTION_CHANGED");
    File root = inbox.rootDirectory();
    String retired = ".removed-" + UUID.randomUUID();
    fs.move(directory, fs.child(root, retired));
    fs.removeOwned(root, retired);
  }

  private void requirePair(SkillZipInbox.Version current, SkillZipInbox.Version candidate)
      throws IOException {
    if (current.equals(candidate) || !sameSeries(current, candidate) || !enabled(current))
      throw new IOException("SKILL_ZIP_SWITCH_CONFLICT");
  }

  private static boolean sameSeries(SkillZipInbox.Version a, SkillZipInbox.Version b) {
    var x = a.origin();
    var y = b.origin();
    return a.name().equals(b.name()) && x.source().equals(y.source()) && x.owner().equals(y.owner())
        && x.slug().equals(y.slug()) && x.directory().equals(y.directory());
  }

  private File activePath(SkillZipInbox.Version version) throws IOException {
    return fs.child(imports.home(), "skills/" + version.name());
  }

  /** 调用方持有环境任务及维护锁。返回是否实际切换。已有普通技能和修改过的投影保留。 */
  public boolean setEnabled(SkillZipInbox.Version version, boolean requested) throws IOException {
    File directory = inbox.versionDirectory(fs, version);
    Map<String, byte[]> expected = expected(version);
    File skills = fs.child(imports.home(), "skills");
    boolean active = enabled(version);
    if (!requested && !active) return false;
    if (requested && active) {
      requireExact(fs.child(skills, version.name()), expected);
      return false;
    }
    File inactive = fs.child(directory, INACTIVE);
    if (!requested) {
      File destination = fs.child(skills, version.name());
      requireExact(destination, expected);
      fs.move(destination, inactive);
      return true;
    }

    imports.rejectName(version.name(), new BackupControl(null));
    if (fs.stat(skills).type.equals("MISSING")) fs.directory(skills);
    if (fs.stat(inactive).type.equals("MISSING")) createInactive(directory, inactive, expected);
    else requireExact(inactive, expected);
    fs.move(inactive, fs.child(skills, version.name()));
    return true;
  }

  private Map<String, byte[]> expected(SkillZipInbox.Version version) throws IOException {
    Map<String, byte[]> contents = SkillZip.unpack(inbox.archive(fs, version));
    if (!version.name().equals(SkillDocument.parse(contents.get("SKILL.md")).name))
      throw new IOException("SKILL_ZIP_RECEIPT");
    Map<String, byte[]> expected = tree(contents);
    expected.put(SkillZip.PROJECTION_MARKER, markerBytes(version));
    return expected;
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
