package com.deepseekharness.app.skills;

import androidx.annotation.RequiresApi;
import com.deepseekharness.app.backup.BackupArchive;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.LinkOption;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;
import java.nio.file.StandardOpenOption;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import org.json.JSONException;
import org.json.JSONObject;

/** 保留用户确认过的本地版本。收件箱位于 Harness 搜索路径之外。 */
@RequiresApi(30)
public final class SkillZipInbox {
  private final Path root;

  public SkillZipInbox(Path noBackup) {
    root = noBackup.resolve("appforge/skills/inbox");
  }

  public static final class Prepared {
    public final SkillZip.Preview preview;
    public final String sha;
    private final byte[] bytes;

    private Prepared(byte[] archive) throws IOException {
      if (archive.length > SkillZip.MAX_ARCHIVE_BYTES) throw new IOException("SKILL_ZIP_SIZE");
      bytes = archive.clone();
      preview = SkillZip.inspect(bytes);
      try {
        sha = BackupArchive.hex(MessageDigest.getInstance("SHA-256").digest(bytes));
      } catch (NoSuchAlgorithmException impossible) {
        throw new IllegalStateException(impossible);
      }
    }
  }

  public static Prepared prepare(byte[] archive) throws IOException {
    return new Prepared(archive);
  }

  public void retain(Prepared approved) throws IOException {
    synchronized (SkillZipInbox.class) {
      Files.createDirectories(root);
      Path target = root.resolve(approved.sha);
      if (Files.exists(target, LinkOption.NOFOLLOW_LINKS)) throw new IOException("SKILL_ZIP_EXISTS");
      Path staged = Files.createTempDirectory(root, ".import-");
      try {
        Files.write(staged.resolve("skill.zip"), approved.bytes, StandardOpenOption.CREATE_NEW);
        var receipt = new JSONObject()
            .put("name", approved.preview.document().name)
            .put("source", "local-zip")
            .put("state", "DISABLED")
            .put("archiveSha256", approved.sha)
            .put("importedAtMs", System.currentTimeMillis())
            .put("versionLocked", true);
        Files.write(staged.resolve("receipt.json"), receipt.toString().getBytes(StandardCharsets.UTF_8),
            StandardOpenOption.CREATE_NEW);
        Files.move(staged, target, StandardCopyOption.ATOMIC_MOVE);
      } catch (JSONException invalid) {
        throw new IOException("SKILL_ZIP_RECEIPT", invalid);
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
