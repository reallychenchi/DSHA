package com.deepseekharness.app.ui;

import android.app.Activity;
import android.app.Instrumentation;
import android.content.Intent;
import android.graphics.Bitmap;
import android.graphics.Canvas;
import android.graphics.Color;
import android.graphics.Rect;
import android.graphics.drawable.Drawable;
import android.os.Bundle;
import android.view.View;
import android.view.ViewGroup;
import android.widget.EditText;
import android.widget.TextView;
import androidx.appcompat.app.AppCompatDelegate;
import androidx.core.graphics.ColorUtils;
import com.deepseekharness.app.R;
import com.deepseekharness.app.core.ConfigStore;
import java.io.File;
import java.io.FileOutputStream;
import java.io.InputStream;
import java.util.ArrayList;
import java.util.List;
import java.util.function.BooleanSupplier;

/** 仅调试包：原生布局尺寸/截图检查与安全导航回归，不进入正式 APK。 */
public final class LayoutAuditInstrumentation extends Instrumentation {
  static int width = 360, height = 720;
  static float scale = 1;
  private Bundle args;
  private int checks, centered, colors;
  private double minimum = 100;
  private final List<String> failures = new ArrayList<>();
  private final java.util.IdentityHashMap<View, Integer> painted =
      new java.util.IdentityHashMap<>();
  private File folder;

  @Override
  public void onCreate(Bundle value) {
    super.onCreate(value);
    args = value;
    start();
  }

  @Override
  public void callActivityOnCreate(Activity activity, Bundle value) {
    super.callActivityOnCreate(activity, value);
    activity
        .getWindow()
        .addFlags(
            android.view.WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON
                | android.view.WindowManager.LayoutParams.FLAG_TURN_SCREEN_ON
                | android.view.WindowManager.LayoutParams.FLAG_SHOW_WHEN_LOCKED);
  }

  private void require(boolean value, String reason) {
    if (!value) throw new AssertionError(reason);
  }

  private void until(BooleanSupplier ready, String reason) throws Exception {
    long end = System.currentTimeMillis() + 30000;
    while (!ready.getAsBoolean() && System.currentTimeMillis() < end) Thread.sleep(50);
    require(ready.getAsBoolean(), reason);
  }

  private void shell(String command) throws Exception {
    try (android.os.ParcelFileDescriptor p = getUiAutomation().executeShellCommand(command);
        InputStream input = new android.os.ParcelFileDescriptor.AutoCloseInputStream(p)) {
      while (input.read() != -1) {}
    }
  }

  private void ui(Runnable work) throws Exception {
    Throwable[] error = {null};
    runOnMainSync(
        () -> {
          try {
            work.run();
          } catch (Throwable e) {
            error[0] = e;
          }
        });
    if (error[0] != null) throw new Exception("界面检查失败", error[0]);
  }

  private String id(View v) {
    try {
      return v.getResources().getResourceEntryName(v.getId());
    } catch (Exception e) {
      return v.getClass().getSimpleName();
    }
  }

  private int background(View v, int base) {
    Integer known = painted.get(v);
    if (known != null) return known;
    if (v.getParent() instanceof View) base = background((View) v.getParent(), base);
    Drawable d = v.getBackground();
    if (d == null) {
      painted.put(v, base);
      return base;
    }
    Drawable copy =
        d.getConstantState() == null
            ? d
            : d.getConstantState().newDrawable(v.getResources()).mutate();
    Rect previous = new Rect(copy.getBounds());
    Bitmap b = Bitmap.createBitmap(40, 40, Bitmap.Config.ARGB_8888);
    copy.setState(v.getDrawableState());
    copy.setBounds(0, 0, 40, 40);
    copy.draw(new Canvas(b));
    int color = b.getPixel(20, 20);
    b.recycle();
    copy.setBounds(previous);
    int result = ColorUtils.compositeColors(color, base);
    painted.put(v, result);
    return result;
  }

  private void audit(View v, String name) {
    if (v.getVisibility() != View.VISIBLE) return;
    float density = v.getResources().getDisplayMetrics().density;
    if (v instanceof TextView) {
      if ("style".equals(args.getString("mode"))) alignment((TextView) v, name);
      TextView t = (TextView) v;
      if (t.getText().length() > 0 || t.getHint() != null && t.getHint().length() > 0) {
        int bg = background(v, v.getContext().getColor(R.color.surface));
        int fg = t.getText().length() > 0 ? t.getCurrentTextColor() : t.getCurrentHintTextColor();
        fg =
            ColorUtils.compositeColors(
                ColorUtils.setAlphaComponent(fg, Math.round(Color.alpha(fg) * v.getAlpha())), bg);
        double contrast = ColorUtils.calculateContrast(fg, bg);
        minimum = Math.min(minimum, contrast);
        checks++;
        if (contrast < 4.5) failures.add(name + " / " + id(v) + " 对比度 " + contrast);
        android.text.Layout lines = t.getLayout();
        if (lines != null
            && !(t instanceof EditText)
            && lines.getHeight()
                > t.getHeight() - t.getCompoundPaddingTop() - t.getCompoundPaddingBottom() + 2)
          failures.add(name + " / " + id(v) + " 文字高度裁切 " + lines.getHeight() + "/" + t.getHeight());
        if (lines != null && t.getEllipsize() == null && !(t instanceof EditText))
          for (int i = 0; i < lines.getLineCount(); i++)
            if (lines.getLineMax(i)
                > t.getWidth() - t.getCompoundPaddingLeft() - t.getCompoundPaddingRight() + 2)
              failures.add(name + " / " + id(v) + " 文字宽度溢出");
      }
    }
    if (v.isClickable()
        && v.isEnabled()
        && v.getWidth() > 0
        && v.getHeight() > 0
        && !(v instanceof TextView && ((TextView) v).isTextSelectable() && !(v instanceof EditText))
        && !(v instanceof com.termux.view.TerminalView)
        && !(v instanceof android.webkit.WebView)) {
      if (v.getWidth() / density < 43.5f || v.getHeight() / density < 43.5f)
        failures.add(
            name
                + " / "
                + id(v)
                + " 触摸区域过小 "
                + Math.round(v.getWidth() / density)
                + "x"
                + Math.round(v.getHeight() / density));
    }
    if (v instanceof ViewGroup) {
      ViewGroup group = (ViewGroup) v;
      for (int i = 0; i < group.getChildCount(); i++) audit(group.getChildAt(i), name);
      // 同一行的操作不应相互覆盖；容器与其内部控件不在此比较。
      for (int i = 0; i < group.getChildCount(); i++)
        for (int j = i + 1; j < group.getChildCount(); j++) {
          View a = group.getChildAt(i), b = group.getChildAt(j);
          if (a.getVisibility() != View.VISIBLE
              || b.getVisibility() != View.VISIBLE
              || !a.isClickable()
              || !b.isClickable()) continue;
          Rect ra = new Rect(a.getLeft(), a.getTop(), a.getRight(), a.getBottom()),
              rb = new Rect(b.getLeft(), b.getTop(), b.getRight(), b.getBottom());
          if (Rect.intersects(ra, rb)) failures.add(name + " / " + id(a) + " 与 " + id(b) + " 重叠");
        }
    }
  }

