package com.deepseekharness.app.skills;

import androidx.annotation.RequiresApi;
import com.deepseekharness.app.backup.BackupJson;
import com.deepseekharness.app.util.AppForgeText;
import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.net.URI;
import java.net.URLEncoder;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import javax.net.ssl.HttpsURLConnection;

/** ClawHub 公开只读 API；下载的 ZIP 仍须通过本机审查和确认。 */
@RequiresApi(30)
public final class ClawHubRegistry {
  private static final String BASE = "https://clawhub.ai/api/v1/";
  private static final int JSON_LIMIT = 512 * 1024;
  private static final int PAGE_SIZE = 20;
  private static final String META = "_meta.json";
  private final Reader reader;

  record Reply(String mediaType, byte[] body) {}
  interface Reader {
    Reply get(URI uri, String accept, int limit) throws IOException;
  }

  public ClawHubRegistry() {
    this(ClawHubRegistry::getHttps);
  }

  ClawHubRegistry(Reader reader) {
    this.reader = reader;
  }

  public record Skill(String owner, String slug, String title, String summary) {}
  public record Release(String version, String changelog) {}
  public record Releases(List<Release> items, String nextCursor) {}

  public List<Skill> search(String query) throws IOException {
    String term = query.trim();
    if (term.isEmpty() || term.length() > 128 || term.codePoints().anyMatch(Character::isISOControl))
      throw new IOException("SKILL_REGISTRY_QUERY");
    List<Skill> result = new ArrayList<>();
    for (Object row : items(json("search?q=" + encode(term)
        + "&limit=" + PAGE_SIZE + "&nonSuspiciousOnly=true"), "results", PAGE_SIZE)) {
      var data = object(row);
      result.add(skill(data, required(data, "ownerHandle", 128)));
    }
    return List.copyOf(result);
  }

  public Skill detail(Skill selected) throws IOException {
    var response = json(path(selected) + "?" + ownerQuery(selected));
    Skill returned = skill(object(response.get("skill")),
        required(object(response.get("owner")), "handle", 128));
    if (!returned.slug.equals(selected.slug) || !returned.owner.equals(selected.owner))
      throw new IOException("SKILL_REGISTRY_IDENTITY");
    return returned;
  }

  public Skill detail(SkillZipInbox.Origin origin) throws IOException {
    return detail(savedSkill(origin));
  }

  public Releases releases(Skill selected, String cursor) throws IOException {
    if (cursor.length() > 2048) throw new IOException("SKILL_REGISTRY_RESPONSE");
    var response = json(path(selected) + "/versions?" + ownerQuery(selected) + "&limit=" + PAGE_SIZE
        + (cursor.isEmpty() ? "" : "&cursor=" + encode(cursor)));
    List<Release> result = new ArrayList<>();
    for (Object row : items(response, "items", PAGE_SIZE)) {
      var data = object(row);
      result.add(new Release(version(required(data, "version", 128)),
          optional(data, "changelog", 2048)));
    }
    return new Releases(List.copyOf(result), optional(response, "nextCursor", 2048));
  }

  public SkillZipInbox.Prepared download(Skill selected, Release release) throws IOException {
    return download(selected, release, null);
  }

  public SkillZipInbox.Prepared downloadOtherVersion(SkillZipInbox.Version saved, Release release)
      throws IOException {
    var selected = savedSkill(saved.origin());
    if (saved.origin().release().equals(release.version())) throw new IOException("SKILL_REGISTRY_VERSION");
    var archive = download(selected, release);
    if (!saved.name().equals(archive.preview.document().name)) throw new IOException("SKILL_REGISTRY_IDENTITY");
    return archive;
  }

  private static Skill savedSkill(SkillZipInbox.Origin origin) throws IOException {
    if (!"clawhub".equals(origin.source())) throw new IOException("SKILL_REGISTRY_IDENTITY");
    return new Skill(origin.owner(), origin.slug(), "", "");
  }

