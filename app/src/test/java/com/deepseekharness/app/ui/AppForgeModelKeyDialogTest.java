package com.deepseekharness.app.ui;

import static org.junit.Assert.*;

import android.app.Application;
import android.content.DialogInterface;
import android.os.Looper;
import android.text.InputType;
import android.view.View;
import android.view.ViewGroup;
import android.view.WindowManager;
import android.view.inputmethod.EditorInfo;
import android.widget.EditText;
import android.widget.TextView;
import androidx.appcompat.app.AlertDialog;
import com.deepseekharness.app.core.AppForgeAccess;
import com.deepseekharness.app.R;
import com.deepseekharness.app.util.CredentialRead;
import java.util.ArrayList;
import java.util.List;
import java.util.function.BooleanSupplier;
import org.junit.After;
import org.junit.Before;
import org.junit.Test;
import org.junit.runner.RunWith;
import org.robolectric.Robolectric;
import org.robolectric.RobolectricTestRunner;
import org.robolectric.android.controller.ActivityController;
import org.robolectric.annotation.Config;
import org.robolectric.shadow.api.Shadow;
import org.robolectric.shadows.ShadowDialog;
import org.robolectric.shadows.ShadowLooper;

@RunWith(RobolectricTestRunner.class)
@Config(sdk = 35, application = Application.class)
public class AppForgeModelKeyDialogTest {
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

  @Test public void existingSecretIsNeverPrefilledOrSavedInViewState() throws Exception {
    var store = new Store(CredentialRead.available("synthetic-existing-secret"));
    var dialog = open(store);
    var input = input(dialog.getWindow().getDecorView());
    assertEquals("", input.getText().toString());
    assertEquals(InputType.TYPE_TEXT_VARIATION_PASSWORD,
        input.getInputType() & InputType.TYPE_MASK_VARIATION);
    assertEquals(View.IMPORTANT_FOR_AUTOFILL_NO, input.getImportantForAutofill());
    assertFalse(input.isSaveEnabled());
    assertNotEquals(0, input.getImeOptions() & EditorInfo.IME_FLAG_NO_PERSONALIZED_LEARNING);
    assertNotEquals(0, dialog.getWindow().getAttributes().flags & WindowManager.LayoutParams.FLAG_SECURE);
    assertFalse(text(dialog.getWindow().getDecorView()).contains("synthetic-existing-secret"));
    input.setText("synthetic-replacement");
    dialog.getButton(DialogInterface.BUTTON_NEGATIVE).performClick();
    ShadowLooper.idleMainLooper();
    assertEquals("", input.getText().toString());
    assertTrue(store.writes.isEmpty());
    assertEquals(AppForgeAccess.Mode.RESTRICTED, AppForgeAccess.mode());
  }

  @Test public void blankAndInvalidInputPreservePreviousRecord() throws Exception {
    var store = new Store(CredentialRead.available("synthetic-existing-secret"));
    var dialog = open(store);
    var input = input(dialog.getWindow().getDecorView());
    // API 35 单行编辑器默认截断长文本；移除平台过滤器以验证保存前的上限守卫。
    input.setFilters(new android.text.InputFilter[0]);
    for (String value : List.of("", " \t", "synthetic key", "a".repeat(16385))) {
      input.setText(value);
      dialog.findViewById(R.id.appforge_model_key_save).performClick();
      ShadowLooper.idleMainLooper();
      assertTrue("Rejected input must keep the editor open: length=" + value.length(), dialog.isShowing());
      assertNotNull(input.getError());
      assertTrue(store.writes.isEmpty());
    }
    dialog.dismiss();
  }

  @Test public void explicitSaveWritesOnceWithoutEnablingExecution() throws Exception {
    var store = new Store(CredentialRead.missing());
    var dialog = open(store);
    var input = input(dialog.getWindow().getDecorView());
    input.setText(" synthetic-new-key ");
    dialog.findViewById(R.id.appforge_model_key_save).performClick();
    await(() -> ShadowDialog.getLatestDialog() != dialog);
    assertEquals(List.of("synthetic-new-key"), store.writes);
    assertEquals("", input.getText().toString());
    assertEquals(AppForgeAccess.Mode.RESTRICTED, AppForgeAccess.mode());
    assertFalse(text(ShadowDialog.getLatestDialog().getWindow().getDecorView()).contains("synthetic-new-key"));
  }

