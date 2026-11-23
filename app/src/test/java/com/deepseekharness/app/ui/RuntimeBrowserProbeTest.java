package com.deepseekharness.app.ui;

import static org.junit.Assert.*;
import android.app.Application;
import android.net.Uri;
import android.webkit.*;
import android.view.ViewGroup;
import androidx.fragment.app.FragmentActivity;
import com.deepseekharness.app.util.TrialRenderDiagnostics;
import java.util.*;
import java.util.function.Consumer;
import org.junit.Test;
import org.junit.runner.RunWith;
import org.robolectric.*;
import org.robolectric.annotation.*;

@RunWith(RobolectricTestRunner.class)
@Config(sdk = 34, application = Application.class)
@LooperMode(LooperMode.Mode.PAUSED)
public class RuntimeBrowserProbeTest {
  private static WebResourceRequest request(boolean main) {
    return new WebResourceRequest() {
      public Uri getUrl() {
        throw new AssertionError("Diagnostics must not read URL");
      }

      public boolean isForMainFrame() {
        return main;
      }

      public boolean isRedirect() {
        return false;
      }

      public boolean hasGesture() {
        return false;
      }

      public String getMethod() {
        return "GET";
      }

      public Map<String, String> getRequestHeaders() {
        throw new AssertionError("No credential headers");
      }
    };
  }

  @Test
  public void actualProbeCallbacksObserveOnlyMainFrameCodesAndIgnoreRetiredCallbacks()
      throws Exception {
    try (var activity = Robolectric.buildActivity(FragmentActivity.class).setup()) {
      var owner = activity.get();
      var state = new TrialRenderDiagnostics.Browser();
      var failures = new ArrayList<String>();
      var method =
          RuntimeBrowserProbe.class.getDeclaredMethod(
              "webView",
              FragmentActivity.class,
              String.class,
              String.class,
              Consumer.class,
              TrialRenderDiagnostics.Browser.class);
      method.setAccessible(true);
      AutoCloseable close =
          (AutoCloseable)
              method.invoke(
                  null,
                  owner,
                  "http://127.0.0.1:41821/",
                  "synthetic-private-cookie",
                  (Consumer<String>) failures::add,
                  state);
      var root = (ViewGroup) owner.findViewById(android.R.id.content);
      var container = (ViewGroup) root.getChildAt(0);
      var view = (WebView) container.getChildAt(0);
      var shadow =
          (org.robolectric.shadows.ShadowWebView) org.robolectric.shadow.api.Shadow.extract(view);
      var client = shadow.getWebViewClient();
      // 子资源错误不应读取错误对象；退休后的主文档回调同样不应读取它。
      client.onReceivedError(view, request(false), null);
      assertEquals(0, state.snapshot().get("lastMainFrameError"));
      var response = new WebResourceResponse("text/plain", "utf-8", null);
      response.setStatusCodeAndReasonPhrase(503, "synthetic-private-description");
      client.onReceivedHttpError(view, request(true), response);
      client.onPageStarted(view, "synthetic-private-url", null);
      assertFalse(
          shadow
              .getWebChromeClient()
              .onConsoleMessage(
                  new ConsoleMessage(
                      "synthetic-private-message",
                      "synthetic-private-source",
                      7,
                      ConsoleMessage.MessageLevel.ERROR)));
      assertEquals(0, state.snapshot().get("lastMainFrameError"));
      assertEquals(503, state.snapshot().get("lastMainFrameHttpStatus"));
      assertFalse(state.snapshot().toString().contains("synthetic-private"));
      assertTrue(failures.isEmpty());
      assertFalse(view.getSettings().getAllowFileAccess());
      assertFalse(view.getSettings().getAllowContentAccess());
      assertEquals(WebSettings.MIXED_CONTENT_NEVER_ALLOW, view.getSettings().getMixedContentMode());
      close.close();
      var retired = state.snapshot();
      client.onPageFinished(view, "synthetic-private-url");
      client.onReceivedError(view, request(true), null);
      assertEquals(retired, state.snapshot());
      assertEquals(0, root.getChildCount());
    }
  }
}
