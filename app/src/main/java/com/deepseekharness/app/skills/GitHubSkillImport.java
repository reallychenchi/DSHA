package com.deepseekharness.app.skills;

import android.content.Context;
import androidx.annotation.RequiresApi;
import com.deepseekharness.app.core.AppForgeAccess;
import com.deepseekharness.app.core.HarnessController;
import com.deepseekharness.app.core.RuntimeTasks;
import com.deepseekharness.app.util.GuestCommandOutcome;
import com.deepseekharness.app.util.ShellQuote;
import com.deepseekharness.app.util.AppForgeText;
import java.io.IOException;
import java.net.URI;
import java.nio.file.Files;
import java.nio.file.LinkOption;
import java.nio.file.Path;
import java.util.Comparator;

/** 固定 Git 提交后读取用户选定目录，生成待审核 ZIP。 */
@RequiresApi(30)
public final class GitHubSkillImport {
  private static final String SCRIPT = "appforge-github-skill.py";
  private static final String COMMIT = "APPFORGE_GITHUB_COMMIT ";

  private GitHubSkillImport() {}

  record Request(String owner, String repository, String ref, String directory) {}

  static Request parse(String url, String ref, String directory) throws IOException {
    URI uri;
    try {
      uri = URI.create(url.trim());
    } catch (IllegalArgumentException invalid) {
      throw new IOException("SKILL_GITHUB_INPUT");
    }
    String path = uri.getRawPath();
    if (!"https".equals(uri.getScheme()) || !"github.com".equalsIgnoreCase(uri.getHost())
        || uri.getPort() != -1 || uri.getRawUserInfo() != null || uri.getRawQuery() != null
        || uri.getRawFragment() != null || path == null
        || !path.matches("/[a-zA-Z0-9-]{1,39}/[a-zA-Z0-9_.-]{1,100}/?"))
      throw new IOException("SKILL_GITHUB_INPUT");
    String[] parts = path.split("/");
    String repository = parts[2];
    if (repository.endsWith(".git")) repository = repository.substring(0, repository.length() - 4);
    if (repository.isEmpty() || repository.equals(".") || repository.equals(".."))
      throw new IOException("SKILL_GITHUB_INPUT");
    String reference = ref.trim();
    if (reference.isEmpty() || reference.length() > 240
        || !reference.matches("[a-zA-Z0-9][a-zA-Z0-9/_.-]*") || reference.contains(".."))
      throw new IOException("SKILL_GITHUB_INPUT");
    if (!reference.equals("HEAD") && !reference.matches("[a-f0-9]{40}")
        && !reference.startsWith("refs/heads/") && !reference.startsWith("refs/tags/"))
      reference = "refs/heads/" + reference;
    String folder = directory.trim();
    if (folder.equals(".")) folder = "";
    else if (folder.isEmpty()) throw new IOException("SKILL_GITHUB_INPUT");
    if (folder.length() > 512 || folder.contains("\\") || folder.contains(":")
        || folder.codePoints().anyMatch(Character::isISOControl))
      throw new IOException("SKILL_GITHUB_INPUT");
    for (String segment : folder.isEmpty() ? new String[0] : folder.split("/", -1))
      if (AppForgeText.isBlank(segment) || segment.equals(".") || segment.equals(".."))
        throw new IOException("SKILL_GITHUB_INPUT");
    return new Request(parts[1], repository, reference, folder);
  }

  public static SkillZipInbox.Prepared download(Context context, String url, String ref, String directory)
      throws Exception {
    Request request = parse(url, ref, directory);
    if (!AppForgeAccess.allowsWorkbench()) throw new IOException("APPFORGE_RESTRICTED");
    var proot = HarnessController.get(context).proot();
    try (RuntimeTasks ignored = RuntimeTasks.begin("GitHub 技能导入")) {
      Path root = proot.getRootfsDir().toPath().resolve("root");
      Path work = Files.createTempDirectory(root, ".appforge-github-");
      try {
        try (var asset = context.getAssets().open(SCRIPT)) {
          Files.copy(asset, work.resolve(SCRIPT));
        }
        String guest = "/root/" + work.getFileName();
        String command = "cd " + ShellQuote.arg(guest) + " && /usr/bin/python3 "
            + ShellQuote.arg(SCRIPT) + " " + ShellQuote.arg(request.owner) + " "
            + ShellQuote.arg(request.repository) + " " + ShellQuote.arg(request.ref) + " "
            + ShellQuote.arg(request.directory);
        String output = GuestCommandOutcome.requireCompleted(
            proot.execAndReadWithProotResult(command, 90_000), "SKILL_GITHUB").trim();
        if (output.matches("SKILL_GITHUB_[A-Z_]+")) throw new IOException(output);
        if (!output.startsWith(COMMIT)) throw new IOException("SKILL_GITHUB_RECEIPT");
        String commit = output.substring(COMMIT.length());
        if (!commit.matches("[a-f0-9]{40}")) throw new IOException("SKILL_GITHUB_RECEIPT");
        Path zip = work.resolve("skill.zip");
        if (!Files.isRegularFile(zip, LinkOption.NOFOLLOW_LINKS) || Files.size(zip) > SkillZip.MAX_ARCHIVE_BYTES)
          throw new IOException("SKILL_GITHUB_SIZE");
        return SkillZipInbox.prepare(Files.readAllBytes(zip), new SkillZipInbox.Origin(
            "github", request.owner, request.repository, commit, request.directory.isEmpty() ? "." : request.directory));
      } finally {
        try (var paths = Files.walk(work)) {
          for (Path path : paths.sorted(Comparator.reverseOrder()).toArray(Path[]::new))
            Files.deleteIfExists(path);
        }
      }
    }
  }
}
