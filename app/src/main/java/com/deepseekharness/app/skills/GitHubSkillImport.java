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
import java.util.regex.Pattern;

/** 固定 Git 提交后读取用户选定目录，生成待审核 ZIP。 */
@RequiresApi(30)
public final class GitHubSkillImport {
  private static final String SCRIPT = "appforge-github-skill.py";
  private static final String COMMIT = "APPFORGE_GITHUB_COMMIT ";
  private static final Pattern REPOSITORY_PATH = Pattern.compile(
      "/([a-zA-Z0-9-]{1,39})/([a-zA-Z0-9_.-]{1,100})(?:/tree/([a-f0-9]{40})(?:/(.+))?)?/?");
  private static final Pattern ENCODED_SLASH = Pattern.compile("(?i)%2f");

  private GitHubSkillImport() {}

  record Request(String owner, String repository, String ref, String directory) {}

  static Request parse(String url, String ref, String directory) throws IOException {
    URI uri;
    try {
      uri = URI.create(url.trim());
    } catch (IllegalArgumentException invalid) {
      throw invalidInput();
    }
    String path = uri.getRawPath();
    if (!"https".equals(uri.getScheme()) || !"github.com".equalsIgnoreCase(uri.getHost())
        || uri.getPort() != -1 || uri.getRawUserInfo() != null || uri.getRawQuery() != null
        || uri.getRawFragment() != null || path == null) throw invalidInput();
    var address = REPOSITORY_PATH.matcher(path);
    if (!address.matches()) throw invalidInput();
    String repository = address.group(2);
    if (repository.endsWith(".git")) repository = repository.substring(0, repository.length() - 4);
    if (repository.isEmpty() || repository.equals(".") || repository.equals(".."))
      throw invalidInput();
    String commit = address.group(3);
    if (commit != null) {
      // 只有固定提交能明确区分 ref 与目录；两种输入方式不能混用。
      if (!AppForgeText.isBlank(ref) || !AppForgeText.isBlank(directory)
          || ENCODED_SLASH.matcher(path).find()) throw invalidInput();
      String folder = address.group(4) == null ? "" : uri.getPath().substring(address.start(4));
      return new Request(address.group(1), repository, commit, checkedDirectory(folder));
    }
    String reference = ref.trim();
    if (reference.isEmpty()) reference = "HEAD";
    if (reference.length() > 240
        || !reference.matches("[a-zA-Z0-9][a-zA-Z0-9/_.-]*") || reference.contains(".."))
      throw invalidInput();
    if (!reference.equals("HEAD") && !reference.matches("[a-f0-9]{40}")
        && !reference.startsWith("refs/heads/") && !reference.startsWith("refs/tags/"))
      reference = "refs/heads/" + reference;
    String folder = directory.trim();
    if (folder.equals(".")) folder = "";
    else if (folder.isEmpty()) throw invalidInput();
    return new Request(address.group(1), repository, reference, checkedDirectory(folder));
  }

  private static String checkedDirectory(String folder) throws IOException {
    if (folder.length() > 512 || folder.contains("\\") || folder.contains(":")
        || folder.codePoints().anyMatch(Character::isISOControl))
      throw invalidInput();
    for (String segment : folder.isEmpty() ? new String[0] : folder.split("/", -1))
      if (AppForgeText.isBlank(segment) || segment.equals(".") || segment.equals(".."))
        throw invalidInput();
    return folder;
  }

  private static IOException invalidInput() {
    return new IOException("SKILL_GITHUB_INPUT");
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
