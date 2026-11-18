package com.deepseekharness.app.core;

import static org.junit.Assert.*;

import com.deepseekharness.app.DshaApp;
import com.deepseekharness.app.ForegroundActivity;
import android.app.Activity;
import java.io.File;
import org.junit.After;
import org.junit.Before;
import org.junit.Test;
import org.junit.runner.RunWith;
import org.robolectric.RobolectricTestRunner;
import org.robolectric.RuntimeEnvironment;
import org.robolectric.Robolectric;
import org.robolectric.android.controller.ActivityController;
import org.robolectric.annotation.Config;

/** 生命周期调用必须在解析控制器之前服从访问模式，拒绝后不能形成主线程回调循环。 */
@RunWith(RobolectricTestRunner.class)
@Config(sdk = 35, application = AppForgeForegroundRecoveryTest.App.class)
public class AppForgeForegroundRecoveryTest {
  public static class App extends DshaApp {
    int lookups;
    @Override public void onCreate() {}
    @Override public HarnessController harnessController() {
      lookups++;
      throw new IllegalStateException("TEST_CONTROLLER_REACHED");
    }
  }

  private App app;
  private ActivityController<Activity> screen;
  private final ForegroundActivity foreground = new ForegroundActivity();

  @Before public void setup() {
    app = (App) RuntimeEnvironment.getApplication();
    assertEquals(AppForgeAccess.Mode.RESTRICTED, AppForgeAccess.mode());
    screen = Robolectric.buildActivity(Activity.class).setup();
  }

  @After public void reset() {
    if (screen != null) {
      foreground.onActivityPaused(screen.get());
      screen.pause().stop().destroy();
    }
    var marker = new File(app.getNoBackupFilesDir(), "appforge-workbench-retirement");
    // 本测试从未创建控制器或运行时；移除测试授权标记后恢复受限状态。
    if (marker.exists()) assertTrue(marker.delete());
    AppForgeAccess.restrict(app).join();
  }

  @Test public void restrictedAndSupervisedForegroundDoNotResolveOrRestoreRuntime() throws Exception {
    org.junit.Assume.assumeTrue(AppForgeAccess.enabled());
    foreground.onActivityResumed(screen.get());
    assertEquals(0, app.lookups);
    AppForgeAccess.confirmSupervised(app);
    foreground.onActivityResumed(screen.get());
    assertEquals(0, app.lookups);
  }

  @Test public void fullAccessRetainsExistingForegroundControllerPath() throws Exception {
    org.junit.Assume.assumeTrue(AppForgeAccess.enabled());
    AppForgeAccess.confirmFullAccess(app);
    var error = assertThrows(IllegalStateException.class,
        () -> foreground.onActivityResumed(screen.get()));
    assertEquals("TEST_CONTROLLER_REACHED", error.getMessage());
    assertEquals(1, app.lookups);
  }

  @Test public void ordinaryDshaRetainsExistingForegroundControllerPath() {
    org.junit.Assume.assumeFalse(AppForgeAccess.enabled());
    var error = assertThrows(IllegalStateException.class,
        () -> foreground.onActivityResumed(screen.get()));
    assertEquals("TEST_CONTROLLER_REACHED", error.getMessage());
    assertEquals(1, app.lookups);
  }
}
