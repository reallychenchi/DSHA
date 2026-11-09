package com.deepseekharness.app.core;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertTrue;

import android.app.Application;
import com.deepseekharness.app.backup.BackupJson;
import java.net.Socket;
import java.nio.charset.StandardCharsets;
import java.util.UUID;
import java.util.concurrent.atomic.AtomicBoolean;
import org.junit.Test;
import org.junit.runner.RunWith;
import org.robolectric.RobolectricTestRunner;
import org.robolectric.RuntimeEnvironment;
import org.robolectric.annotation.Config;

@RunWith(RobolectricTestRunner.class)
@Config(sdk = 35, application = Application.class)
public class AppForgeCommandConsentTest {
  @Test
  public void onlyTheCurrentJobCanReadFactsAndGlobalApprovalStaysOff() throws Exception {
    UUID id = UUID.randomUUID();
    var current = new AtomicBoolean(true);
    try (var broker = new AppForgeCommandConsent(RuntimeEnvironment.getApplication(), id, current::get)) {
      var environment = broker.environment();
      int port = Integer.parseInt(environment.get("APPFORGE_CONSENT_PORT"));
      String token = environment.get("APPFORGE_CONSENT_TOKEN");
      assertEquals("", request(port, "GET /v1/consent", "wrong"));
      assertEquals("", request(port, "POST /v1/consent", token));
      assertEquals("", request(port, "GET /v1/execute", token));
      String response = request(port, "GET /v1/consent", token);
      assertTrue(response.startsWith("HTTP/1.1 200 OK\r\n"));
      String json = response.split("\r\n\r\n", 2)[1];
      var envelope = BackupJson.read(json.getBytes(StandardCharsets.UTF_8), 8192);
      var facts = BackupJson.read(((String) envelope.get("result")).getBytes(StandardCharsets.UTF_8), 4096);
      assertEquals(true, facts.get("available"));
      assertEquals(false, facts.get("globalAllow"));
      assertEquals(id.toString(), facts.get("bridgeRunId"));
      current.set(false);
      assertEquals("", request(port, "GET /v1/consent", token));
    }
  }

  private static String request(int port, String request, String token) throws Exception {
    try (var socket = new Socket("127.0.0.1", port)) {
      socket.setSoTimeout(3000);
      socket.getOutputStream().write((request + " HTTP/1.1\r\nHost: 127.0.0.1\r\n"
          + "Authorization: Bearer " + token + "\r\n\r\n").getBytes(StandardCharsets.US_ASCII));
      return new String(socket.getInputStream().readAllBytes(), StandardCharsets.UTF_8);
    }
  }
}
