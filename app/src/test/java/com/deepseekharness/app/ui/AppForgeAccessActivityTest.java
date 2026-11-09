package com.deepseekharness.app.ui;

import static org.junit.Assert.*;

import android.app.Application;
import android.content.Context;
import android.content.DialogInterface;
import android.content.Intent;
import android.net.Uri;
import android.os.Looper;
import android.view.View;
import android.view.ViewGroup;
import android.widget.Button;
import androidx.appcompat.app.AlertDialog;
import com.deepseekharness.app.core.AppForgeAccess;
import com.deepseekharness.app.core.AppForgeAgent;
import com.deepseekharness.app.core.ConfigStore;
import com.deepseekharness.app.util.AppForgeWorkspace;
import com.deepseekharness.app.util.UiText;
import java.io.File;
import java.io.IOException;
import java.nio.file.Files;
import java.util.Map;
import org.junit.After;
import org.junit.Before;
import org.junit.Test;
import org.junit.runner.RunWith;
import org.robolectric.Robolectric;
import org.robolectric.RobolectricTestRunner;
import org.robolectric.RuntimeEnvironment;
import org.robolectric.annotation.Config;
import org.robolectric.shadow.api.Shadow;
import org.robolectric.shadows.ShadowActivity;
import org.robolectric.shadows.ShadowDialog;
import org.robolectric.shadows.ShadowLooper;

@RunWith(RobolectricTestRunner.class)
@Config(sdk = 35, application = Application.class)
public class AppForgeAccessActivityTest {
  private Context app;
  private File marker;

  @Before
  public void candidate() {
    org.junit.Assume.assumeTrue(AppForgeAccess.enabled());
    app = RuntimeEnvironment.getApplication();
    marker = new File(app.getNoBackupFilesDir(), "appforge-workbench-retirement");
  }

  @After
  public void resetWithoutRuntime() {
    if (marker == null) return;
    // Robolectric records the Main intent. It never launches the full runtime.
    if (marker.exists()) assertTrue(marker.delete());
    AppForgeAccess.restrict(app).join();
  }

  @Test
  public void confirmationIsRequiredBeforeOpeningFullWorkbench() {
    assertFalse(AppForgeAccess.allowsWorkbench());
    var activity = Robolectric.buildActivity(AppForgeAccessActivity.class).setup().get();
    ShadowActivity shadow = Shadow.extract(activity);
    ShadowLooper main = Shadow.extract(Looper.getMainLooper());
    var enable = button(activity.getWindow().getDecorView(),
        UiText.choose("开启完全访问", "Enable full access"));
    assertNotNull(enable);
    enable.performClick();
    var dialog = (AlertDialog) ShadowDialog.getLatestDialog();
    dialog.getButton(DialogInterface.BUTTON_NEGATIVE).performClick();
    main.idle();
    assertFalse(AppForgeAccess.allowsWorkbench());
    assertNull(shadow.getNextStartedActivity());

    enable.performClick();
    dialog = (AlertDialog) ShadowDialog.getLatestDialog();
    dialog.getButton(DialogInterface.BUTTON_POSITIVE).performClick();
    main.idle();
    assertTrue(AppForgeAccess.allowsWorkbench());
    assertTrue(AppForgeAccess.needsRetirement(app));
    assertEquals(MainActivity.class.getName(),
        shadow.getNextStartedActivity().getComponent().getClassName());
  }

  @Test
  public void supervisedModeDoesNotOpenFullWorkbenchAndCanBeExited() throws Exception {
    var activity = Robolectric.buildActivity(AppForgeAccessActivity.class).setup().get();
    ShadowActivity shadow = Shadow.extract(activity);
    ShadowLooper main = Shadow.extract(Looper.getMainLooper());
    var entry = button(activity.getWindow().getDecorView(),
        UiText.choose("开启监督模式", "Enable supervised mode"));
    assertNotNull(entry);
    entry.performClick();
    var dialog = (AlertDialog) ShadowDialog.getLatestDialog();
    dialog.getButton(DialogInterface.BUTTON_NEGATIVE).performClick();
    main.idle();
    assertEquals(AppForgeAccess.Mode.RESTRICTED, AppForgeAccess.mode());
    entry.performClick();
    dialog = (AlertDialog) ShadowDialog.getLatestDialog();
    dialog.getButton(DialogInterface.BUTTON_POSITIVE).performClick();
    main.idle();
    assertEquals(AppForgeAccess.Mode.SUPERVISED, AppForgeAccess.mode());
    assertFalse(AppForgeAccess.allowsWorkbench());
    assertFalse(marker.exists());
    assertNull(shadow.getNextStartedActivity());
    assertThrows(IOException.class, () -> AppForgeAccess.confirmFullAccess(app));
    entry.performClick();
    main.idle();
    assertEquals(AppForgeAccess.Mode.RESTRICTED, AppForgeAccess.mode());
  }

