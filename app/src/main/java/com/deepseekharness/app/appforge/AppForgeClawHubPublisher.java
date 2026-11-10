package com.deepseekharness.app.appforge;

import com.deepseekharness.app.backup.BackupJson;
import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.net.URI;
import java.nio.charset.StandardCharsets;
import java.util.Map;
import java.util.UUID;
import javax.net.ssl.HttpsURLConnection;

/** 固定 ClawHub HTTPS 出口，凭据只进入请求头。 */
final class AppForgeClawHubPublisher {
  private static final String BASE = "https://clawhub.ai/api/v1/";
  private static final int RESPONSE_LIMIT = 64 * 1024;
  private final Transport transport;

  record Response(int status, byte[] body) {}
  interface Transport {
    Response request(String method, URI uri, String token, String contentType, byte[] body) throws IOException;
  }

  AppForgeClawHubPublisher() {
    this(AppForgeClawHubPublisher::https);
  }

  AppForgeClawHubPublisher(Transport transport) {
    this.transport = transport;
  }

  String whoami(String token) throws IOException {
    var result = get("whoami", token);
    String handle = BackupJson.string(object(result.get("user")), "handle");
    if (!validHandle(handle)) throw new IOException("APPFORGE_PUBLISH_ACCOUNT");
    return handle;
  }

  void publish(AppForgePublishPlan plan, String owner, String token) throws IOException {
    AppForgeSkillComposer.scan(plan.files());
    if (!validHandle(owner)) throw new IOException("APPFORGE_PUBLISH_ACCOUNT");
    String boundary = "AppForge-" + UUID.randomUUID();
    var payload = BackupJson.write(Map.of("slug", plan.slug(), "ownerHandle", owner,
        "displayName", "AppForge Owned Ad Recipe", "version", plan.version(),
        "changelog", "Managed AppForge fixture recipe.", "acceptLicenseTerms", true), 4096);
    var body = new ByteArrayOutputStream();
    append(body, "--" + boundary + "\r\nContent-Disposition: form-data; name=\"payload\"\r\n\r\n");
    body.write(payload);
    append(body, "\r\n");
    for (var file : plan.files().entrySet()) {
      append(body, "--" + boundary + "\r\nContent-Disposition: form-data; name=\"files\"; filename=\""
          + file.getKey() + "\"\r\nContent-Type: "
          + (file.getKey().endsWith(".json") ? "application/json" : "text/markdown") + "\r\n\r\n");
      append(body, file.getValue());
      append(body, "\r\n");
    }
    append(body, "--" + boundary + "--\r\n");
    var response = transport.request("POST", URI.create(BASE + "skills"), token,
        "multipart/form-data; boundary=" + boundary, body.toByteArray());
    if (response.status >= 400 && response.status < 500) throw new Rejected(httpCode(response.status));
    if (response.status != 200 || !Boolean.TRUE.equals(decode(response).get("ok")))
      throw new IOException("APPFORGE_PUBLISH_UNCERTAIN");
  }

  String publication(AppForgePublishStore.Receipt receipt, String token) throws IOException {
    String owner = receipt.owner();
    if (!validHandle(owner)) throw new IOException("APPFORGE_PUBLISH_ACCOUNT");
    var result = get("skills/" + receipt.slug() + "/versions/" + receipt.version()
        + "/publication?ownerHandle=" + owner, token);
    var publication = object(result.get("publication"));
    if (!receipt.slug().equals(object(result.get("skill")).get("slug"))
        || !receipt.version().equals(publication.get("version")))
      throw new IOException("APPFORGE_PUBLISH_RESPONSE");
    return switch (BackupJson.string(publication, "stage")) {
      case "published" -> "PUBLISHED";
      case "failed", "blocked", "expired" -> "REJECTED";
      case "pending_checks", "ready_to_finalize", "finalizing" -> "PENDING";
      case "checks_failed" -> Boolean.TRUE.equals(publication.get("retrying"))
          ? "CHECKS_RETRYING" : "CHECKS_FAILED";
      case "checks_incomplete" -> "CHECKS_EVIDENCE_MISSING";
      case "unavailable" -> "UNAVAILABLE";
      default -> "UNCERTAIN";
    };
  }