  private boolean centeredAction(TextView view) {
    if (view instanceof android.widget.CompoundButton || view instanceof EditText) return false;
    if (view instanceof android.widget.Button) return true;
    int id = view.getId();
    return id == R.id.settings_language
        || id == R.id.config_overlay_style
        || id == R.id.config_workspace_entry
        || id == R.id.environment_recovery_banner
        || id == R.id.pty_title
        || id == R.id.btnMarket
        || id == R.id.btnInstalled
        || id == R.id.btnRefresh
        || id == R.id.btnPluginPaste
        || id == R.id.btnPluginInstall
        || id == R.id.btnImport
        || id == R.id.btnExport
        || id == R.id.pluginActions
        || id == R.id.pty_font_dec
        || id == R.id.pty_font_inc
        || id == R.id.pty_simple;
  }

  private void alignment(TextView view, String scene) {
    android.text.Layout layout = view.getLayout();
    if (!centeredAction(view)
        || layout == null
        || view.getText().length() == 0
        || view.getWidth() == 0) return;
    centered++;
    if (view.getText().toString().matches("[A-Za-z]+") && layout.getLineCount() > 1)
      failures.add(scene + " / " + id(view) + " 按钮单词被拆行：" + view.getText());
    float tolerance = 1.5f * view.getResources().getDisplayMetrics().density;
    float expectedY = view.getHeight() / 2f;
    float actualY = view.getTotalPaddingTop() + layout.getHeight() / 2f;
    if (Math.abs(expectedY - actualY) > tolerance)
      failures.add(scene + " / " + id(view) + " 文字上下不居中 " + (actualY - expectedY));
    float left = Float.MAX_VALUE, right = -Float.MAX_VALUE;
    for (int i = 0; i < layout.getLineCount(); i++) {
      left = Math.min(left, layout.getLineLeft(i));
      right = Math.max(right, layout.getLineRight(i));
    }
    float expectedX =
        (view.getCompoundPaddingLeft() + view.getWidth() - view.getCompoundPaddingRight()) / 2f;
    float actualX = view.getCompoundPaddingLeft() + (left + right) / 2f - view.getScrollX();
    if (Math.abs(expectedX - actualX) > tolerance)
      failures.add(scene + " / " + id(view) + " 文字左右不居中 " + (actualX - expectedX));
  }

  private Bitmap paint(android.content.Context context, int resource, int[] state) {
    Drawable drawable = context.getDrawable(resource).mutate();
    drawable.setState(state);
    drawable.jumpToCurrentState();
    Bitmap bitmap = Bitmap.createBitmap(160, 80, Bitmap.Config.ARGB_8888);
    drawable.setBounds(0, 0, 160, 80);
    drawable.draw(new Canvas(bitmap));
    return bitmap;
  }

  private void palette(android.content.Context context) {
    for (int[] state :
        new int[][] {{android.R.attr.state_enabled}, {-android.R.attr.state_enabled}}) {
      for (int[] pair :
          new int[][] {
            {R.drawable.bg_card, R.drawable.bg_polished_card},
            {R.drawable.bg_btn_primary, R.drawable.bg_polished_primary}
          }) {
        Bitmap expected = paint(context, pair[0], state), actual = paint(context, pair[1], state);
        try {
          require(expected.sameAs(actual), "同类框的背景像素不一致");
          colors++;
        } finally {
          expected.recycle();
          actual.recycle();
        }
      }
      int expected =
          androidx.core.content.ContextCompat.getColorStateList(
                  context, R.color.button_primary_text)
              .getColorForState(state, 0);
      int actual =
          androidx.core.content.ContextCompat.getColorStateList(
                  context, R.color.polished_primary_text)
              .getColorForState(state, 0);
      require(expected == actual, "同类主按钮的文字颜色不一致");
      colors++;
    }
    Bitmap card = paint(context, R.drawable.bg_card, new int[] {android.R.attr.state_enabled});
    try {
      for (int x : new int[] {40, 80, 120})
        for (int y : new int[] {20, 40, 60}) {
          require(card.getPixel(x, y) == context.getColor(R.color.card), "卡片底色存在渐变色差");
          colors++;
        }
    } finally {
      card.recycle();
    }
  }

  private void save(View root, String name) throws Exception {
    ui(
        () -> {
          Bitmap image =
              Bitmap.createBitmap(root.getWidth(), root.getHeight(), Bitmap.Config.ARGB_8888);
          Canvas canvas = new Canvas(image);
          canvas.translate(-root.getScrollX(), -root.getScrollY());
          root.draw(canvas);
          try (FileOutputStream out = new FileOutputStream(new File(folder, name + ".png"))) {
            image.compress(Bitmap.CompressFormat.PNG, 100, out);
          } catch (Exception e) {
            throw new RuntimeException(e);
          } finally {
            image.recycle();
          }
        });
  }

  private TextView findText(View view, String label) {
    if (view instanceof TextView
        && com.deepseekharness.app.util.UiText.text(label)
            .contentEquals(((TextView) view).getText())) return (TextView) view;
    if (view instanceof ViewGroup)
      for (int i = 0; i < ((ViewGroup) view).getChildCount(); i++) {
        TextView match = findText(((ViewGroup) view).getChildAt(i), label);
        if (match != null) return match;
      }
    return null;
  }

  private void navigation() throws Exception {
    shell("am start -W -n com.dsh.client/com.deepseekharness.app.ui.MainActivity");
    until(
        () ->
            MainActivity.active() != null
                && MainActivity.active()
                    .getLifecycle()
                    .getCurrentState()
                    .isAtLeast(androidx.lifecycle.Lifecycle.State.RESUMED),
        "主页面未就绪");
    ConfigStore store = new ConfigStore(getTargetContext());
    String port = store.getPort();
    ui(
        () ->
            ((com.google.android.material.bottomnavigation.BottomNavigationView)
                    MainActivity.active().findViewById(R.id.bottom_nav))
                .setSelectedItemId(R.id.nav_settings));
    until(() -> MainActivity.active().findViewById(R.id.settings_tabs) != null, "设置页未打开");
    ui(
        () ->
            ((ViewGroup) MainActivity.active().findViewById(R.id.settings_tabs))
                .getChildAt(1)
                .performClick());
    until(() -> MainActivity.active().findViewById(R.id.config_save) != null, "配置页未打开");
    require(
        ((TextView) MainActivity.active().findViewById(R.id.app_title))
            .getText()
            .toString()
            .equals(com.deepseekharness.app.util.UiText.text("配置")),
        "子页标题错误");
    require(
        MainActivity.active().findViewById(R.id.sub_back).getVisibility() == View.VISIBLE,
        "返回入口缺失");
    ui(() -> ((EditText) MainActivity.active().findViewById(R.id.config_port)).setText("39081"));
    MainActivity before = MainActivity.active();
    ui(() -> before.findViewById(R.id.btn_theme).performClick());
    until(
        () ->
            MainActivity.active() != null
                && MainActivity.active() != before
                && MainActivity.active().findViewById(R.id.config_save) != null,
        "主题切换丢失子页");
    require(
        ((EditText) MainActivity.active().findViewById(R.id.config_port))
            .getText()
            .toString()
            .equals("39081"),
        "主题切换丢失未保存输入");
    ui(() -> MainActivity.active().findViewById(R.id.sub_back).performClick());
    until(() -> MainActivity.active().findViewById(R.id.settings_tabs) != null, "返回设置失败");
    require(
        MainActivity.active().findViewById(R.id.sub_back).getVisibility() == View.GONE,
        "根页面仍显示子页返回");
    require(store.getPort().equals(port), "未点击保存却修改了真实配置");
  }

