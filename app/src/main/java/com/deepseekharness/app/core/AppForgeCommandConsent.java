package com.deepseekharness.app.core;

import android.content.Context;
import com.deepseekharness.app.backup.BackupJson;
import com.deepseekharness.app.util.AppForgeFixturePatch;
import com.deepseekharness.app.util.HttpProtocol;
import java.io.IOException;
import java.net.InetAddress;
import java.net.InetSocketAddress;
import java.net.ServerSocket;
import java.net.Socket;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.SecureRandom;
import java.util.Map;
import java.util.UUID;
import java.util.function.BooleanSupplier;

/** 为监督调用或固定 APK 任务提供短期原生身份；全局授权始终关闭，端口不能批准或执行。 */
public final class AppForgeCommandConsent implements AutoCloseable {
  private static final HttpProtocol.Limits LIMITS = new HttpProtocol.Limits(256, 1024, 4096, 12, 700);
  private final ServerSocket listener;
  private final byte[] authorization, body;
  private final Map<String, String> environment;
  private final BooleanSupplier current;

  public AppForgeCommandConsent(Context context, UUID run, BooleanSupplier current) throws IOException {
    this.current = current;
    byte[] entropy = new byte[32];
    new SecureRandom().nextBytes(entropy);
    String token = AppForgeFixturePatch.digest(entropy);
    authorization = ("Bearer " + token).getBytes(StandardCharsets.US_ASCII);
    // 与应急实例一样使用独立身份，监督任务不读取正式工作台的安装凭据。
    byte[] facts = BackupJson.write(Map.of("schema", 1, "available", true, "globalAllow", false,
        "revision", 0, "installationId", UUID.randomUUID().toString(),
        "bridgeRunId", run.toString(), "webGeneration", 1, "runtimeInstanceId", run + ":1"), 4096);
    body = BackupJson.write(Map.of("result", new String(facts, StandardCharsets.UTF_8)), 8192);
    listener = new ServerSocket();
    try {
      listener.bind(new InetSocketAddress(InetAddress.getByName("127.0.0.1"), 0), 4);
      environment = Map.of("APPFORGE_CONSENT_ID", run.toString(),
          "APPFORGE_CONSENT_TOKEN", token, "APPFORGE_CONSENT_PACKAGE", context.getPackageName(),
          "APPFORGE_CONSENT_PORT", Integer.toString(listener.getLocalPort()));
      var server = new Thread(this::serve, "appforge-command-consent");
      server.setDaemon(true);
      server.start();
    } catch (IOException | RuntimeException failure) {
      listener.close();
      throw failure;
    }
  }

  public Map<String, String> environment() { return environment; }

  private void serve() {
    while (!listener.isClosed()) {
      try (Socket socket = listener.accept()) {
        var head = HttpProtocol.readHead(socket.getInputStream(), socket,
            LIMITS, HttpProtocol.deadline(LIMITS.timeoutMs), true);
        if (head == null || !"GET".equals(head.method) || !"/v1/consent".equals(head.target)
            || !current.getAsBoolean()) continue;
        var supplied = head.values("Authorization");
        if (supplied.size() != 1 || !MessageDigest.isEqual(authorization,
            supplied.get(0).getBytes(StandardCharsets.US_ASCII))) continue;
        var output = socket.getOutputStream();
        output.write(("HTTP/1.1 200 OK\r\nContent-Type: application/json\r\nContent-Length: "
            + body.length + "\r\nConnection: close\r\n\r\n").getBytes(StandardCharsets.US_ASCII));
        output.write(body);
      } catch (IOException rejected) {
        // 无效请求没有可用回执，当前调用的凭据不写日志。
      }
    }
  }

  @Override public void close() throws IOException { listener.close(); }
}
