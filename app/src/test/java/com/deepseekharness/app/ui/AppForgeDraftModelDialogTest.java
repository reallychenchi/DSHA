package com.deepseekharness.app.ui;

import static org.junit.Assert.*;

import android.content.DialogInterface;
import android.view.View;
import android.view.ViewGroup;
import android.widget.TextView;
import androidx.appcompat.app.AlertDialog;
import com.deepseekharness.app.R;
import com.deepseekharness.app.appforge.AppForgeHarnessJob;
import com.deepseekharness.app.appforge.AppForgeSkillComposer;
import com.deepseekharness.app.appforge.AppForgeSkillSynthesis;
import com.deepseekharness.app.core.AppForgeAccess;
import java.io.IOException;
import java.util.UUID;
import java.util.concurrent.atomic.AtomicInteger;
import org.junit.After;
import org.junit.Before;
import org.junit.Test;
import org.junit.runner.RunWith;
import org.robolectric.Robolectric;
import org.robolectric.RobolectricTestRunner;
import org.robolectric.android.controller.ActivityController;
import org.robolectric.annotation.Config;
import org.robolectric.shadows.ShadowDialog;
import org.robolectric.shadows.ShadowLooper;

@RunWith(RobolectricTestRunner.class)
@Config(sdk = 35, application = AppForgeDraftModelDialogTest.App.class)
public class AppForgeDraftModelDialogTest {
  public static class App extends com.deepseekharness.app.DshaApp {
    @Override public void onCreate() { com.deepseekharness.app.core.RuntimeTasks.initialize(this); }
  }
  private ActivityController<AppForgeWorkbenchActivity> controller;
  private AppForgeWorkbenchActivity activity;

  @Before public void setup() {
    org.junit.Assume.assumeTrue(AppForgeAccess.enabled());
    controller = Robolectric.buildActivity(AppForgeWorkbenchActivity.class).setup();
    activity = controller.get();
    assertEquals(AppForgeAccess.Mode.RESTRICTED, AppForgeAccess.mode());
  }

  @After public void finish() {
    if (controller != null) controller.pause().stop().destroy();
  }

  static AppForgeSkillComposer.ModelSeed seed() {
    var edits = new AppForgeSkillComposer.Edits("Existing private notes", "Old title");
    var draft = new AppForgeSkillComposer.Draft("---\nname: owned-fixture\ndescription: Owned test\n---\n",
        "{\"title\":\"Owned\"}", null, edits, AppForgeHarnessJob.Change.AD);
    return new AppForgeSkillComposer.ModelSeed(UUID.randomUUID(), draft,
        "{\"sourcePackage\":\"cn.appforge.sprint1.adfixture\",\"validation\":\"untested\"}", "a".repeat(64));
  }

  @Test public void requestScopeRequiresExplicitSendAndNeverIncludesExistingNotesOrTaskId() {
    var seed = seed();
    var send = new AtomicInteger();
    var cancel = new AtomicInteger();
    var dialog = AppForgeDraftModelDialog.scope(activity, seed, send::incrementAndGet, cancel::incrementAndGet);
    String shown = text(dialog.getWindow().getDecorView());
    assertTrue(shown.contains(seed.factsJson()));
    assertFalse(shown.contains(seed.task().toString()));
    assertFalse(shown.contains("Existing private notes"));
    dialog.getButton(DialogInterface.BUTTON_NEGATIVE).performClick();
    ShadowLooper.idleMainLooper();
    assertEquals(0, send.get());
    assertEquals(1, cancel.get());
    dialog = AppForgeDraftModelDialog.scope(activity, seed, send::incrementAndGet, cancel::incrementAndGet);
    dialog.findViewById(R.id.appforge_draft_model_send).performClick();
    ShadowLooper.idleMainLooper();
    assertEquals(1, send.get());
  }

  @Test public void candidateAllowsFullFileReviewAndCancelDoesNotSave() {
    var seed = seed();
    String notes = "Compare the article and keep the original app.";
    var candidate = new AppForgeSkillComposer.Draft(seed.draft().skill(), seed.draft().recipe(), null,
        new AppForgeSkillComposer.Edits(notes, "AI title", seed.factsSha()), AppForgeHarnessJob.Change.AD);
    var proposal = new AppForgeSkillSynthesis.Proposal(seed, candidate, notes, "AI title");
    var save = new AtomicInteger();
    var dialog = AppForgeDraftModelDialog.proposal(activity, proposal, save::incrementAndGet, () -> {});
    find(dialog.getWindow().getDecorView(), "SKILL.md").performClick();
    ShadowLooper.idleMainLooper();
    var file = (AlertDialog) ShadowDialog.getLatestDialog();
    assertTrue(text(file.getWindow().getDecorView()).contains(notes));
    file.getButton(DialogInterface.BUTTON_POSITIVE).performClick();
    dialog.getButton(DialogInterface.BUTTON_NEGATIVE).performClick();
    ShadowLooper.idleMainLooper();
    assertEquals(0, save.get());
    assertEquals("Existing private notes", seed.draft().edits().notes());
    dialog = AppForgeDraftModelDialog.proposal(activity, proposal, save::incrementAndGet, () -> {});
    dialog.findViewById(R.id.appforge_draft_model_save).performClick();
    ShadowLooper.idleMainLooper();
    assertEquals(1, save.get());
  }

  @Test public void restrictedRequestRequiresTheManagedEnvironmentAndCancellationStopsBeforeCredentialRead() throws Exception {
    activity.getApplicationInfo().nativeLibraryDir = new java.io.File(activity.getCacheDir(), "native").getAbsolutePath();
    var request = new AppForgeSkillSynthesis(activity, seed());
    assertEquals("APPFORGE_HARNESS_ENVIRONMENT_REQUIRED",
        assertThrows(IOException.class, request::generate).getMessage());
    assertFalse(AppForgeAccess.allowsWorkbench());
    var cancelled = new AppForgeSkillSynthesis(activity, seed());
    cancelled.cancel();
    assertEquals("APPFORGE_DRAFT_MODEL_CANCELLED", assertThrows(IOException.class, cancelled::generate).getMessage());
  }

  private static View find(View root, String label) {
    if (root instanceof TextView text && label.equals(text.getText().toString())) return root;
    if (root instanceof ViewGroup group)
      for (int i = 0; i < group.getChildCount(); i++) {
        View result = find(group.getChildAt(i), label);
        if (result != null) return result;
      }
    return null;
  }

  private static String text(View root) {
    var result = new StringBuilder();
    if (root instanceof TextView text) result.append(text.getText()).append('\n');
    if (root instanceof ViewGroup group)
      for (int i = 0; i < group.getChildCount(); i++) result.append(text(group.getChildAt(i)));
    return result.toString();
  }
}
