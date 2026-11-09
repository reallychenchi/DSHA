package com.deepseekharness.app.skills;

import androidx.annotation.RequiresApi;
import com.deepseekharness.app.backup.BackupArchive;
import com.deepseekharness.app.backup.BackupFileSystem;
import com.deepseekharness.app.backup.BackupJson;
import java.io.File;
import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.LinkOption;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;
import java.nio.file.StandardOpenOption;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;
import java.util.Map;

/** 保留用户确认过的本地版本。收件箱位于 Harness 搜索路径之外。 */
@RequiresApi(30)
public final class SkillZipInbox {
  private static final int MAX_VERSIONS = 128;
  private static final int RECEIPT_LIMIT = 4096;
  private final Path root;
  private static final Origin LOCAL = new Origin("local-zip", "", "", "");

  public SkillZipInbox(Path noBackup) {
    root = noBackup.resolve("appforge/skills/inbox");
  }

  public static final class Prepared {
    public final SkillZip.Preview preview;
    public final String sha;
    public final Origin origin;
    private final byte[] bytes;

    private Prepared(byte[] archive, Origin origin) throws IOException {
      if (archive.length > SkillZip.MAX_ARCHIVE_BYTES) throw new IOException("SKILL_ZIP_SIZE");
      bytes = archive.clone();
      preview = SkillZip.inspect(bytes);
      sha = digest(bytes);
      this.origin = origin;
    }
  }

  public static Prepared prepare(byte[] archive) throws IOException {
    return new Prepared(archive, LOCAL);
  }

  static Prepared prepare(byte[] archive, Origin origin) throws IOException {
    return new Prepared(archive, origin);
  }

  static String digest(byte[] bytes) {
    try {
      return BackupArchive.hex(MessageDigest.getInstance("SHA-256").digest(bytes));
    } catch (NoSuchAlgorithmException impossible) {
      throw new IllegalStateException(impossible);
    }
  }

  public record Origin(String source, String owner, String slug, String release, String directory) {
    public Origin(String source, String owner, String slug, String release) {
      this(source, owner, slug, release, "");
    }

    public String label() {
      return owner.isEmpty() ? source : source + " · " + owner + "/" + slug + "@" + release
          + (directory.isEmpty() ? "" : "\n" + directory);
    }
  }

  public record Version(String name, String sha, Origin origin) {}

  File rootDirectory() {
    return root.toFile();
  }

  public List<Version> list(BackupFileSystem fs) throws IOException {
    var directory = root.toFile();
    if (fs.stat(directory).type.equals("MISSING")) return List.of();
    if (!fs.stat(directory).type.equals("DIRECTORY")) throw new IOException("SKILL_ZIP_RECEIPT");
    List<Version> versions = new ArrayList<>();
    for (String name : fs.list(directory)) {
      if (!name.matches("[a-f0-9]{64}")) continue;
      versions.add(version(fs, name));
      if (versions.size() > MAX_VERSIONS) throw new IOException("SKILL_ZIP_ENTRY_LIMIT");
    }
    versions.sort(Comparator.comparing(Version::name).thenComparing(Version::sha));
    return List.copyOf(versions);
  }

  Version version(BackupFileSystem fs, String sha) throws IOException {
    if (!sha.matches("[a-f0-9]{64}")) throw new IOException("SKILL_ZIP_RECEIPT");
    File receipt = fs.child(root.toFile(), sha + "/receipt.json");
    var data = BackupJson.read(fs.small(receipt, RECEIPT_LIMIT), RECEIPT_LIMIT);
    String name = BackupJson.string(data, "name");
    if (!name.matches("[a-z0-9]+(?:-[a-z0-9]+)*") || name.length() > 64
        || !sha.equals(data.get("archiveSha256")) || !Boolean.TRUE.equals(data.get("versionLocked")))
      throw new IOException("SKILL_ZIP_RECEIPT");
    String source = BackupJson.string(data, "source");
    var origin = source.equals(LOCAL.source) ? LOCAL : new Origin(source,
        BackupJson.string(data, "owner"), BackupJson.string(data, "slug"),
        BackupJson.string(data, "release"),
        data.containsKey("directory") ? BackupJson.string(data, "directory") : "");
    return new Version(name, sha, origin);
  }

  File versionDirectory(BackupFileSystem fs, Version version) throws IOException {
    if (!version.equals(version(fs, version.sha()))) throw new IOException("SKILL_ZIP_RECEIPT");
    return fs.child(root.toFile(), version.sha());
  }

  byte[] archive(BackupFileSystem fs, Version version) throws IOException {
    File source = fs.child(versionDirectory(fs, version), "skill.zip");
    byte[] bytes = fs.small(source, SkillZip.MAX_ARCHIVE_BYTES);
    if (!version.sha().equals(digest(bytes))) throw new IOException("SKILL_ZIP_INTEGRITY");
    return bytes;
  }

  public void retain(Prepared approved) throws IOException {
    synchronized (SkillZipInbox.class) {
      Files.createDirectories(root);
      Path target = root.resolve(approved.sha);
      if (Files.exists(target, LinkOption.NOFOLLOW_LINKS)) throw new IOException("SKILL_ZIP_EXISTS");
      try (var entries = Files.list(root)) {
        if (entries.filter(path -> path.getFileName().toString().matches("[a-f0-9]{64}"))
            .limit(MAX_VERSIONS).count() == MAX_VERSIONS)
          throw new IOException("SKILL_ZIP_ENTRY_LIMIT");
      }
      Path staged = Files.createTempDirectory(root, ".import-");
      try {
        Files.write(staged.resolve("skill.zip"), approved.bytes, StandardOpenOption.CREATE_NEW);
        var origin = approved.origin;
        var receipt = Map.of("name", approved.preview.document().name, "source", origin.source,
            "state", "DISABLED", "archiveSha256", approved.sha,
            "importedAtMs", System.currentTimeMillis(), "versionLocked", true,
            "owner", origin.owner, "slug", origin.slug, "release", origin.release, "directory", origin.directory);
        Files.write(staged.resolve("receipt.json"), BackupJson.write(receipt, RECEIPT_LIMIT),
            StandardOpenOption.CREATE_NEW);
        Files.move(staged, target, StandardCopyOption.ATOMIC_MOVE);
      } finally {
        if (Files.exists(staged, LinkOption.NOFOLLOW_LINKS)) {
          Files.deleteIfExists(staged.resolve("receipt.json"));
          Files.deleteIfExists(staged.resolve("skill.zip"));
          Files.deleteIfExists(staged);
        }
      }
    }
  }
}