  private void dialogs(LayoutPreviewActivity screen, String name) throws Exception {
    for (int kind = 0; kind < 4; kind++) {
      final int type = kind;
      androidx.appcompat.app.AlertDialog[] shown = {null};
      try {
        ui(
            () -> {
              if (type == 3) {
                shown[0] = AboutDialog.show(screen);
                return;
              }
              DshaDialogBuilder builder = new DshaDialogBuilder(screen);
              String cancel = com.deepseekharness.app.util.UiText.text("取消");
              if (type == 0)
                builder
                    .setTitle(
                        com.deepseekharness.app.util.UiText.choose("界面语言", "Interface language"))
                    .setSingleChoiceItems(
                        new String[] {
                          com.deepseekharness.app.util.UiText.choose("简体中文", "Simplified Chinese"),
                          "English"
                        },
                        0,
                        (d, w) -> {});
              else if (type == 1)
                builder
                    .setTitle(com.deepseekharness.app.util.UiText.text("持续允许读取短信？"))
                    .setMessage(
                        com.deepseekharness.app.util.UiText.text(
                            "当前 DSHA 环境内的助手和插件将能通过已授权的 root 或 ADB 查询短信，包括正文、号码和可能存在的验证码。\n\n后续短信查询不再逐条询问。可随时回到本页关闭，恢复逐次确认。"))
                    .setPositiveButton(
                        com.deepseekharness.app.util.UiText.text("允许短信读取"), (d, w) -> {});
              else
                builder
                    .setTitle(com.deepseekharness.app.util.UiText.text("导出插件包"))
                    .setMultiChoiceItems(
                        new String[] {"example-plugin-one", "example-plugin-two"},
                        new boolean[] {false, true},
                        (d, w, c) -> {})
                    .setPositiveButton(
                        com.deepseekharness.app.util.UiText.text("导出"), (d, w) -> {});
              shown[0] = builder.setNegativeButton(cancel, null).show();
            });
        waitForIdleSync();
        Thread.sleep(220);
        View root = shown[0].getWindow().getDecorView();
        ui(
            () -> {
              painted.clear();
              audit(root, name + "-dialog" + type);
            });
        save(root, name + "-dialog" + type);
      } finally {
        if (shown[0] != null) ui(() -> shown[0].dismiss());
      }
    }
  }

