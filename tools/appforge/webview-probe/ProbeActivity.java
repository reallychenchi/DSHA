package org.appforge.tests.webviewprobe;

import android.app.Activity;
import android.graphics.Canvas;
import android.graphics.Insets;
import android.os.*;
import android.view.*;
import android.webkit.*;
import android.webkit.CookieManager;
import android.widget.*;
import java.io.*;
import java.net.*;
import java.nio.charset.StandardCharsets;
import java.util.*;
import java.util.concurrent.atomic.AtomicBoolean;

/** 自有诊断夹具：仅比较可见/被原生面板遮盖时的回环加载，不读取 AppForge 数据。 */
public final class ProbeActivity extends Activity {
  private static final String TAG = "AppForgeWebViewProbe";
  private static final String ACK_PATH = "/probe-ack";
  private static final int MAX_HEADER_BYTES = 8192;
  private static final long CASE_MILLIS = 20000;
  private final Handler main = new Handler(Looper.getMainLooper());
  private final ArrayList<String> events = new ArrayList<>();
  private FrameLayout root;
  private LinearLayout panel;
  private TextView report;
  private Case active;
  private int generation;

  private final class Case {
    final int id = ++generation;
    final long started = SystemClock.elapsedRealtime();
    final AtomicBoolean alive = new AtomicBoolean(true);
    final String cookie = "af-probe=" + UUID.randomUUID();
    volatile boolean acknowledged;
    ServerSocket server;
    FrameLayout container;
    WebView browser;

    void note(String code) {
      final long elapsed = SystemClock.elapsedRealtime() - started;
      main.post(() -> {
        if (active != this || isFinishing()) return;
        events.add(elapsed + "ms " + code);
        if (events.size() > 30) events.remove(0);
        report.setText(android.text.TextUtils.join("\n", events));
        android.util.Log.i(TAG, "case=" + id + " " + code);
      });
    }

    void close() {
      alive.set(false);
      if (server != null) try { server.close(); } catch (IOException ignored) {}
      if (browser != null) browser.stopLoading();
      if (container != null) root.removeView(container);
      if (browser != null) browser.destroy();
    }

    void serve() {
      try {
        server.setSoTimeout(1000);
        int requests = 0;
        while (alive.get() && requests < 16) {
          try (Socket socket = server.accept()) {
            requests++;
            socket.setSoTimeout(3000);
            ByteArrayOutputStream bytes = new ByteArrayOutputStream();
            InputStream input = socket.getInputStream();
            int last = 0;
            while (true) {
              int next = input.read();
              if (next < 0) throw new EOFException();
              if (bytes.size() >= MAX_HEADER_BYTES) throw new IOException("HEADER_LIMIT");
              bytes.write(next);
              last = (last << 8) | next;
              if (last == 0x0d0a0d0a) break;
            }
            String request = new String(bytes.toByteArray(), StandardCharsets.US_ASCII);
            boolean ack = request.startsWith("GET " + ACK_PATH + " HTTP/1.");
            boolean hasCookie = false;
            for (String line : request.split("\r\n")) {
              if (!line.regionMatches(true, 0, "Cookie:", 0, 7)) continue;
              for (String value : line.substring(7).split(";"))
                if (value.trim().equals(cookie)) hasCookie = true;
            }
            int status = ack && !hasCookie ? 403 : 200;
            if (ack && hasCookie) { acknowledged = true; note("JS_COOKIE_ACK"); }
            else if (!ack) note("HTTP_ROOT cookie=" + hasCookie);
            String html = "<!doctype html><meta charset=utf-8><meta name=viewport content='width=device-width,initial-scale=1'>"
                + "<div id=root style='margin-top:320px'>AppForge loopback probe</div>"
                + "<script>fetch('" + ACK_PATH + "',{credentials:'same-origin'});</script>";
            byte[] body = (ack ? "ACK" : html).getBytes(StandardCharsets.UTF_8);
            socket.getOutputStream().write(("HTTP/1.1 " + status + " Probe\r\n"
                + "Content-Type: text/html; charset=utf-8\r\nCache-Control: no-store\r\n"
                + "Connection: close\r\nContent-Length: " + body.length + "\r\n\r\n")
                .getBytes(StandardCharsets.US_ASCII));
            socket.getOutputStream().write(body);
          } catch (SocketTimeoutException waiting) {
            // 仅用于定期观察本轮关闭标志，不延长测试期限。
          }
        }
      } catch (IOException error) {
        if (alive.get()) {
          note("SERVER_ERROR " + error.getClass().getSimpleName());
          android.util.Log.e(TAG, "SERVER_ERROR " + error.getClass().getSimpleName());
        }
      }
    }
  }

  @Override public void onCreate(Bundle state) {
    super.onCreate(state);
    root = new FrameLayout(this);
    root.setOnApplyWindowInsetsListener((view, insets) -> {
      Insets bars = insets.getInsets(WindowInsets.Type.systemBars());
      root.setPadding(bars.left, bars.top, bars.right, bars.bottom);
      return insets;
    });
    panel = new LinearLayout(this);
    panel.setOrientation(LinearLayout.VERTICAL);
    panel.setBackgroundColor(getColor(android.R.color.background_light));
    LinearLayout buttons = new LinearLayout(this);
    for (boolean visible : new boolean[] {false, true}) {
      Button button = new Button(this);
      button.setText(visible ? "可见测试" : "遮盖测试");
      button.setOnClickListener(v -> runCase(visible));
      buttons.addView(button, new LinearLayout.LayoutParams(0, -2, 1));
    }
    panel.addView(buttons);
    report = new TextView(this);
    report.setTextIsSelectable(true);
    ScrollView scroll = new ScrollView(this);
    scroll.addView(report);
    panel.addView(scroll, new LinearLayout.LayoutParams(-1, 0, 1));
    root.addView(panel, new FrameLayout.LayoutParams(-1, -1));
    setContentView(root);
    root.post(() -> runCase(false));
  }

