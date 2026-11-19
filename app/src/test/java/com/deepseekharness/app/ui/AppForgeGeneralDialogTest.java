package com.deepseekharness.app.ui;

import static org.junit.Assert.*;
import android.content.DialogInterface;
import android.view.View;
import android.view.ViewGroup;
import android.widget.TextView;
import com.deepseekharness.app.appforge.AppForgeGeneralJob;
import com.deepseekharness.app.appforge.AppForgeHarnessJob;
import com.deepseekharness.app.core.HarnessController;
import com.deepseekharness.app.core.RuntimeTasks;
import com.deepseekharness.app.util.AppForgeBuildReplan;
import com.deepseekharness.app.util.AppForgeStructuredPlan;
import java.util.List;
import java.util.UUID;
import java.util.concurrent.atomic.AtomicInteger;
import org.junit.Test;
import org.junit.runner.RunWith;
import org.robolectric.Robolectric;
import org.robolectric.RobolectricTestRunner;
import org.robolectric.annotation.Config;

@RunWith(RobolectricTestRunner.class)
@Config(sdk = 35, application = AppForgeDocumentDialogTest.App.class)
public class AppForgeGeneralDialogTest {
  @Test public void repairPlanShowsParentAndFreshApprovalWithoutStartingAnotherBuild() throws Exception {
    try (var controller = Robolectric.buildActivity(AppForgeWorkbenchActivity.class).setup()) {
      var activity = controller.get(); String sha = "a".repeat(64);
      var repair = new AppForgeBuildReplan.Context(UUID.randomUUID(), sha);
      var analysis = new AppForgeGeneralJob.Analysis(UUID.randomUUID(), UUID.randomUUID(), sha, sha, 0, null, true, repair);
      var detail = new AppForgeStructuredPlan("org.example.reader", "org.example.reader.appforge", 7, sha, sha, sha, sha, sha, 0,
          List.of(new AppForgeStructuredPlan.Change(sha, "boolean-method", "Lorg/example/Reader;→showSponsoredCard()Z", true, false)),
          AppForgeStructuredPlan.Provenance.model(), repair);
      var shown = AppForgeGeneralDialog.reviewPlan(activity, new AppForgeGeneralJob(activity), new AppForgeGeneralJob.Plan(analysis, detail));
      assertTrue(text(shown.getWindow().getDecorView()).contains(repair.previousTask().toString()));
      assertTrue(shown.getButton(DialogInterface.BUTTON_POSITIVE).isEnabled());
      assertFalse(RuntimeTasks.isBusy());
      assertTrue(new AppForgeHarnessJob(activity).listHistory().isEmpty());
      assertFalse(HarnessController.get(activity).isWebRunning());
      shown.dismiss();
    }
  }
  @Test public void modelReviewDisclosesTheSharedBudgetButDoesNotSendUntilExplicitClick() throws Exception {
    try (var controller = Robolectric.buildActivity(AppForgeWorkbenchActivity.class).setup()) {
      var activity = controller.get(); String sha = "a".repeat(64);
      var analysis = new AppForgeGeneralJob.Analysis(UUID.randomUUID(), UUID.randomUUID(), sha, sha, 2, null, true, null);
      var calls = new AtomicInteger();
      var shown = AppForgeGeneralDialog.payloadDialog(activity, analysis, "{\"request\":\"owned fixture\"}", () -> {}, calls::incrementAndGet);
      String body = text(shown.getWindow().getDecorView());
      assertTrue(body.contains("2") && (body.contains("固定编译失败码") || body.contains("fixed compilation error code")));
      assertEquals(0, calls.get());
      shown.getButton(DialogInterface.BUTTON_POSITIVE).performClick();
      org.robolectric.shadows.ShadowLooper.idleMainLooper();
      assertEquals(1, calls.get());
    }
  }
  private static String text(View root) {
    var result = new StringBuilder();
    if (root instanceof TextView label) result.append(label.getText()).append('\n');
    if (root instanceof ViewGroup group) for (int i = 0; i < group.getChildCount(); i++) result.append(text(group.getChildAt(i)));
    return result.toString();
  }
}
