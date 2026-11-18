package com.deepseekharness.app.appforge;

import androidx.annotation.RequiresApi;
import com.deepseekharness.app.backup.BackupJson;
import java.io.IOException;
import java.net.URI;
import java.util.Map;
import java.util.concurrent.TimeUnit;
import java.util.function.LongSupplier;

/** 一次性设备授权只留在当前页面内存，返回的 Token 复用作者校验和加密存储。 */
public final class AppForgeClawHubDeviceLogin {
  private static final String SITE = "https://clawhub.ai";
  private static final URI START = URI.create(SITE + "/api/cli/device/code");
  private static final URI TOKEN = URI.create(SITE + "/api/cli/device/token");
  private static final String VERIFICATION_PAGE = SITE + "/cli/device";
  private static final String GRANT = "urn:ietf:params:oauth:grant-type:device_code";
  private static final int JSON_LIMIT = 4096;
  private final AppForgeClawHubPublisher.Transport transport;
  private final LongSupplier clock;

  public enum State { TOO_SOON, PENDING, AUTHORIZED }
  public record Result(State state, String owner) {}

  public static final class Challenge {
    private final String deviceCode, userCode;
    private final URI verification;
    private final long expires;
    private long nextCheck, interval;
    private boolean consumed;

    private Challenge(String deviceCode, String userCode, URI verification, long expires,
        long now, long interval) {
      this.deviceCode = deviceCode;
      this.userCode = userCode;
      this.verification = verification;
      this.expires = expires;
      this.interval = TimeUnit.SECONDS.toNanos(interval);
      this.nextCheck = now + this.interval;
    }

    public String userCode() { return userCode; }
    public URI verification() { return verification; }
  }

  public AppForgeClawHubDeviceLogin() {
    this(AppForgeClawHubPublisher::https, System::nanoTime);
  }

  AppForgeClawHubDeviceLogin(AppForgeClawHubPublisher.Transport transport, LongSupplier clock) {
    this.transport = transport;
    this.clock = clock;
  }

  static boolean isEndpoint(URI uri) {
    return START.equals(uri) || TOKEN.equals(uri);
  }

  public Challenge start() throws IOException {
    long now = clock.getAsLong();
    var response = post(START, Map.of("scope", "read write", "site_url", SITE, "label", "DSHA AppForge"));
    if (response.status() != 200) throw httpFailure(response.status());
    var data = json(response);
    String deviceCode = BackupJson.string(data, "device_code");
    String userCode = BackupJson.string(data, "user_code");
    long expiresIn = BackupJson.number(data, "expires_in");
    long interval = BackupJson.number(data, "interval");
    if (!deviceCode.matches("[a-f0-9]{64}") || !userCode.matches("[A-HJ-NP-Z2-9]{4}-[A-HJ-NP-Z2-9]{4}")
        || expiresIn < 1 || expiresIn > 900 || interval < 1 || interval >= expiresIn)
      throw new IOException("APPFORGE_DEVICE_RESPONSE");
    URI verification = URI.create(VERIFICATION_PAGE + "?user_code=" + userCode);
    Object returnedPage = data.get("verification_uri");
    // 服务端可返回供用户输入代码的基础页，浏览器入口仍绑定本次校验过的代码。
    if (!VERIFICATION_PAGE.equals(returnedPage) && !verification.toString().equals(returnedPage))
      throw new IOException("APPFORGE_DEVICE_RESPONSE");
    return new Challenge(deviceCode, userCode, verification, now + TimeUnit.SECONDS.toNanos(expiresIn),
        clock.getAsLong(), interval);
  }

  @RequiresApi(30)
  public Result check(Challenge challenge, AppForgePublishStore store) throws IOException {
    synchronized (challenge) {
      long now = clock.getAsLong();
      if (challenge.consumed || now - challenge.expires >= 0)
        throw new IOException("APPFORGE_DEVICE_EXPIRED");
      if (now - challenge.nextCheck < 0) return new Result(State.TOO_SOON, "");
      if (!store.owner().isEmpty()) throw new IOException("APPFORGE_PUBLISH_ACCOUNT_CONNECTED");
      challenge.nextCheck = now + challenge.interval;
      var response = post(TOKEN, Map.of("device_code", challenge.deviceCode, "grant_type", GRANT));
      if (response.status() == 200) {
        challenge.consumed = true;
        var data = json(response);
        if (!"bearer".equalsIgnoreCase(BackupJson.string(data, "token_type")))
          throw new IOException("APPFORGE_DEVICE_RESPONSE");
        String owner = store.connectNewAccount(BackupJson.string(data, "access_token"));
        return new Result(State.AUTHORIZED, owner);
      }
      if (response.status() != 400 && response.status() != 428) throw httpFailure(response.status());
      return switch (BackupJson.string(json(response), "error")) {
        case "authorization_pending" -> new Result(State.PENDING, "");
        case "slow_down" -> {
          challenge.interval += TimeUnit.SECONDS.toNanos(5);
          challenge.nextCheck = clock.getAsLong() + challenge.interval;
          yield new Result(State.TOO_SOON, "");
        }
        case "access_denied" -> {
          challenge.consumed = true;
          throw new IOException("APPFORGE_DEVICE_DENIED");
        }
        case "expired_token" -> {
          challenge.consumed = true;
          throw new IOException("APPFORGE_DEVICE_EXPIRED");
        }
        default -> throw new IOException("APPFORGE_DEVICE_RESPONSE");
      };
    }
  }

  private AppForgeClawHubPublisher.Response post(URI endpoint, Map<String, String> body) throws IOException {
    return transport.request("POST", endpoint, null, "application/json", BackupJson.write(body, JSON_LIMIT));
  }

  private static Map<String, Object> json(AppForgeClawHubPublisher.Response response) throws IOException {
    try {
      return BackupJson.read(response.body(), JSON_LIMIT);
    } catch (IOException invalid) {
      throw new IOException("APPFORGE_DEVICE_RESPONSE", invalid);
    }
  }

  private static IOException httpFailure(int status) {
    return new IOException(status == 429 ? "APPFORGE_DEVICE_RATE_LIMIT" : "APPFORGE_DEVICE_HTTP");
  }
}
