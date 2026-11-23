package com.deepseekharness.app.runtime;

import static org.junit.Assert.*;
import com.deepseekharness.app.util.TrialRenderDiagnostics;
import java.io.*;
import java.net.*;
import java.nio.charset.StandardCharsets;
import java.lang.reflect.InvocationTargetException;
import java.util.Map;
import org.junit.Test;

/** 用真实回环响应验证新增记录没有改变既有鉴权和等待语义。 */
public class RuntimeTrialStatusTest {
  private static final String COOKIE = "synthetic-private-cookie";

  private static final class Server implements AutoCloseable {
    final ServerSocket socket = new ServerSocket(0, 1, InetAddress.getByName("127.0.0.1"));
    final Thread worker;
    volatile String request = "";
    volatile Throwable failure;

    Server(int code, String body) throws IOException {
      worker =
          new Thread(
              () -> {
                try (Socket peer = socket.accept()) {
                  peer.setSoTimeout(3000);
                  var input =
                      new BufferedReader(
                          new InputStreamReader(peer.getInputStream(), StandardCharsets.US_ASCII));
                  String line;
                  while ((line = input.readLine()) != null && !line.isEmpty())
                    request += line + "\n";
                  byte[] payload = body.getBytes(StandardCharsets.UTF_8);
                  peer.getOutputStream()
                      .write(
                          ("HTTP/1.1 "
                                  + code
                                  + " Fixture\r\nContent-Length: "
                                  + payload.length
                                  + "\r\nLocation: /do-not-follow\r\nConnection: close\r\n\r\n")
                              .getBytes(StandardCharsets.US_ASCII));
                  peer.getOutputStream().write(payload);
                } catch (Throwable error) {
                  if (!socket.isClosed()) failure = error;
                }
              });
      worker.setDaemon(true);
      worker.start();
    }

    String url() {
      return "http://127.0.0.1:" + socket.getLocalPort() + "/trial?token=synthetic-private-token";
    }

    public void close() throws Exception {
      socket.close();
      worker.join(3000);
      if (failure != null) throw new AssertionError(failure);
      assertFalse(worker.isAlive());
    }
  }

  @SuppressWarnings("unchecked")
  private static Map<String, Object> status(String address, TrialRenderDiagnostics.Http trace)
      throws Exception {
    var method =
        RuntimeTrial.class.getDeclaredMethod(
            "status", String.class, String.class, TrialRenderDiagnostics.Http.class);
    method.setAccessible(true);
    try {
      return (Map<String, Object>) method.invoke(null, address, COOKIE, trace);
    } catch (InvocationTargetException error) {
      throw (Exception) error.getCause();
    }
  }

  @Test
  public void readyResponseStillUsesCookieAndParsesOriginalStatusWithoutRecordingSecrets()
      throws Exception {
    try (var server = new Server(200, "{\"nonce\":\"owned\",\"renderer\":false}")) {
      var trace = new TrialRenderDiagnostics.Http();
      assertEquals(false, status(server.url(), trace).get("renderer"));
      assertTrue(server.request.contains("Cookie: " + COOKIE));
      assertEquals(200, trace.snapshot().get("lastHttpStatus"));
      assertEquals(1L, trace.snapshot().get("polls"));
      assertFalse(trace.snapshot().toString().contains("synthetic-private"));
      assertFalse(trace.snapshot().toString().contains("127.0.0.1"));
    }
  }

  @Test
  public void redirectAndServiceNotReadyStillWaitWithoutFollowingRedirect() throws Exception {
    for (int code : new int[] {302, 503})
      try (var server = new Server(code, "")) {
        var trace = new TrialRenderDiagnostics.Http();
        assertNull(status(server.url(), trace));
        assertEquals(code, trace.snapshot().get("lastHttpStatus"));
        assertEquals(1L, trace.snapshot().get("polls"));
      }
  }

  @Test
  public void authenticationRejectionStillFailsImmediately() throws Exception {
    for (int code : new int[] {401, 403})
      try (var server = new Server(code, "")) {
        var trace = new TrialRenderDiagnostics.Http();
        var failure = assertThrows(IOException.class, () -> status(server.url(), trace));
        assertEquals("TRIAL_AUTHENTICATION_FAILED", failure.getMessage());
        assertEquals(code, trace.snapshot().get("lastHttpStatus"));
      }
  }

  @Test
  public void refusedConnectionStillWaitsAndRecordsOnlyTheFixedReason() throws Exception {
    String address;
    try (var socket = new ServerSocket(0, 1, InetAddress.getByName("127.0.0.1"))) {
      address = "http://127.0.0.1:" + socket.getLocalPort() + "/trial";
    }
    var trace = new TrialRenderDiagnostics.Http();
    assertNull(status(address, trace));
    assertEquals("CONNECT_FAILURE", trace.snapshot().get("lastOutcome"));
    assertEquals(1L, trace.snapshot().get("polls"));
  }
}
