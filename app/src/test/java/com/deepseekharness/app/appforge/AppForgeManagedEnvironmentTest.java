package com.deepseekharness.app.appforge;

import static org.junit.Assert.*;

import android.net.Uri;
import com.deepseekharness.app.DshaApp;
import com.deepseekharness.app.core.AppForgeAccess;
import com.deepseekharness.app.core.HarnessController;
import com.deepseekharness.app.core.RuntimeTasks;
import java.io.IOException;
import org.junit.Test;
import org.junit.runner.RunWith;
import org.robolectric.RobolectricTestRunner;
import org.robolectric.RuntimeEnvironment;
import org.robolectric.annotation.Config;

@RunWith(RobolectricTestRunner.class)
@Config(sdk = 35, application = AppForgeManagedEnvironmentTest.App.class)
public class AppForgeManagedEnvironmentTest {
  public static class App extends DshaApp {
    @Override public void onCreate() { RuntimeTasks.initialize(this); }
  }

  @Test public void missingRuntimeFailsBeforeImportAndDoesNotStartWebOrRetainAuthority() throws Exception {
    org.junit.Assume.assumeTrue(AppForgeAccess.enabled());
    var app = RuntimeEnvironment.getApplication();
    // JVM 的 Application 没有 Android 安装器生成的 nativeLibraryDir。
    app.getApplicationInfo().nativeLibraryDir = new java.io.File(app.getCacheDir(), "native").getAbsolutePath();
    assertEquals(AppForgeAccess.Mode.RESTRICTED, AppForgeAccess.mode());
    var job = new AppForgeHarnessJob(app);
    var failure = assertThrows(IOException.class,
        () -> job.analyzeDocument(Uri.parse("content://unopened/input.apk"), new AppForgeHarnessJob.Cancellation()));
    assertEquals("APPFORGE_HARNESS_ENVIRONMENT_REQUIRED", failure.getMessage());
    assertFalse(HarnessController.get(app).isWebRunning());
    assertTrue(job.listHistory().isEmpty());
    assertFalse(RuntimeTasks.isBusy());
    Runnable next = () -> {};
    AppForgeAccess.registerManagedApkTask(app, next);
    AppForgeAccess.unregisterManagedApkTask(next);
    assertFalse(AppForgeAccess.allowsWorkbench());
  }
}