  @Override
  public void onStart() {
    if ("style".equals(args.getString("mode")) && "appforge-general".equals(args.getString("scene"))) {
      generalApkStyle();
      return;
    }
    if ("style".equals(args.getString("mode"))
        && "appforge-managed-tools".equals(args.getString("scene"))) {
      managedToolsStyle();
      return;
    }
    if ("style".equals(args.getString("mode"))
        && "appforge-apkset-limit".equals(args.getString("scene"))) {
      apkSetLimitStyle();
      return;
    }
    if ("style".equals(args.getString("mode"))
        && "appforge-draft-model".equals(args.getString("scene"))) {
      draftModelStyle();
      return;
    }
    if ("style".equals(args.getString("mode"))
        && "appforge-model-key".equals(args.getString("scene"))) {
      credentialStyle();
      return;
    }
    Bundle result = new Bundle();
    ConfigStore store = new ConfigStore(getTargetContext());
    String original = store.getUiTheme();
    String originalLanguage = store.getUiLanguagePreference();
    boolean hadLanguage =
        getTargetContext()
            .getSharedPreferences(com.deepseekharness.app.util.Constants.PREFS, 0)
            .contains("ui_language");
    folder = new File(getTargetContext().getCacheDir(), "layout-audit");
    folder.mkdirs();
    Activity active = null;
    try {
      boolean devices = "devices".equals(args.getString("mode"));
      shell(
          "am start -W -n com.dsh.client/com.deepseekharness.app.ui.MainActivity"
              + (devices ? " --ez limited_entry true" : ""));
      if (!devices) {
        long readyDeadline = System.currentTimeMillis() + 120000;
        com.deepseekharness.app.core.HarnessController controller =
            com.deepseekharness.app.core.HarnessController.get(getTargetContext());
        while ((!controller.isEnvironmentReady()
                || com.deepseekharness.app.BackupManager.isEnvironmentTaskBusy())
            && System.currentTimeMillis() < readyDeadline) Thread.sleep(150);
        require(
            controller.isEnvironmentReady()
                && !com.deepseekharness.app.BackupManager.isEnvironmentTaskBusy(),
            "环境更新未完成，布局验收尚未开始");
      }
      if (args.containsKey("language"))
        ui(() -> LanguageController.select(getTargetContext(), args.getString("language")));
      Thread.sleep(700);
      waitForIdleSync();
      int[][] profiles = {{320, 640}, {360, 720}, {392, 760}, {320, 640}, {360, 720}, {320, 400}};
      String[] scenes = {
        "launch_idle",
        "launch_error",
        "fragment_settings",
        "fragment_config",
        "fragment_workspace",
        "fragment_install",
        "plugins_market",
        "plugins_installed",
        "update_idle",
        "update_busy",
        "update_ready",
        "update_error",
        "activity_diagnostics",
        "activity_plugin_install",
        "fragment_pty_terminal",
        "fragment_terminal"
      };
      if (devices)
        scenes =
            new String[] {
              "activity_adb_pair", "fragment_install", "fragment_device_grants", "fragment_config"
            };
      boolean style = "style".equals(args.getString("mode"));
      if (style)
        scenes =
            new String[] {
              "launch_idle",
              "launch_error",
              "fragment_settings",
              "fragment_config",
              "fragment_workspace",
              "fragment_install",
              "plugins_market",
              "plugins_installed",
              "update_idle",
              "update_busy",
              "update_ready",
              "update_error",
              "activity_diagnostics",
              "activity_plugin_install",
              "fragment_pty_terminal",
              "fragment_terminal",
              "fragment_device_grants",
              "activity_adb_pair",
              "activity_extract",
              "activity_welcome",
              "welcome_page1",
              "welcome_page2",
              "welcome_page3"
            };
      boolean recovery = "recovery".equals(args.getString("mode"));
      if (recovery) scenes = new String[] {"recovery_empty", "recovery_records"};
      boolean quick = "quick".equals(args.getString("mode")) || style || recovery;
      boolean polish = "polish".equals(args.getString("mode"));
      boolean interactions = "interactions".equals(args.getString("mode"));
      for (boolean dark : new boolean[] {false, true}) {
        ui(
            () ->
                AppCompatDelegate.setDefaultNightMode(
                    dark ? AppCompatDelegate.MODE_NIGHT_YES : AppCompatDelegate.MODE_NIGHT_NO));
        Thread.sleep(500);
        waitForIdleSync();
        for (int n = 0; n < profiles.length; n++) {
          if (quick && n != 0 && n != 3 && n != 5) continue;
          if (interactions && n != 0 && n != 2 && n != 3) continue;
          width = profiles[n][0];
          height = profiles[n][1];
          scale = n >= 3 ? 1.3f : 1f;
          LayoutPreviewActivity screen =
              (LayoutPreviewActivity)
                  startActivitySync(
                      new Intent(getTargetContext(), LayoutPreviewActivity.class)
                          .setAction("layout." + System.nanoTime())
                          .putExtra("scene", scenes[0])
                          .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK));
          active = screen;
          if (style) ui(() -> palette(screen));
          for (String scene : scenes) {
            if (polish
                && !scene.equals("fragment_settings")
                && !scene.startsWith("plugins")
                && !scene.startsWith("update")) continue;
            if (interactions
                && !scene.equals("fragment_settings")
                && !scene.startsWith("plugins")
                && !scene.startsWith("launch")
                && !scene.equals("activity_diagnostics")) continue;
            ui(() -> screen.showScene(scene));
            waitForIdleSync();
            until(
                () -> screen.canvas.getWidth() > 0 && screen.canvas.getHeight() > 0,
                "布局未完成：" + scene);
            require(
                Math.abs(screen.getResources().getConfiguration().fontScale - scale) < 0.01,
                "字体倍率未应用");
            String name =
                (dark ? "dark" : "light")
                    + "-"
                    + width
                    + "x"
                    + height
                    + "-font"
                    + scale
                    + "-"
                    + scene;
            ui(
                () -> {
                  painted.clear();
                  audit(screen.canvas, name);
                });
            if (style && scene.equals("fragment_config"))
              require(findText(screen.canvas, "备份") == null, "配置页仍有多余的备份框");
            if (scene.equals("fragment_config"))
              require(
                  screen.canvas.findViewById(R.id.config_save).getBottom()
                      <= screen.canvas.getHeight(),
                  "保存按钮超出视口");
            if (scene.startsWith("plugins"))
              require(
                  ((TextView) screen.canvas.findViewById(R.id.btnRefresh)).getLineCount() == 1,
                  "检测插件按钮不得竖排换行");
            if (style && scene.equals("plugins_installed")) {
              for (int label :
                  new int[] {
                    R.string.plugin_sort_az,
                    R.string.plugin_sort_za,
                    R.string.plugin_sort_enabled,
                    R.string.plugin_sort_updates
                  }) {
                ui(() -> ((TextView) screen.canvas.findViewById(R.id.btnSort)).setText(label));
                waitForIdleSync();
                ui(
                    () -> {
                      painted.clear();
                      audit(screen.canvas.findViewById(R.id.btnSort), name + "-sort");
                    });
                require(
                    screen.canvas.findViewById(R.id.btnSort).getHeight()
                        == screen.canvas.findViewById(R.id.btnPluginUpdates).getHeight(),
                    "排序与更新按钮高度不一致");
              }
              ui(
                  () ->
                      ((TextView) screen.canvas.findViewById(R.id.btnSort))
                          .setText(R.string.plugin_sort_az));
              waitForIdleSync();
            }
            if (scene.equals("update_idle"))
              require(
                  screen.canvas.findViewById(R.id.update_install).getVisibility() == View.GONE,
                  "无更新时仍展示安装操作");
            if (scene.equals("update_busy"))
              require(
                  screen.canvas.findViewById(R.id.update_cancel).getVisibility() == View.VISIBLE
                      && !screen.canvas.findViewById(R.id.update_download).isEnabled(),
                  "下载状态操作错误");
            if (n == 0 || n == 1 || n == 3 || n == 5) save(screen.canvas, name);
            if (style && n == 5 && scene.equals("welcome_page1")) {
              android.widget.ScrollView scroll = (android.widget.ScrollView) screen.canvas;
              require(scroll.canScrollVertically(1), "短屏欢迎页不能滚动查看完整文案");
              ui(
                  () -> {
                    scroll.setSmoothScrollingEnabled(false);
                    scroll.fullScroll(View.FOCUS_DOWN);
                  });
              waitForIdleSync();
              require(scroll.getScrollY() > 0, "欢迎页没有实际滚动到底部");
              save(screen.canvas, name + "-bottom");
            }
          }
          if (style)
            dialogs(
                screen, (dark ? "dark" : "light") + "-" + width + "x" + height + "-font" + scale);
          ui(screen::finish);
          active = null;
          Bundle phase = new Bundle();
          phase.putString(
              "phase",
              (dark ? "黑夜" : "白天")
                  + " "
                  + width
                  + "x"
                  + height
                  + " 字体 "
                  + scale
                  + " 已检查，待修正 "
                  + failures.size());
          sendStatus(1, phase);
          try (FileOutputStream out = new FileOutputStream(new File(folder, "partial.txt"))) {
            out.write(
                String.join("\n", failures).getBytes(java.nio.charset.StandardCharsets.UTF_8));
          }
        }
      }
      if (!devices && !"recovery".equals(args.getString("mode"))) navigation();
      require(failures.isEmpty(), String.join("\n", failures));
      result.putString("result", "PASS");
      result.putString(
          "coverage",
          checks
              + " 文字状态，"
              + centered
              + " 居中检查，"
              + colors
              + " 颜色像素检查，最低对比度 "
              + minimum
              + ("recovery".equals(args.getString("mode"))
                  ? "；恢复页空记录与有记录状态、短屏/大字体/日夜排版通过"
                  : devices
                      ? "；设备页面布局/触摸/重叠、悬浮条预览和取消不保存、独立偏好保存通过"
                      : "；布局/触摸/重叠检查及真实子页返回、日夜切换、未保存输入保留通过"));
    } catch (Throwable error) {
      result.putString("result", "FAIL: " + android.util.Log.getStackTraceString(error));
    } finally {
      if (active != null) {
        Activity done = active;
        try {
          ui(done::finish);
        } catch (Exception ignored) {
        }
      }
      try {
        ui(
            () -> {
              store.setUiTheme(original);
              ThemeController.apply(getTargetContext());
            });
      } catch (Exception ignored) {
      }
      try {
        ui(
            () -> {
              var preferences =
                  getTargetContext()
                      .getSharedPreferences(com.deepseekharness.app.util.Constants.PREFS, 0);
              if (hadLanguage)
                preferences.edit().putString("ui_language", originalLanguage).commit();
              else preferences.edit().remove("ui_language").commit();
              LanguageController.apply(getTargetContext());
            });
      } catch (Exception ignored) {
      }
      try (FileOutputStream out = new FileOutputStream(new File(folder, "report.txt"))) {
        out.write(
            ("checks="
                    + checks
                    + " centered="
                    + centered
                    + " colors="
                    + colors
                    + " minimum="
                    + minimum
                    + "\n"
                    + String.join("\n", failures)
                    + "\n"
                    + result)
                .getBytes(java.nio.charset.StandardCharsets.UTF_8));
      } catch (Exception ignored) {
      }
    }
    finish(
        "PASS".equals(result.getString("result")) ? Activity.RESULT_OK : Activity.RESULT_CANCELED,
        result);
  }

  private void draftModelStyle() {
    Bundle result = new Bundle();
    String language = new ConfigStore(getTargetContext()).getUiLanguagePreference();
    int night = AppCompatDelegate.getDefaultNightMode();
    folder = new File(getTargetContext().getCacheDir(), "layout-audit-draft-model");
    folder.mkdirs();
    LayoutPreviewActivity screen = null;
    androidx.appcompat.app.AlertDialog dialog = null;
    try {
      require(getTargetContext().getPackageName().endsWith(".appforge.layoutaudit"), "AI 布局验收必须使用独立审计身份");
      var edits = new com.deepseekharness.app.appforge.AppForgeSkillComposer.Edits(
          "合成说明：核对身份，审批后只改副本；保留原版，安装与效果需分别验证。".repeat(4),
          "自有夹具方法", "a".repeat(64));
      var draft = new com.deepseekharness.app.appforge.AppForgeSkillComposer.Draft(
          "---\nname: owned-synthetic\ndescription: Synthetic layout audit\n---\n",
          "{\"title\":\"synthetic audit\"}", null, edits,
          com.deepseekharness.app.appforge.AppForgeHarnessJob.Change.AD);
      var seed = new com.deepseekharness.app.appforge.AppForgeSkillComposer.ModelSeed(
          java.util.UUID.randomUUID(), draft,
          "{\"sourcePackage\":\"cn.appforge.sprint1.adfixture\",\"versionCodes\":[1],"
              + "\"resource\":\"fixture_ad_enabled\",\"before\":true,\"after\":false,"
              + "\"recipeToolVersions\":{\"jadx\":\"1.5.6\",\"apktool\":\"3.0.3\",\"aapt2\":\"ReVanced v1.1.0\"},"
              + "\"validation\":{\"buildSigned\":true,\"testedDevices\":0,\"adGoneVerified\":false}}", "a".repeat(64));
      var proposal = new com.deepseekharness.app.appforge.AppForgeSkillSynthesis.Proposal(seed, draft, edits.notes(), edits.recipeTitle());
      Runnable forbidden = () -> { throw new AssertionError("布局验收不可发请求或保存"); };
      for (String lang : new String[] {"zh", "en"})
        for (boolean dark : new boolean[] {false, true}) {
          ui(() -> {
            LanguageController.select(getTargetContext(), lang);
            AppCompatDelegate.setDefaultNightMode(dark ? AppCompatDelegate.MODE_NIGHT_YES : AppCompatDelegate.MODE_NIGHT_NO);
          });
          for (float font : new float[] {1f, 1.3f}) {
            width = 320; height = 400; scale = font;
            screen = (LayoutPreviewActivity) startActivitySync(new Intent(getTargetContext(), LayoutPreviewActivity.class)
                .setAction("layout." + System.nanoTime()).putExtra("scene", "appforge_credential_host")
                .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK));
            final var host = screen;
            require(Math.abs(host.getResources().getConfiguration().fontScale - font) < .01, "字体倍率未应用");
            require(host.getResources().getConfiguration().getLocales().get(0).getLanguage().equals(lang), "资源语言未应用");
            for (boolean candidate : new boolean[] {false, true}) {
              final androidx.appcompat.app.AlertDialog[] shown = {null};
              ui(() -> shown[0] = candidate ? AppForgeDraftModelDialog.proposal(host, proposal, forbidden, () -> {})
                  : AppForgeDraftModelDialog.scope(host, seed, forbidden, () -> {}));
              dialog = shown[0];
              var active = dialog;
              String name = lang + "-" + dark + "-font" + font + (candidate ? "-candidate" : "-scope");
              ui(() -> active.getWindow().setLayout(Math.round(320 * host.getResources().getDisplayMetrics().density),
                  Math.round(376 * host.getResources().getDisplayMetrics().density)));
              waitForIdleSync();
              save(active.getWindow().getDecorView(), name + "-before-check");
              ui(() -> {
                painted.clear(); audit(active.getWindow().getDecorView(), name);
                for (int which : new int[] {-2}) {
                  var button = active.getButton(which); Rect visible = new Rect();
                  require(button.getGlobalVisibleRect(visible) && visible.height() >= button.getHeight(), "AI 操作按钮被裁切：" + which);
                }
              });
              int[] ids = candidate ? new int[] {R.id.appforge_draft_preview_skill, R.id.appforge_draft_preview_recipe,
                  R.id.appforge_draft_model_save}
                  : new int[] {R.id.appforge_draft_model_facts, R.id.appforge_draft_model_send};
              for (int id : ids) {
                ui(() -> {
                  View view = active.findViewById(id);
                  view.requestRectangleOnScreen(new Rect(0, Math.max(0, view.getHeight() - 20), view.getWidth(), view.getHeight()), true);
                });
                waitForIdleSync();
                save(active.getWindow().getDecorView(), name + "-scroll-" + id);
                ui(() -> {
                  View view = active.findViewById(id); Rect visible = new Rect();
                  var origin = new android.graphics.Point();
                  require(view.getGlobalVisibleRect(visible, origin) && visible.bottom >= origin.y + view.getHeight() - 1,
                      "AI 内容底部无法滚动到：" + name + "; id=" + id + "; height=" + view.getHeight()
                          + "; origin=" + origin + "; visible=" + visible);
                });
              }
              save(active.getWindow().getDecorView(), name);
              ui(active::dismiss); dialog = null;
            }
            ui(host::finish); screen = null;
          }
        }
      require(failures.isEmpty(), String.join("\n", failures));
      result.putString("result", "PASS");
      result.putString("coverage", "16 profiles; scope/candidate, zh/en, light/dark, 320x400, font 1/1.3; checks="
          + checks + "; centered=" + centered + "; minimumContrast=" + minimum);
    } catch (Throwable error) {
      result.putString("result", "FAIL: " + android.util.Log.getStackTraceString(error));
    } finally {
      var closing = dialog; var host = screen;
      try { ui(() -> {
        if (closing != null) closing.dismiss(); if (host != null) host.finish();
        LanguageController.select(getTargetContext(), language); AppCompatDelegate.setDefaultNightMode(night);
      }); } catch (Exception ignored) {}
    }
    finish("PASS".equals(result.getString("result")) ? Activity.RESULT_OK : Activity.RESULT_CANCELED, result);
  }

  private void generalApkStyle() {
    var result = new Bundle();
    String language = new ConfigStore(getTargetContext()).getUiLanguagePreference();
    int night = AppCompatDelegate.getDefaultNightMode();
    Activity screen = null;
    androidx.appcompat.app.AlertDialog shown = null;
    folder = new File(getTargetContext().getCacheDir(), "layout-audit-general-apk"); folder.mkdirs();
    try {
      require(getTargetContext().getPackageName().endsWith(".appforge.layoutaudit"), "通用任务布局必须使用独立审计身份");
      require(!com.deepseekharness.app.core.AppForgeAccess.allowsWorkbench(), "布局审计不得授权通用工作台");
      String sha = "a".repeat(64);
      var analysis = new com.deepseekharness.app.appforge.AppForgeGeneralJob.Analysis(java.util.UUID.randomUUID(), java.util.UUID.randomUUID(), sha, sha, 1, null, true, null);
      var detail = new com.deepseekharness.app.util.AppForgeStructuredPlan("org.appforge.samples.reader", "org.appforge.samples.reader.appforge",
          7, sha, sha, sha, sha, sha, 0, java.util.List.of(new com.deepseekharness.app.util.AppForgeStructuredPlan.Change(sha,
              "boolean-method", "Lorg/appforge/samples/reader/ReaderActivity;→showSponsoredCard()Z", true, false)));
      var plan = new com.deepseekharness.app.appforge.AppForgeGeneralJob.Plan(analysis, detail);
      var replay = new com.deepseekharness.app.appforge.AppForgeGeneralJob.Plan(
          new com.deepseekharness.app.appforge.AppForgeGeneralJob.Analysis(java.util.UUID.randomUUID(), java.util.UUID.randomUUID(), sha, sha, 0),
          new com.deepseekharness.app.util.AppForgeStructuredPlan(detail.sourcePackage(), detail.targetPackage(), detail.versionCode(),
              sha, sha, sha, sha, sha, 0, detail.changes(),
              new com.deepseekharness.app.util.AppForgeStructuredPlan.Provenance("recipe",
                  "appforge-structured-aaaaaaaaaaaa-bbbbbbbbbbbb", sha, sha)));
      var repairContext = new com.deepseekharness.app.util.AppForgeBuildReplan.Context(java.util.UUID.randomUUID(), sha);
      var repairAnalysis = new com.deepseekharness.app.appforge.AppForgeGeneralJob.Analysis(java.util.UUID.randomUUID(), java.util.UUID.randomUUID(), sha, sha, 0, null, true, repairContext);
      var repaired = new com.deepseekharness.app.appforge.AppForgeGeneralJob.Plan(repairAnalysis,
          new com.deepseekharness.app.util.AppForgeStructuredPlan(detail.sourcePackage(), detail.targetPackage(), detail.versionCode(),
              sha, sha, sha, sha, sha, 0, detail.changes(), detail.provenance(), repairContext));
      for (String lang : new String[] {"zh", "en"}) for (boolean dark : new boolean[] {false, true}) {
        ui(() -> { LanguageController.select(getTargetContext(), lang);
          AppCompatDelegate.setDefaultNightMode(dark ? AppCompatDelegate.MODE_NIGHT_YES : AppCompatDelegate.MODE_NIGHT_NO); });
        for (float font : new float[] {1f, 1.3f}) {
          width = 320; height = 400; scale = font;
          screen = startActivitySync(new Intent(getTargetContext(), LayoutPreviewActivity.class)
              .setAction("layout." + System.nanoTime()).putExtra("scene", "appforge_credential_host").addFlags(Intent.FLAG_ACTIVITY_NEW_TASK));
          var host = (androidx.appcompat.app.AppCompatActivity) screen;
          var config = host.getResources().getConfiguration();
          require(Math.abs(config.fontScale - font) < .01 && config.getLocales().get(0).getLanguage().equals(lang), "字体或语言未应用");
          require((config.uiMode & android.content.res.Configuration.UI_MODE_NIGHT_MASK)
              == (dark ? android.content.res.Configuration.UI_MODE_NIGHT_YES : android.content.res.Configuration.UI_MODE_NIGHT_NO), "主题未应用");
          for (int type = 0; type < 9; type++) {
            final int page = type;
            final androidx.appcompat.app.AlertDialog[] dialog = {null};
            ui(() -> dialog[0] = switch (page) {
              case 0, 3 -> AppForgeGeneralDialog.request(host, new com.deepseekharness.app.appforge.AppForgeAppInventory(host),
                  new com.deepseekharness.app.appforge.AppForgeAppInventory.Entry("org.appforge.samples.reader", "AppForge Reader Fixture", 7, "7.0", 0, 0),
                  page == 3 ? "" : "Remove sponsored advertising and preserve the article and other features.");
              case 1 -> AppForgeGeneralDialog.payloadDialog(host, analysis, "{\"request\":\"synthetic owned fixture\"}", () -> {}, () -> {});
              case 5 -> AppForgeGeneralDialog.requestDocument(host, android.net.Uri.parse("content://synthetic/owned-reader.apk"));
              case 6 -> AppForgeHarnessDialog.analyzeDocument(host, android.net.Uri.parse("content://synthetic/owned-reader.apk"));
              case 7 -> AppForgeGeneralDialog.reviewPlan(host, new com.deepseekharness.app.appforge.AppForgeGeneralJob(host), repaired);
              case 8 -> AppForgeGeneralDialog.payloadDialog(host, repairAnalysis, "{\"request\":\"synthetic repair fixture\",\"repair\":{\"failureCode\":\"APPFORGE_GENERAL_BUILD_REBUILD_FAILED\"}}", () -> {}, () -> {});
              default -> AppForgeGeneralDialog.reviewPlan(host, new com.deepseekharness.app.appforge.AppForgeGeneralJob(host), page == 4 ? replay : plan);
            });
            shown = dialog[0];
            require(shown != null, "审核页未显示");
            final var active = shown;
            ui(() -> active.getWindow().setLayout(Math.round(320 * host.getResources().getDisplayMetrics().density),
                Math.round(376 * host.getResources().getDisplayMetrics().density)));
            waitForIdleSync(); Thread.sleep(150);
            String name = lang + "-" + dark + "-font" + font + "-page" + page;
            save(active.getWindow().getDecorView(), "general-before-" + name);
            final StringBuilder dimensions = new StringBuilder();
            ui(() -> generalDimensions(active.getWindow().getDecorView(), dimensions, ""));
            java.nio.file.Files.write(new File(folder, "dimensions-" + name + ".txt").toPath(),
                dimensions.toString().getBytes(java.nio.charset.StandardCharsets.UTF_8));
            ui(() -> { painted.clear(); audit(active.getWindow().getDecorView(), name); });
            for (int buttonId : page == 6
                ? new int[] {android.content.DialogInterface.BUTTON_POSITIVE, android.content.DialogInterface.BUTTON_NEGATIVE, android.content.DialogInterface.BUTTON_NEUTRAL}
                : new int[] {android.content.DialogInterface.BUTTON_POSITIVE, android.content.DialogInterface.BUTTON_NEGATIVE}) {
              ui(() -> { var button = active.getButton(buttonId);
                button.requestRectangleOnScreen(new Rect(0, 0, button.getWidth(), button.getHeight()), true); });
              waitForIdleSync();
              ui(() -> { var button = active.getButton(buttonId); Rect visible = new Rect();
                require(button.isShown() && button.getGlobalVisibleRect(visible) && visible.height() >= button.getHeight(),
                    "通用任务按钮被裁切：" + name + " / " + button.getText()); });
            }
            if (page == 0 || page == 3 || page == 5) {
              save(active.getWindow().getDecorView(), "general-before-input-" + name);
              ui(() -> { var editor = findEditor(active.getWindow().getDecorView()); require(editor != null, "需求输入未显示");
                editor.requestRectangleOnScreen(new Rect(0, 0, editor.getWidth(), editor.getHeight()), true); });
              waitForIdleSync();
              ui(() -> { var editor = findEditor(active.getWindow().getDecorView()); var visible = new Rect();
                boolean isVisible = editor.getGlobalVisibleRect(visible);
                require(isVisible && visible.height() >= editor.getHeight(), "需求输入无法完整滚动到：" + name
                    + "; editorHeight=" + editor.getHeight() + "; visible=" + visible
                    + "; rootHeight=" + active.getWindow().getDecorView().getHeight()); });
            }
            if (page == 1 || page == 8) {
              ui(() -> { View preview = active.findViewById(R.id.appforge_general_payload_preview);
                require(preview != null, "发送内容查看入口未显示");
                preview.requestRectangleOnScreen(new Rect(0, 0, preview.getWidth(), preview.getHeight()), true); });
              waitForIdleSync();
              ui(() -> { View preview = active.findViewById(R.id.appforge_general_payload_preview); Rect visible = new Rect();
                require(preview.getGlobalVisibleRect(visible) && visible.height() >= preview.getHeight(),
                    "发送内容查看入口无法完整滚动到：" + name); });
            }
            save(active.getWindow().getDecorView(), "general-" + name);
            ui(active::dismiss); shown = null;
          }
          ui(host::finish); waitForIdleSync(); screen = null;
        }
      }
      require(failures.isEmpty(), String.join("\n", failures));
      result.putString("result", "PASS");
      result.putString("coverage", "72 dialogs; populated/empty/document request, file choice, input-review, model/recipe/repair plan-review; zh/en light/dark 320x400 font1/1.3; checks=" + checks);
    } catch (Throwable failure) { result.putString("result", android.util.Log.getStackTraceString(failure)); }
    finally {
      var host = screen; var dialog = shown;
      try { ui(() -> { if (dialog != null) dialog.dismiss(); if (host != null) host.finish();
        LanguageController.select(getTargetContext(), language); AppCompatDelegate.setDefaultNightMode(night); }); } catch (Exception ignored) {}
    }
    finish("PASS".equals(result.getString("result")) ? Activity.RESULT_OK : Activity.RESULT_CANCELED, result);
  }

  private void generalDimensions(View view, StringBuilder out, String indent) {
    Rect rect = new Rect(); view.getGlobalVisibleRect(rect);
    out.append(indent).append(view.getClass().getSimpleName()).append(" ").append(id(view))
        .append(" size=").append(view.getWidth()).append("x").append(view.getHeight())
        .append(" measured=").append(view.getMeasuredWidth()).append("x").append(view.getMeasuredHeight())
        .append(" visible=").append(rect).append(" visibility=").append(view.getVisibility()).append('\n');
    if (view instanceof android.view.ViewGroup group)
      for (int i = 0; i < group.getChildCount(); i++) generalDimensions(group.getChildAt(i), out, indent + " ");
  }

  private void managedToolsStyle() {
    var result = new Bundle();
    String language = new ConfigStore(getTargetContext()).getUiLanguagePreference();
    int night = AppCompatDelegate.getDefaultNightMode();
    Activity screen = null;
    folder = new File(getTargetContext().getCacheDir(), "layout-audit-managed-tools"); folder.mkdirs();
    try {
      require(getTargetContext().getPackageName().endsWith(".appforge.layoutaudit"), "工具布局必须使用独立审计身份");
      require(!com.deepseekharness.app.core.AppForgeAccess.allowsWorkbench(), "审计不得授权通用工作台");
      for (String lang : new String[] {"zh", "en"}) for (boolean dark : new boolean[] {false, true}) {
        ui(() -> { LanguageController.select(getTargetContext(), lang);
          AppCompatDelegate.setDefaultNightMode(dark ? AppCompatDelegate.MODE_NIGHT_YES : AppCompatDelegate.MODE_NIGHT_NO); });
        for (float font : new float[] {1f, 1.3f}) {
          width = 320; height = 400; scale = font;
          screen = startActivitySync(new Intent(getTargetContext(), AppForgeWorkbenchAuditActivity.class)
              .setAction("layout." + System.nanoTime()).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK));
          var host = screen;
          var config = host.getResources().getConfiguration();
          require(Math.abs(config.fontScale - font) < .01 && config.getLocales().get(0).getLanguage().equals(lang), "字体或语言未应用");
          require((config.uiMode & android.content.res.Configuration.UI_MODE_NIGHT_MASK)
              == (dark ? android.content.res.Configuration.UI_MODE_NIGHT_YES : android.content.res.Configuration.UI_MODE_NIGHT_NO), "主题未应用");
          var content = host.findViewById(android.R.id.content);
          ui(() -> { var params = content.getLayoutParams();
            params.width = Math.round(320 * host.getResources().getDisplayMetrics().density);
            params.height = Math.round(400 * host.getResources().getDisplayMetrics().density);
            content.setLayoutParams(params); });
          waitForIdleSync();
          String name = lang + "-" + dark + "-font" + font;
          ui(() -> { painted.clear(); audit(content, name); });
          var buttons = new ArrayList<android.widget.Button>();
          ui(() -> collectButtons(content, buttons));
          require(buttons.size() == 10, "受管工具操作数变化");
          for (var button : buttons) {
            require(button.isEnabled(), "默认受限的受管入口未启用");
            ui(() -> button.requestRectangleOnScreen(new Rect(0, 0, button.getWidth(), button.getHeight()), true));
            waitForIdleSync();
            ui(() -> { var visible = new Rect(); boolean shown = button.getGlobalVisibleRect(visible);
              require(shown && visible.height() >= button.getHeight(), "受管工具按钮无法完整滚动到: "
                  + name + " / " + button.getText() + " height=" + button.getHeight() + " visible=" + visible); });
          }
          save(content, "managed-" + name);
          ui(host::finish); waitForIdleSync(); screen = null;
        }
      }
      result.putString("result", "PASS");
      result.putString("coverage", "8 profiles; real restricted workbench; zh/en light/dark 320x400 font1/1.3; checks=" + checks);
    } catch (Throwable failure) { result.putString("result", android.util.Log.getStackTraceString(failure)); }
    finally {
      var host = screen;
      try { ui(() -> { if (host != null) host.finish(); LanguageController.select(getTargetContext(), language);
        AppCompatDelegate.setDefaultNightMode(night); }); } catch (Exception ignored) {}
    }
    finish("PASS".equals(result.getString("result")) ? Activity.RESULT_OK : Activity.RESULT_CANCELED, result);
  }

  /** 直接运行集合安装页，只读本机安装器元数据，不提交会话。 */
  private void apkSetLimitStyle() {
    var result = new Bundle();
    String language = new ConfigStore(getTargetContext()).getUiLanguagePreference();
    int night = AppCompatDelegate.getDefaultNightMode();
    Activity screen = null;
    folder = new File(getTargetContext().getCacheDir(), "layout-audit-apkset-limit"); folder.mkdirs();
    try {
      require(getTargetContext().getPackageName().endsWith(".appforge.layoutaudit"), "集合布局必须使用独立审计身份");
      var limit = new com.deepseekharness.app.appforge.AppForgeApkSetInstaller(getTargetContext()).installationLimit();
      require(limit != com.deepseekharness.app.util.AppForgeApkSetCompatibility.Limit.NONE, "当前设备未命中实测安装器限制");
      var backend = new com.deepseekharness.app.appforge.AppForgeApkSetInstaller(getTargetContext());
      int sessions = getTargetContext().getPackageManager().getPackageInstaller().getMySessions().size();
      com.deepseekharness.app.core.AppForgeAccess.confirmFullAccess(getTargetContext());
      try {
        requireUnsupported(() -> { backend.submit(null, null); return null; });
        requireUnsupported(backend::takeConfirmation);
        require(sessions == getTargetContext().getPackageManager().getPackageInstaller().getMySessions().size(),
            "被拒调用创建了安装会话");
      } finally { com.deepseekharness.app.core.AppForgeAccess.restrict(getTargetContext()).get(10, java.util.concurrent.TimeUnit.SECONDS); }
      for (String lang : new String[] {"zh", "en"}) for (boolean dark : new boolean[] {false, true}) {
        ui(() -> { LanguageController.select(getTargetContext(), lang);
          AppCompatDelegate.setDefaultNightMode(dark ? AppCompatDelegate.MODE_NIGHT_YES : AppCompatDelegate.MODE_NIGHT_NO); });
        for (float font : new float[] {1f, 1.3f}) {
          width = 320; height = 400; scale = font;
          screen = startActivitySync(new Intent(getTargetContext(), AppForgeApkSetAuditActivity.class)
              .setAction("layout." + System.nanoTime()).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK));
          var host = screen;
          require(Math.abs(host.getResources().getConfiguration().fontScale - font) < .01, "字体倍率未应用");
          require(host.getResources().getConfiguration().getLocales().get(0).getLanguage().equals(lang), "语言未应用");
          require((host.getResources().getConfiguration().uiMode & android.content.res.Configuration.UI_MODE_NIGHT_MASK)
              == (dark ? android.content.res.Configuration.UI_MODE_NIGHT_YES : android.content.res.Configuration.UI_MODE_NIGHT_NO),
              "日夜主题未应用");
          var content = host.findViewById(android.R.id.content);
          ui(() -> { var params = content.getLayoutParams();
            params.width = Math.round(320 * host.getResources().getDisplayMetrics().density);
            params.height = Math.round(400 * host.getResources().getDisplayMetrics().density);
            content.setLayoutParams(params); });
          waitForIdleSync();
          String name = lang + "-" + dark + "-font" + font;
          ui(() -> { painted.clear(); audit(content, name); });
          var buttons = new ArrayList<android.widget.Button>();
          ui(() -> collectButtons(content, buttons));
          require(buttons.size() == 4, "集合页操作数变化");
          require(!buttons.get(1).isEnabled() && !buttons.get(2).isEnabled(), "不兼容安装器操作未禁用");
          for (var button : buttons) {
            ui(() -> button.requestRectangleOnScreen(new Rect(0, 0, button.getWidth(), button.getHeight()), true));
            waitForIdleSync();
            ui(() -> { var visible = new Rect(); require(button.getGlobalVisibleRect(visible)
                && visible.height() >= button.getHeight(), "集合按钮无法完整滚动到"); });
          }
          save(content, name); ui(host::finish); screen = null;
        }
      }
      require(failures.isEmpty(), String.join("\n", failures));
      result.putString("result", "PASS");
      result.putString("coverage", "8 profiles; actual " + limit + "; native submit/confirm blocked in FULL, no new session; zh/en, light/dark, 320x400, font 1/1.3; checks=" + checks);
    } catch (Throwable error) { result.putString("result", "FAIL: " + android.util.Log.getStackTraceString(error)); }
    finally {
      var host = screen;
      try { ui(() -> { if (host != null) host.finish(); LanguageController.select(getTargetContext(), language);
        AppCompatDelegate.setDefaultNightMode(night); }); } catch (Exception ignored) {}
    }
    finish("PASS".equals(result.getString("result")) ? Activity.RESULT_OK : Activity.RESULT_CANCELED, result);
  }

  private static void collectButtons(View view, List<android.widget.Button> result) {
    if (view instanceof android.widget.Button button) result.add(button);
    if (view instanceof ViewGroup group)
      for (int i = 0; i < group.getChildCount(); i++) collectButtons(group.getChildAt(i), result);
  }

  private void requireUnsupported(java.util.concurrent.Callable<?> action) throws Exception {
    try { action.call(); throw new AssertionError("后端未拒绝不兼容安装器"); }
    catch (java.io.IOException expected) {
      require("APPFORGE_APKSET_INSTALLER_UNSUPPORTED".equals(expected.getMessage()), "拦截原因不属于安装器限制");
    }
  }

  /** 独立审计身份运行实际表单，只显示合成状态，不读写用户凭据或启动运行时。 */
  private void credentialStyle() {
    Bundle result = new Bundle();
    String language = new ConfigStore(getTargetContext()).getUiLanguagePreference();
    int night = AppCompatDelegate.getDefaultNightMode();
    folder = new File(getTargetContext().getCacheDir(), "layout-audit-model-key");
    folder.mkdirs();
    LayoutPreviewActivity screen = null;
    androidx.appcompat.app.AlertDialog dialog = null;
    try {
      require(getTargetContext().getPackageName().endsWith(".appforge.layoutaudit"),
          "凭据布局验收必须使用独立审计包名");
      var fakeStore = new AppForgeModelKeyDialog.Store() {
        public com.deepseekharness.app.util.CredentialRead read() {
          throw new AssertionError("布局验收不可读取凭据");
        }
        public boolean save(String value) {
          throw new AssertionError("布局验收不可保存凭据");
        }
      };
      for (String lang : new String[] {"zh", "en"})
        for (boolean dark : new boolean[] {false, true}) {
          ui(() -> {
            LanguageController.select(getTargetContext(), lang);
            AppCompatDelegate.setDefaultNightMode(dark
                ? AppCompatDelegate.MODE_NIGHT_YES : AppCompatDelegate.MODE_NIGHT_NO);
          });
          for (float font : new float[] {1f, 1.3f}) {
            width = 320;
            height = 400;
            scale = font;
            screen = (LayoutPreviewActivity) startActivitySync(
                new Intent(getTargetContext(), LayoutPreviewActivity.class)
                    .setAction("layout." + System.nanoTime())
                    .putExtra("scene", "appforge_credential_host")
                    .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK));
            final var host = screen;
            require(Math.abs(host.getResources().getConfiguration().fontScale - font) < 0.01,
                "字体倍率未应用");
            require(host.getResources().getConfiguration().getLocales().get(0).getLanguage().equals(lang),
                "Android 资源语言未应用");
            final androidx.appcompat.app.AlertDialog[] shown = {null};
            ui(() -> shown[0] = AppForgeModelKeyDialog.show(host, fakeStore,
                com.deepseekharness.app.util.CredentialRead.available("synthetic-never-displayed")));
            dialog = shown[0];
            waitForIdleSync();
            Thread.sleep(220);
            final var active = dialog;
            String name = lang + "-" + (dark ? "dark" : "light") + "-320x400-font" + font;
            ui(() -> {
              View root = active.getWindow().getDecorView();
              // 在真实 Pad 屏幕内约束为短屏视口，字体和对话框宽度沿用配置上下文。
              active.getWindow().setLayout(Math.round(320 * host.getResources().getDisplayMetrics().density),
                  Math.round(376 * host.getResources().getDisplayMetrics().density));
            });
            waitForIdleSync();
            save(active.getWindow().getDecorView(), name + "-before-check");
            ui(() -> {
              painted.clear();
              audit(active.getWindow().getDecorView(), name);
              {
                var button = active.getButton(android.content.DialogInterface.BUTTON_NEGATIVE);
                Rect visible = new Rect();
                require(button.isShown() && button.getGlobalVisibleRect(visible)
                    && visible.height() >= button.getHeight(), "凭据取消按钮被裁切"
                        + "; height=" + button.getHeight() + "; visible=" + visible);
              }
              var editor = findEditor(active.getWindow().getDecorView());
              require(editor != null && editor.length() == 0, "凭据输入必须为空");
              editor.requestRectangleOnScreen(new Rect(0, 0, editor.getWidth(), editor.getHeight()), true);
            });
            waitForIdleSync();
            ui(() -> {
              var editor = findEditor(active.getWindow().getDecorView());
              Rect visible = new Rect();
              require(editor.getGlobalVisibleRect(visible) && visible.height() >= editor.getHeight(),
                  "短屏中无法滚动到凭据输入");
            });
            for (int id : new int[] {R.id.appforge_model_key_save, R.id.appforge_model_key_clear}) {
              ui(() -> {
                View button = active.findViewById(id);
                button.requestRectangleOnScreen(new Rect(0, 0, button.getWidth(), button.getHeight()), true);
              });
              waitForIdleSync();
              ui(() -> {
                View button = active.findViewById(id);
                Rect visible = new Rect();
                require(button.getGlobalVisibleRect(visible) && visible.height() >= button.getHeight(),
                    "短屏中无法滚动到凭据操作：" + id);
              });
            }
            save(active.getWindow().getDecorView(), name);
            ui(active::dismiss);
            dialog = null;
            ui(host::finish);
            screen = null;
          }
        }
      require(failures.isEmpty(), String.join("\n", failures));
      result.putString("result", "PASS");
      result.putString("coverage", "8 profiles; zh/en, light/dark, 320x400, font 1/1.3; checks="
          + checks + "; centered=" + centered + "; minimumContrast=" + minimum);
    } catch (Throwable error) {
      result.putString("result", "FAIL: " + android.util.Log.getStackTraceString(error));
    } finally {
      final var closingDialog = dialog;
      final var closingScreen = screen;
      try {
        ui(() -> {
          if (closingDialog != null) closingDialog.dismiss();
          if (closingScreen != null) closingScreen.finish();
          LanguageController.select(getTargetContext(), language);
          AppCompatDelegate.setDefaultNightMode(night);
        });
      } catch (Exception ignored) {}
    }
    finish("PASS".equals(result.getString("result")) ? Activity.RESULT_OK : Activity.RESULT_CANCELED, result);
  }

  private static EditText findEditor(View view) {
    if (view instanceof EditText) return (EditText) view;
    if (view instanceof ViewGroup group)
      for (int i = 0; i < group.getChildCount(); i++) {
        var editor = findEditor(group.getChildAt(i));
        if (editor != null) return editor;
      }
    return null;
  }
}
