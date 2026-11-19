package com.deepseekharness.app.ui;

import static org.junit.Assert.*;

import android.content.DialogInterface;
import android.net.Uri;
import android.view.View;
import android.view.ViewGroup;
import android.widget.TextView;
import androidx.appcompat.app.AlertDialog;
import com.deepseekharness.app.appforge.AppForgeHarnessJob;
import com.deepseekharness.app.core.AppForgeAccess;
import com.deepseekharness.app.core.HarnessController;
import com.deepseekharness.app.core.RuntimeTasks;
import org.junit.Test;
import org.junit.runner.RunWith;
import org.robolectric.Robolectric;
import org.robolectric.RobolectricTestRunner;
import org.robolectric.annotation.Config;
import org.robolectric.shadows.ShadowDialog;
import org.robolectric.shadows.ShadowLooper;

@RunWith(RobolectricTestRunner.class)
@Config(sdk = 35, application = AppForgeDocumentDialogTest.App.class)
public class AppForgeDocumentDialogTest {
  public static class App extends com.deepseekharness.app.DshaApp {
    @Override public void onCreate() {
      getApplicationInfo().nativeLibraryDir = new java.io.File(getCacheDir(), "native").getAbsolutePath();
      RuntimeTasks.initialize(this);
    }
  }

  @Test public void selectingGeneralAnalysisDoesNotOpenTheUriOrStartAJobUntilExplicitAnalysis() throws Exception {
    org.junit.Assume.assumeTrue(AppForgeAccess.enabled());
    try (var controller = Robolectric.buildActivity(AppForgeWorkbenchActivity.class).setup()) {
      var activity = controller.get();
      var chooser = AppForgeHarnessDialog.analyzeDocument(activity, Uri.parse("content://unopened/selected-reader.apk"));
      assertTrue(chooser.getButton(DialogInterface.BUTTON_NEUTRAL).isEnabled());
      chooser.getButton(DialogInterface.BUTTON_POSITIVE).performClick();
      ShadowLooper.idleMainLooper();
      var request = (AlertDialog) ShadowDialog.getLatestDialog();
      assertNotSame(chooser, request);
      String shown = text(request.getWindow().getDecorView());
      assertTrue(shown.contains("64 MiB"));
      assertFalse(shown.contains("content://"));
      assertTrue(request.getButton(DialogInterface.BUTTON_POSITIVE).isEnabled());
      request.getButton(DialogInterface.BUTTON_NEGATIVE).performClick();
      ShadowLooper.idleMainLooper();
      assertTrue(new AppForgeHarnessJob(activity).listHistory().isEmpty());
      assertFalse(RuntimeTasks.isBusy());
      assertFalse(HarnessController.get(activity).isWebRunning());
      assertEquals(AppForgeAccess.Mode.RESTRICTED, AppForgeAccess.mode());
    }
  }

  @Test public void cancellingFileChoiceKeepsBothAnalysisPathsIdle() throws Exception {
    org.junit.Assume.assumeTrue(AppForgeAccess.enabled());
    try (var controller = Robolectric.buildActivity(AppForgeWorkbenchActivity.class).setup()) {
      var activity = controller.get();
      var chooser = AppForgeHarnessDialog.analyzeDocument(activity, Uri.parse("content://unopened/fixture.apk"));
      chooser.getButton(DialogInterface.BUTTON_NEGATIVE).performClick();
      ShadowLooper.idleMainLooper();
      assertTrue(new AppForgeHarnessJob(activity).listHistory().isEmpty());
      assertFalse(RuntimeTasks.isBusy());
    }
  }

  private static String text(View root) {
    var value = new StringBuilder();
    if (root instanceof TextView label) value.append(label.getText()).append('\n');
    if (root instanceof ViewGroup group)
      for (int i = 0; i < group.getChildCount(); i++) value.append(text(group.getChildAt(i)));
    return value.toString();
  }
}