  @Test
  public void markerFromPreviousProcessCannotGrantOrReenableFullAccess() throws Exception {
    assertTrue(marker.createNewFile());
    assertTrue(AppForgeAccess.needsRetirement(app));
    assertFalse(AppForgeAccess.allowsWorkbench());
    assertThrows(IOException.class, () -> AppForgeAccess.confirmFullAccess(app));
  }

  @Test
  public void launcherExtrasCannotOpenFullWorkbench() {
    var request = new Intent(app, MainActivity.class)
        .putExtra("skip_extract", true)
        .putExtra("open_launch", true);
    var activity = Robolectric.buildActivity(MainActivity.class, request).create().get();
    ShadowActivity shadow = Shadow.extract(activity);
    assertTrue(activity.isFinishing());
    assertFalse(AppForgeAccess.allowsWorkbench());
    assertEquals(AppForgeAccessActivity.class.getName(),
        shadow.getNextStartedActivity().getComponent().getClassName());
  }

  @Test
  public void restoredWorkbenchPermissionPreferenceCannotGrantAppForgeAccess() {
    // 上游偏好可能来自旧安装或备份，授权仍必须由本进程的原生确认产生。
    var config = new ConfigStore(app);
    config.setPermissionMode("danger-full-access");
    assertEquals("danger-full-access", config.getPermissionMode());
    var activity = Robolectric.buildActivity(MainActivity.class).create().get();
    ShadowActivity shadow = Shadow.extract(activity);
    assertTrue(activity.isFinishing());
    assertFalse(AppForgeAccess.allowsWorkbench());
    assertEquals(AppForgeAccessActivity.class.getName(),
        shadow.getNextStartedActivity().getComponent().getClassName());
  }

  @Test
  public void taskAndToolAreCheckedAtTheNativeDispatcher() throws Exception {
    var file = File.createTempFile("appforge-test-", ".apk", app.getCacheDir());
    try {
      Files.write(file.toPath(), new byte[] {'P', 'K', 3, 4, 1});
      var first = AppForgeAgent.stage(app, Uri.fromFile(file));
      var args = Map.of("file", AppForgeWorkspace.INPUT);
      assertTrue(AppForgeAgent.dispatch(first, AppForgeAgent.INSPECT, args).startsWith("SHA-256 "));
      assertEquals("APPFORGE_TOOL_NOT_ALLOWED", assertThrows(IOException.class,
          () -> AppForgeAgent.dispatch(first, AppForgeAgent.BASH, Map.of("command", AppForgeAgent.FULL_PROBE)))
          .getMessage());
      assertEquals("APPFORGE_TOOL_NOT_ALLOWED", assertThrows(IOException.class,
          () -> AppForgeAgent.dispatch(first, "enableFullAccess", Map.of())).getMessage());
      assertEquals("APPFORGE_TOOL_ARGUMENTS", assertThrows(IOException.class,
          () -> AppForgeAgent.dispatch(first, AppForgeAgent.INSPECT, Map.of("file", AppForgeWorkspace.INPUT,
              "workspace", file.getPath()))).getMessage());
      var second = AppForgeAgent.stage(app, Uri.fromFile(file));
      assertNotEquals(first, second);
      assertEquals("APPFORGE_TASK_REJECTED", assertThrows(IOException.class,
          () -> AppForgeAgent.dispatch(first, AppForgeAgent.INSPECT, args)).getMessage());
      assertTrue(AppForgeAgent.dispatch(second, AppForgeAgent.INSPECT, args).startsWith("SHA-256 "));
    } finally {
      assertTrue(file.delete());
    }
  }

  private static Button button(View view, String text) {
    if (view instanceof Button b && text.contentEquals(b.getText())) return b;
    if (view instanceof ViewGroup group) {
      for (int index = 0; index < group.getChildCount(); index++) {
        Button match = button(group.getChildAt(index), text);
        if (match != null) return match;
      }
    }
    return null;
  }
}
