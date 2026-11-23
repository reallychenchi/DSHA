package com.deepseekharness.app.util;

import java.util.ArrayList;
import java.util.EnumSet;
import java.util.LinkedHashMap;
import java.util.Map;

/** 试运行只保留固定阶段和数字，不接收 URL、Cookie、网页正文或异常消息。 */
public final class TrialRenderDiagnostics {
  private TrialRenderDiagnostics() {}

  public enum Wait {
    SOCKET_TIMEOUT,
    CONNECT_FAILURE
  }

  public static final class Http {
    private long polls;
    private String outcome = "NOT_POLLED";
    private int response;
    private boolean statusSeen, renderer;

    public synchronized void begin() {
      polls++;
      outcome = "REQUESTING";
      response = 0;
    }

    public synchronized void response(int code) {
      outcome = "RESPONSE";
      response = code;
    }

    public synchronized void waiting(Wait reason) {
      outcome = reason.name();
    }

    public synchronized void status(boolean rendered) {
      statusSeen = true;
      renderer = rendered;
    }

    public synchronized Map<String, Object> snapshot() {
      var result = new LinkedHashMap<String, Object>();
      result.put("polls", polls);
      result.put("lastOutcome", outcome);
      result.put("lastHttpStatus", response);
      result.put("statusSeen", statusSeen);
      result.put("renderer", renderer);
      return result;
    }
  }

  public enum BrowserEvent {
    WEBVIEW,
    GECKO,
    ATTACHED,
    COOKIE_ACCEPTED,
    COOKIE_REJECTED,
    PAGE_STARTED,
    PAGE_FINISHED,
    MAIN_FRAME_ERROR,
    MAIN_FRAME_HTTP_ERROR,
    CONSOLE_ERROR,
    RENDERER_GONE
  }

  public static final class Browser {
    private final EnumSet<BrowserEvent> events = EnumSet.noneOf(BrowserEvent.class);
    private int loadError, httpError;

    public synchronized void event(BrowserEvent event) {
      events.add(java.util.Objects.requireNonNull(event));
    }

    public synchronized void loadError(int code) {
      events.add(BrowserEvent.MAIN_FRAME_ERROR);
      loadError = code;
    }

    public synchronized void httpError(int code) {
      events.add(BrowserEvent.MAIN_FRAME_HTTP_ERROR);
      httpError = code;
    }

    public synchronized Map<String, Object> snapshot() {
      var names = new ArrayList<String>();
      for (var event : events) names.add(event.name());
      var result = new LinkedHashMap<String, Object>();
      result.put("events", names);
      result.put("lastMainFrameError", loadError);
      result.put("lastMainFrameHttpStatus", httpError);
      return result;
    }
  }
}