  @Test public void unreadableRecordNeedsSeparateClearConfirmation() throws Exception {
    var store = new Store(CredentialRead.failed(CredentialRead.Reason.KEY_INVALIDATED));
    var dialog = open(store);
    assertTrue(store.writes.isEmpty());
    dialog.findViewById(R.id.appforge_model_key_clear).performClick();
    ShadowLooper.idleMainLooper();
    var confirm = (AlertDialog) ShadowDialog.getLatestDialog();
    assertNotSame(dialog, confirm);
    confirm.getButton(DialogInterface.BUTTON_NEGATIVE).performClick();
    ShadowLooper.idleMainLooper();
    assertTrue(store.writes.isEmpty());
    dialog = open(store);
    dialog.findViewById(R.id.appforge_model_key_clear).performClick();
    ShadowLooper.idleMainLooper();
    confirm = (AlertDialog) ShadowDialog.getLatestDialog();
    confirm.getButton(DialogInterface.BUTTON_POSITIVE).performClick();
    final var completed = confirm;
    await(() -> ShadowDialog.getLatestDialog() != completed);
    assertEquals(List.of(""), store.writes);
    assertEquals(AppForgeAccess.Mode.RESTRICTED, AppForgeAccess.mode());
  }

  @Test public void storeFailureReportsErrorWithoutRetryOrClear() throws Exception {
    var store = new Store(CredentialRead.available("synthetic-existing-secret"));
    store.succeeds = false;
    var dialog = open(store);
    input(dialog.getWindow().getDecorView()).setText("synthetic-new-key");
    dialog.findViewById(R.id.appforge_model_key_save).performClick();
    await(() -> ShadowDialog.getLatestDialog() != dialog);
    var result = text(ShadowDialog.getLatestDialog().getWindow().getDecorView());
    assertTrue(result.contains("APPFORGE_MODEL_CREDENTIAL_SAVE_FAILED"));
    assertFalse(result.contains("synthetic-new-key"));
    assertEquals(List.of("synthetic-new-key"), store.writes);
  }

  @Test public void completionAfterActivityDestroyedDoesNotOpenDialog() throws Exception {
    var entered = new java.util.concurrent.CountDownLatch(1);
    var release = new java.util.concurrent.CountDownLatch(1);
    var completed = new java.util.concurrent.CountDownLatch(1);
    var before = ShadowDialog.getLatestDialog();
    AppForgeModelKeyDialog.open(activity, new AppForgeModelKeyDialog.Store() {
      public CredentialRead read() {
        entered.countDown();
        try { release.await(); } catch (InterruptedException e) { throw new AssertionError(e); }
        completed.countDown();
        return CredentialRead.missing();
      }
      public boolean save(String value) { throw new AssertionError("unexpected write"); }
    });
    assertTrue(entered.await(5, java.util.concurrent.TimeUnit.SECONDS));
    controller.pause().stop().destroy();
    controller = null;
    release.countDown();
    assertTrue(completed.await(5, java.util.concurrent.TimeUnit.SECONDS));
    ShadowLooper.idleMainLooper();
    assertSame(before, ShadowDialog.getLatestDialog());
  }

  private AlertDialog open(Store store) throws Exception {
    var previous = ShadowDialog.getLatestDialog();
    AppForgeModelKeyDialog.open(activity, store);
    await(() -> ShadowDialog.getLatestDialog() != previous && ShadowDialog.getLatestDialog().isShowing());
    return (AlertDialog) ShadowDialog.getLatestDialog();
  }

  private static void await(BooleanSupplier ready) throws Exception {
    long deadline = System.nanoTime() + 5_000_000_000L;
    while (!ready.getAsBoolean() && System.nanoTime() < deadline) {
      ShadowLooper main = Shadow.extract(Looper.getMainLooper());
      main.idle();
      Thread.sleep(10);
    }
    assertTrue("UI completion timed out", ready.getAsBoolean());
    ShadowLooper.idleMainLooper();
  }

  private static EditText input(View view) {
    if (view instanceof EditText) return (EditText) view;
    if (view instanceof ViewGroup group)
      for (int i = 0; i < group.getChildCount(); i++) {
        var found = input(group.getChildAt(i));
        if (found != null) return found;
      }
    return null;
  }

  private static String text(View view) {
    String value = view instanceof TextView ? ((TextView) view).getText().toString() : "";
    if (view instanceof ViewGroup group)
      for (int i = 0; i < group.getChildCount(); i++) value += "\n" + text(group.getChildAt(i));
    return value;
  }

  private static final class Store implements AppForgeModelKeyDialog.Store {
    CredentialRead status;
    final List<String> writes = new ArrayList<>();
    boolean succeeds = true;
    Store(CredentialRead status) { this.status = status; }
    public CredentialRead read() { return status; }
    public boolean save(String value) {
      writes.add(value);
      if (succeeds) status = value.isEmpty() ? CredentialRead.missing() : CredentialRead.available(value);
      return succeeds;
    }
  }
}