  private void runCase(boolean visible) {
    if (active != null) active.close();
    events.clear();
    Case probe = new Case();
    active = probe;
    FrameLayout.LayoutParams layout = (FrameLayout.LayoutParams) panel.getLayoutParams();
    layout.height = visible ? Math.round(260 * getResources().getDisplayMetrics().density) : -1;
    panel.setLayoutParams(layout);
    probe.note(visible ? "MODE_VISIBLE" : "MODE_COVERED");
    probe.note("ANDROID_UID=" + android.os.Process.myUid());
    android.content.pm.PackageInfo provider = WebView.getCurrentWebViewPackage();
    probe.note("PROVIDER=" + (provider == null ? "MISSING" : provider.packageName + "/" + provider.versionName));
    try {
      probe.server = new ServerSocket(0, 8, InetAddress.getByName("127.0.0.1"));
      String base = "http://127.0.0.1:" + probe.server.getLocalPort() + "/";
      new Thread(probe::serve, "AppForgeProbeHttp").start();
      new Thread(() -> {
        HttpURLConnection connection = null;
        try {
          connection = (HttpURLConnection) new URL(base).openConnection(Proxy.NO_PROXY);
          connection.setConnectTimeout(3000); connection.setReadTimeout(3000);
          probe.note("NATIVE_HTTP=" + connection.getResponseCode());
          try (InputStream input = connection.getInputStream()) {
            byte[] bytes = new byte[1024];
            while (input.read(bytes) != -1) {}
          }
        } catch (IOException error) { probe.note("NATIVE_HTTP_ERROR"); }
        finally { if (connection != null) connection.disconnect(); }
      }, "AppForgeProbeControl").start();
      probe.container = new FrameLayout(this);
      probe.browser = new WebView(this) {
        boolean drawn;
        @Override protected void onDraw(Canvas canvas) {
          super.onDraw(canvas);
          if (!drawn) { drawn = true; probe.note("FIRST_DRAW"); }
        }
      };
      WebView browser = probe.browser;
      WebSettings settings = browser.getSettings();
      settings.setJavaScriptEnabled(true); settings.setDomStorageEnabled(true);
      settings.setAllowFileAccess(false); settings.setAllowContentAccess(false);
      settings.setMixedContentMode(WebSettings.MIXED_CONTENT_NEVER_ALLOW);
      browser.setWebViewClient(new WebViewClient() {
        @Override public void onPageStarted(WebView view, String url, android.graphics.Bitmap icon) { probe.note("PAGE_STARTED"); }
        @Override public void onPageFinished(WebView view, String url) { probe.note("PAGE_FINISHED"); }
        @Override public void onReceivedError(WebView view, WebResourceRequest request, WebResourceError error) {
          if (request.isForMainFrame()) probe.note("MAIN_ERROR=" + error.getErrorCode());
        }
        @Override public void onReceivedHttpError(WebView view, WebResourceRequest request, WebResourceResponse response) {
          if (request.isForMainFrame()) probe.note("MAIN_HTTP_ERROR=" + response.getStatusCode());
        }
      });
      browser.setWebChromeClient(new WebChromeClient() {
        @Override public void onProgressChanged(WebView view, int progress) {
          if (progress == 10 || progress == 100) probe.note("PROGRESS=" + progress);
        }
        @Override public boolean onConsoleMessage(ConsoleMessage message) {
          if (message.messageLevel() == ConsoleMessage.MessageLevel.ERROR) probe.note("CONSOLE_ERROR");
          return false;
        }
      });
      probe.container.setImportantForAccessibility(View.IMPORTANT_FOR_ACCESSIBILITY_NO_HIDE_DESCENDANTS);
      probe.container.setFocusable(false); probe.container.setClickable(false);
      probe.container.addView(browser, new FrameLayout.LayoutParams(-1, -1));
      root.addView(probe.container, 0, new FrameLayout.LayoutParams(Math.max(1, root.getWidth()), Math.max(1, root.getHeight())));
      CookieManager cookies = CookieManager.getInstance();
      cookies.setAcceptCookie(true); cookies.setAcceptThirdPartyCookies(browser, false);
      cookies.setCookie(base, probe.cookie + "; Path=/; HttpOnly; SameSite=Strict", ok -> {
        if (!probe.alive.get()) return;
        probe.note("COOKIE_ACCEPTED=" + Boolean.TRUE.equals(ok));
        if (Boolean.TRUE.equals(ok)) {
          probe.note("LOAD_REQUESTED"); browser.loadUrl(base); probe.note("LOAD_RETURNED");
        }
      });
      main.postDelayed(() -> {
        if (active != probe) return;
        probe.note(probe.acknowledged ? "CASE_PASSED" : "CASE_TIMEOUT");
        if (!probe.acknowledged) android.util.Log.e(TAG, "CASE_TIMEOUT");
        probe.alive.set(false);
        try { probe.server.close(); } catch (IOException ignored) {}
      }, CASE_MILLIS);
    } catch (IOException | RuntimeException error) {
      probe.note("CASE_ERROR " + error.getClass().getSimpleName());
      android.util.Log.e(TAG, "CASE_ERROR " + error.getClass().getSimpleName());
      probe.close();
    }
  }

  @Override protected void onDestroy() {
    if (active != null) active.close();
    super.onDestroy();
  }
}