  static boolean validHandle(String value) {
    return value != null && value.matches("[a-zA-Z0-9][a-zA-Z0-9_-]{0,127}");
  }

  static boolean validToken(String value) {
    return value != null && value.matches("clh_[a-zA-Z0-9_-]{12,256}");
  }

  static final class Rejected extends IOException {
    Rejected(String code) { super(code); }
  }

  private Map<String, Object> get(String path, String token) throws IOException {
    var result = transport.request("GET", URI.create(BASE + path), token, null, null);
    if (result.status != 200) throw new IOException(httpCode(result.status));
    return decode(result);
  }

  private static String httpCode(int status) {
    return switch (status) {
      case 400, 409, 415, 422 -> "APPFORGE_PUBLISH_REJECTED";
      case 401, 403 -> "APPFORGE_PUBLISH_UNAUTHORIZED";
      case 404 -> "APPFORGE_PUBLISH_NOT_FOUND";
      case 429 -> "APPFORGE_PUBLISH_RATE_LIMIT";
      default -> "APPFORGE_PUBLISH_HTTP";
    };
  }

  private static Map<String, Object> decode(Response response) throws IOException {
    try {
      return BackupJson.read(response.body, RESPONSE_LIMIT);
    } catch (IOException invalid) {
      throw new IOException("APPFORGE_PUBLISH_RESPONSE", invalid);
    }
  }

  @SuppressWarnings("unchecked")
  private static Map<String, Object> object(Object value) throws IOException {
    if (!(value instanceof Map<?, ?>)) throw new IOException("APPFORGE_PUBLISH_RESPONSE");
    return (Map<String, Object>) value;
  }

  private static void append(ByteArrayOutputStream out, String value) throws IOException {
    out.write(value.getBytes(StandardCharsets.UTF_8));
  }

  static Response https(String method, URI uri, String token, String type, byte[] body)
      throws IOException {
    boolean deviceLogin = token == null && "POST".equals(method)
        && AppForgeClawHubDeviceLogin.isEndpoint(uri);
    if ((!deviceLogin && !validToken(token)) || !"https".equals(uri.getScheme()) || !"clawhub.ai".equals(uri.getHost()))
      throw new IOException("APPFORGE_PUBLISH_UNAUTHORIZED");
    var connection = (HttpsURLConnection) uri.toURL().openConnection();
    connection.setInstanceFollowRedirects(false);
    connection.setConnectTimeout(8_000);
    connection.setReadTimeout(8_000);
    connection.setUseCaches(false);
    connection.setRequestMethod(method);
    if (token != null) connection.setRequestProperty("Authorization", "Bearer " + token);
    connection.setRequestProperty("Accept", "application/json");
    try {
      if (body != null) {
        connection.setDoOutput(true);
        connection.setFixedLengthStreamingMode(body.length);
        connection.setRequestProperty("Content-Type", type);
        try (var out = connection.getOutputStream()) { out.write(body); }
      }
      int status = connection.getResponseCode();
      if (status != 200 && !(deviceLogin && (status == 400 || status == 428)))
        return new Response(status, new byte[0]);
      try (var in = status == 200 ? connection.getInputStream() : connection.getErrorStream();
           var out = new ByteArrayOutputStream()) {
        if (in == null) return new Response(status, new byte[0]);
        byte[] buffer = new byte[4096];
        long deadline = System.nanoTime() + 15_000_000_000L;
        for (int read; (read = in.read(buffer)) != -1;) {
          if (System.nanoTime() > deadline) throw new IOException("APPFORGE_PUBLISH_TIMEOUT");
          if (read > RESPONSE_LIMIT - out.size()) throw new IOException("APPFORGE_PUBLISH_RESPONSE");
          out.write(buffer, 0, read);
        }
        return new Response(status, out.toByteArray());
      }
    } catch (java.net.SocketTimeoutException timeout) {
      throw new IOException("APPFORGE_PUBLISH_TIMEOUT");
    } finally {
      connection.disconnect();
    }
  }
}
