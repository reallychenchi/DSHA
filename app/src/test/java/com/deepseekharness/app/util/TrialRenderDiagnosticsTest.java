package com.deepseekharness.app.util;

import static org.junit.Assert.*;
import static com.deepseekharness.app.util.TrialRenderDiagnostics.BrowserEvent.*;
import java.util.List;
import org.junit.Test;

public class TrialRenderDiagnosticsTest {
  @Test
  public void timeoutAfterHeadersRetainsHttpStatusAndCountsOneRequest() {
    var state = new TrialRenderDiagnostics.Http();
    state.begin();
    state.response(200);
    state.waiting(TrialRenderDiagnostics.Wait.SOCKET_TIMEOUT);
    assertEquals(1L, state.snapshot().get("polls"));
    assertEquals(200, state.snapshot().get("lastHttpStatus"));
    assertEquals("SOCKET_TIMEOUT", state.snapshot().get("lastOutcome"));
    assertEquals(false, state.snapshot().get("statusSeen"));
    state.begin();
    state.waiting(TrialRenderDiagnostics.Wait.CONNECT_FAILURE);
    assertEquals(2L, state.snapshot().get("polls"));
    assertEquals(0, state.snapshot().get("lastHttpStatus"));
  }

  @Test
  public void snapshotsKeepLastValidatedStatusWithoutChangingEarlierEvidence() {
    var state = new TrialRenderDiagnostics.Http();
    state.begin();
    state.response(200);
    state.status(false);
    var before = state.snapshot();
    state.begin();
    state.response(200);
    state.status(true);
    assertEquals(false, before.get("renderer"));
    assertEquals(true, state.snapshot().get("renderer"));
    assertEquals(true, state.snapshot().get("statusSeen"));
  }

  @Test
  public void browserHistoryIsBoundedAndContainsOnlyFixedEventsAndNumericCodes() {
    var state = new TrialRenderDiagnostics.Browser();
    state.event(WEBVIEW);
    state.event(ATTACHED);
    state.event(COOKIE_ACCEPTED);
    for (int i = 0; i < 10000; i++) state.event(PAGE_STARTED);
    state.loadError(-2);
    state.httpError(503);
    state.event(CONSOLE_ERROR);
    var before = state.snapshot();
    state.event(PAGE_FINISHED);
    assertEquals(
        List.of(
            "WEBVIEW",
            "ATTACHED",
            "COOKIE_ACCEPTED",
            "PAGE_STARTED",
            "MAIN_FRAME_ERROR",
            "MAIN_FRAME_HTTP_ERROR",
            "CONSOLE_ERROR"),
        before.get("events"));
    assertEquals(-2, before.get("lastMainFrameError"));
    assertEquals(503, before.get("lastMainFrameHttpStatus"));
    assertFalse(((List<?>) before.get("events")).contains("PAGE_FINISHED"));
    ((List<?>) before.get("events")).clear();
    assertFalse(((List<?>) state.snapshot().get("events")).isEmpty());
    assertEquals(3, before.size());
  }
}