  /** 独立于作者凭据，从公开端点校验已提交的文件并返回实际下载包摘要。 */
  public String verifyPublicArchive(String owner, String slug, String version,
      Map<String, String> submittedFiles) throws IOException {
    Skill selected = detail(new Skill(owner, slug, "", ""));
    return download(selected, new Release(version, ""), submittedFiles).sha;
  }

  private SkillZipInbox.Prepared download(Skill selected, Release release,
      Map<String, String> submittedFiles) throws IOException {
    String exact = version(release.version);
    var response = json(path(selected) + "/versions/" + encode(exact) + "?" + ownerQuery(selected));
    var record = object(response.get("version"));
    if (!selected.slug.equals(required(object(response.get("skill")), "slug", 128))
        || !exact.equals(required(record, "version", 128)))
      throw new IOException("SKILL_REGISTRY_IDENTITY");
    Map<String, String> files = new HashMap<>();
    for (Object row : items(record, "files", 128)) {
      var file = object(row);
      String hash = required(file, "sha256", 64);
      if (!hash.matches("[a-fA-F0-9]{64}")
          || files.putIfAbsent(required(file, "path", 512), hash.toLowerCase(Locale.ROOT)) != null)
        throw new IOException("SKILL_REGISTRY_RESPONSE");
    }
    if (!files.containsKey("SKILL.md")) throw new IOException("SKILL_REGISTRY_RESPONSE");
    if (submittedFiles != null && !files.equals(submittedFiles))
      throw new IOException("APPFORGE_PUBLISH_CONTENT_MISMATCH");
    var reply = reader.get(URI.create(BASE + "download?slug=" + encode(selected.slug)
        + "&" + ownerQuery(selected) + "&version=" + encode(exact)), "application/zip", SkillZip.MAX_ARCHIVE_BYTES);
    if (reply.mediaType.equals("application/json"))
      throw new IOException("SKILL_REGISTRY_GITHUB_SOURCE");
    if (!reply.mediaType.equals("application/zip"))
      throw new IOException("SKILL_REGISTRY_RESPONSE");
    verifyFiles(reply.body, files, selected.slug, exact);
    return SkillZipInbox.prepare(reply.body,
        new SkillZipInbox.Origin("clawhub", selected.owner, selected.slug, exact));
  }

  private static void verifyFiles(byte[] zip, Map<String, String> expected, String slug, String release)
      throws IOException {
    for (var file : SkillZip.unpack(zip).entrySet()) {
      String path = file.getKey();
      if (path.endsWith("/")) continue;
      String digest = expected.remove(path);
      if (digest != null) {
        if (!digest.equals(SkillZipInbox.digest(file.getValue())))
          throw new IOException("SKILL_REGISTRY_INTEGRITY");
      } else if (path.equals(META)) {
        var meta = BackupJson.read(file.getValue(), 4096);
        if (!slug.equals(meta.get("slug")) || !release.equals(meta.get("version")))
          throw new IOException("SKILL_REGISTRY_INTEGRITY");
      } else {
        throw new IOException("SKILL_REGISTRY_INTEGRITY");
      }
    }
    if (!expected.isEmpty()) throw new IOException("SKILL_REGISTRY_INTEGRITY");
  }

  private Map<String, Object> json(String relative) throws IOException {
    var reply = reader.get(URI.create(BASE + relative), "application/json", JSON_LIMIT);
    if (!reply.mediaType.equals("application/json")) throw new IOException("SKILL_REGISTRY_RESPONSE");
    try {
      // 注册中心可附带完整说明。可用字段仍在读取时逐项限制长度。
      return BackupJson.read(reply.body, JSON_LIMIT, JSON_LIMIT);
    } catch (IOException invalid) {
      throw new IOException("SKILL_REGISTRY_RESPONSE", invalid);
    }
  }

  private static Skill skill(Map<String, Object> data, String owner) throws IOException {
    String slug = required(data, "slug", 128);
    if (!validKey(owner) || !validKey(slug)) throw new IOException("SKILL_REGISTRY_IDENTITY");
    return new Skill(owner, slug, required(data, "displayName", 256), optional(data, "summary", 2048));
  }

  private static String path(Skill skill) throws IOException {
    if (!validKey(skill.slug) || !validKey(skill.owner)) throw new IOException("SKILL_REGISTRY_IDENTITY");
    return "skills/" + skill.slug;
  }

  private static String ownerQuery(Skill skill) {
    return "ownerHandle=" + encode(skill.owner);
  }

  private static boolean validKey(String key) {
    return key.matches("[a-zA-Z0-9][a-zA-Z0-9_-]{0,127}");
  }

  private static String version(String value) throws IOException {
    if (!value.matches("v?[0-9]+\\.[0-9]+\\.[0-9]+(?:-[a-zA-Z0-9.-]+)?(?:\\+[a-zA-Z0-9.-]+)?")
        || value.length() > 128) throw new IOException("SKILL_REGISTRY_VERSION");
    return value;
  }

  private static String encode(String value) {
    try {
      return URLEncoder.encode(value, StandardCharsets.UTF_8.name());
    } catch (java.io.UnsupportedEncodingException impossible) {
      throw new IllegalStateException(impossible);
    }
  }

  @SuppressWarnings("unchecked")
  private static Map<String, Object> object(Object value) throws IOException {
    if (!(value instanceof Map<?, ?>)) throw new IOException("SKILL_REGISTRY_RESPONSE");
    return (Map<String, Object>) value;
  }

  private static List<?> items(Map<String, Object> data, String key, int limit) throws IOException {
    if (!(data.get(key) instanceof List<?> list) || list.size() > limit)
      throw new IOException("SKILL_REGISTRY_RESPONSE");
    return list;
  }

  private static String required(Map<String, Object> data, String key, int limit) throws IOException {
    String value = optional(data, key, limit);
    if (AppForgeText.isBlank(value)) throw new IOException("SKILL_REGISTRY_RESPONSE");
    return value;
  }

  private static String optional(Map<String, Object> data, String key, int limit) throws IOException {
    Object value = data.get(key);
    if (value == null) return "";
    if (!(value instanceof String str) || str.length() > limit)
      throw new IOException("SKILL_REGISTRY_RESPONSE");
    return str;
  }

  private static Reply getHttps(URI uri, String accept, int limit) throws IOException {
    var connection = (HttpsURLConnection) uri.toURL().openConnection();
    connection.setInstanceFollowRedirects(false);
    connection.setConnectTimeout(8_000);
    connection.setReadTimeout(8_000);
    connection.setUseCaches(false);
    connection.setRequestProperty("Accept", accept);
    connection.setRequestProperty("Accept-Encoding", "identity");
    long deadline = System.nanoTime() + 20_000_000_000L;
    try {
      int status = connection.getResponseCode();
      if (status == 404 || status == 410) throw new IOException("SKILL_REGISTRY_UNAVAILABLE");
      if (status == 429) throw new IOException("SKILL_REGISTRY_RATE_LIMIT");
      if (status == 403 || status == 451) throw new IOException("SKILL_REGISTRY_BLOCKED");
      if (status != 200) throw new IOException("SKILL_REGISTRY_HTTP");
      String type = connection.getContentType();
      if (type == null) throw new IOException("SKILL_REGISTRY_RESPONSE");
      if (connection.getContentLengthLong() > limit) throw new IOException("SKILL_REGISTRY_SIZE");
      try (var in = connection.getInputStream(); var out = new ByteArrayOutputStream()) {
        byte[] buffer = new byte[8192];
        for (int count; (count = in.read(buffer)) != -1; ) {
          if (System.nanoTime() > deadline) throw new IOException("SKILL_REGISTRY_TIMEOUT");
          if (count > limit - out.size()) throw new IOException("SKILL_REGISTRY_SIZE");
          out.write(buffer, 0, count);
        }
        return new Reply(type.split(";", 2)[0].trim().toLowerCase(Locale.ROOT), out.toByteArray());
      }
    } catch (java.net.SocketTimeoutException timeout) {
      throw new IOException("SKILL_REGISTRY_TIMEOUT", timeout);
    } finally {
      connection.disconnect();
    }
  }
}
