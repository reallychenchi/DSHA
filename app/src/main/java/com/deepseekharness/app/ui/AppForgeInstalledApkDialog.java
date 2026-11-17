package com.deepseekharness.app.ui;

import android.content.Intent;
import android.net.Uri;
import android.provider.Settings;
import android.text.Editable;
import android.text.InputType;
import android.text.TextWatcher;
import android.view.Gravity;
import android.view.ViewGroup;
import android.view.WindowManager;
import android.view.inputmethod.EditorInfo;
import android.view.inputmethod.InputMethodManager;
import android.widget.ArrayAdapter;
import android.widget.Button;
import android.widget.EditText;
import android.widget.FrameLayout;
import android.widget.LinearLayout;
import android.widget.ListView;
import android.widget.TextView;
import androidx.annotation.RequiresApi;
import androidx.appcompat.app.AppCompatActivity;
import com.deepseekharness.app.appforge.AppForgeApkStore;
import com.deepseekharness.app.appforge.AppForgeAppInventory;
import com.deepseekharness.app.core.DiagnosticLog;
import com.deepseekharness.app.util.UiText;
import java.io.IOException;
import java.util.List;
import java.util.Locale;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.CompletionException;
import java.util.function.BiConsumer;
import java.util.function.Consumer;

/** 从系统可见应用中选择 APK，并由用户发起私有只读提取。 */
@RequiresApi(30)
final class AppForgeInstalledApkDialog {
  private AppForgeInstalledApkDialog() {}

  static void open(AppCompatActivity activity, Button entryButton) {
    select(activity, entryButton, true, (inventory, selected) ->
        confirm(activity, entryButton, inventory, selected));
  }

  static void select(AppCompatActivity activity, Button entryButton,
      BiConsumer<AppForgeAppInventory, AppForgeAppInventory.Entry> onSelected) {
    select(activity, entryButton, false, onSelected);
  }

  private static void select(AppCompatActivity activity, Button entryButton, boolean allowSplitSnapshot,
      BiConsumer<AppForgeAppInventory, AppForgeAppInventory.Entry> onSelected) {
    var inventory = new AppForgeAppInventory(activity.getApplicationContext());
    entryButton.setEnabled(false);
    CompletableFuture.supplyAsync(inventory::list).whenComplete((entries, failure) ->
        activity.runOnUiThread(() -> {
          if (!visible(activity)) return;
          entryButton.setEnabled(true);
          if (failure != null) {
            showFailure(activity, failure);
            return;
          }
          if (entries.isEmpty()) {
            noVisibleApps(activity);
            return;
          }
          showPicker(activity, entries, selected -> {
            if (selected.splitCount() != 0 && !allowSplitSnapshot) {
              message(activity, selected.label(), UiText.choose(
                  "此应用包含拆分 APK，当前单 APK 流程不处理这类应用。",
                  "This app contains split APKs. The single APK flow does not support it."));
              return;
            }
            onSelected.accept(inventory, selected);
          });
        }));
  }

  private record AppRow(AppForgeAppInventory.Entry entry) {
    @Override public String toString() {
      return entry.label() + "\n" + entry.packageName() + " · " + entry.versionCode() + " · "
          + (entry.splitCount() == 0 ? "APK" : "Split (" + entry.splitCount() + ")");
    }

    boolean matches(String term) {
      return entry.label().toLowerCase(Locale.ROOT).contains(term)
          || entry.packageName().toLowerCase(Locale.ROOT).contains(term);
    }
  }

  private static void showPicker(AppCompatActivity activity, List<AppForgeAppInventory.Entry> entries,
      Consumer<AppForgeAppInventory.Entry> onSelected) {
    var builder = new DshaDialogBuilder(activity);
    var context = builder.getContext();
    boolean compact = context.getResources().getConfiguration().screenHeightDp < 600;
    var body = new LinearLayout(context);
    body.setOrientation(LinearLayout.VERTICAL);
    body.setAccessibilityPaneTitle(UiText.choose("选择已安装应用", "Select installed app"));
    int padding = Math.round(20 * context.getResources().getDisplayMetrics().density);
    body.setPadding(padding, 0, padding, 0);
    var controls = new LinearLayout(context);
    controls.setGravity(Gravity.CENTER_VERTICAL);
    var search = new EditText(context);
    search.setSingleLine(true);
    search.setInputType(InputType.TYPE_CLASS_TEXT | InputType.TYPE_TEXT_FLAG_NO_SUGGESTIONS);
    search.setImeOptions(EditorInfo.IME_ACTION_SEARCH);
    search.setOnEditorActionListener((view, action, event) -> {
      if (action != EditorInfo.IME_ACTION_SEARCH) return false;
      context.getSystemService(InputMethodManager.class)
          .hideSoftInputFromWindow(view.getWindowToken(), 0);
      return true;
    });
    search.setHint(UiText.choose("搜索应用名或包名", "App name or package"));
    controls.addView(search, new LinearLayout.LayoutParams(0, -2, 1));
    var cancel = new Button(context, null, android.R.attr.borderlessButtonStyle);
    cancel.setText(android.R.string.cancel);
    controls.addView(cancel);
    body.addView(controls, new LinearLayout.LayoutParams(-1, -2));

    var rows = entries.stream().map(AppRow::new).collect(java.util.stream.Collectors.toList());
    var adapter = new ArrayAdapter<AppRow>(context, android.R.layout.simple_list_item_1);
    adapter.addAll(rows);
    var list = new ListView(context);
    list.setAdapter(adapter);
    var empty = new TextView(context);
    empty.setGravity(Gravity.CENTER);
    empty.setText(UiText.choose("没有匹配的应用", "No matching apps"));
    var results = new FrameLayout(context);
    results.addView(list, new FrameLayout.LayoutParams(-1, -1));
    results.addView(empty, new FrameLayout.LayoutParams(-1, -1));
    list.setEmptyView(empty);
    int listHeight = Math.round(280 * context.getResources().getDisplayMetrics().density);
    body.addView(results, new LinearLayout.LayoutParams(-1, compact ? 0 : listHeight, 1));

    search.addTextChangedListener(new TextWatcher() {
      @Override public void beforeTextChanged(CharSequence s, int start, int count, int after) {}
      @Override public void onTextChanged(CharSequence s, int start, int before, int count) {
        String term = s.toString().trim().toLowerCase(Locale.ROOT);
        adapter.setNotifyOnChange(false);
        adapter.clear();
        adapter.addAll(rows.stream().filter(row -> row.matches(term))
            .collect(java.util.stream.Collectors.toList()));
        adapter.notifyDataSetChanged();
        list.setSelection(0);
      }
      @Override public void afterTextChanged(Editable value) {}
    });
    var dialog = (compact ? builder : builder.setView(body)).create();
    cancel.setOnClickListener(view -> dialog.cancel());
    list.setOnItemClickListener((parent, view, position, id) -> {
      var row = adapter.getItem(position);
      dialog.dismiss();
      onSelected.accept(row.entry());
    });
    var window = dialog.getWindow();
    if (window != null)
      window.setSoftInputMode(WindowManager.LayoutParams.SOFT_INPUT_STATE_ALWAYS_HIDDEN
          | WindowManager.LayoutParams.SOFT_INPUT_ADJUST_RESIZE);
    dialog.show();
    if (compact && window != null) {
      // 短屏键盘打开后直接把可用窗口交给列表，避免弹窗面板二次压缩内容。
      dialog.setContentView(body);
      window.clearFlags(WindowManager.LayoutParams.FLAG_ALT_FOCUSABLE_IM);
      window.setLayout(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT);
    }
  }

  private static void noVisibleApps(AppCompatActivity activity) {
    new DshaDialogBuilder(activity)
        .setTitle(UiText.choose("没有可见的其他应用", "No other apps are visible"))
        .setMessage(UiText.choose(
            "如果系统限制读取应用列表，可在本应用的权限设置中允许后重试。",
            "If your system limits access to the app list, allow it in this app’s settings and try again."))
        .setPositiveButton(UiText.choose("应用权限设置", "App permission settings"),
            (dialog, which) -> openPermissionSettings(activity))
        .setNegativeButton(android.R.string.cancel, null)
        .show();
  }

  static void openPermissionSettings(AppCompatActivity activity) {
    try {
      activity.startActivity(new Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS,
          Uri.fromParts("package", activity.getPackageName(), null)));
    } catch (android.content.ActivityNotFoundException | SecurityException failure) {
      DiagnosticLog.record(activity, "APPFORGE_APP_SETTINGS_FAILED", failure.getClass().getSimpleName());
      message(activity, UiText.choose("无法打开应用权限设置", "Could not open app permission settings"),
          "APPFORGE_APP_SETTINGS_FAILED");
    }
  }

  private static void confirm(AppCompatActivity activity, Button entryButton,
      AppForgeAppInventory inventory, AppForgeAppInventory.Entry selected) {
    if (selected.splitCount() != 0) {
      new DshaDialogBuilder(activity)
          .setTitle(selected.label())
          .setMessage(selected.packageName() + "\nSplit (" + selected.splitCount() + ")\n"
              + UiText.choose("此处可将基础 APK 和拆分文件只读保存到应用私有目录。Harness 改造需要独立 APK。若要安装已配好的集合，请使用「导入本地 APK」中的集合安装入口。",
                  "Save a read-only copy of the base and split APKs to the private task directory. Harness modification requires a standalone APK. To install a prepared set, use the set installer under “Import local APK”."))
          .setNegativeButton(android.R.string.cancel, null)
          .setPositiveButton(UiText.choose("只读提取", "Extract read-only"),
              (dialog, which) -> extract(activity, entryButton, inventory, selected))
          .show();
      return;
    }
    new DshaDialogBuilder(activity)
        .setTitle(UiText.choose("提取原始 APK？", "Extract original APK?"))
        .setMessage(selected.label() + "\n" + selected.packageName() + "\n"
            + UiText.choose("只读副本会保存到本应用的私有任务目录。", "A read-only copy will be stored in the private task directory."))
        .setNegativeButton(android.R.string.cancel, null)
        .setNeutralButton(UiText.choose("发现适用 Skill", "Find compatible skills"),
            (dialog, which) -> AppForgeHarnessDialog.discover(activity, inventory, selected))
        .setPositiveButton(UiText.choose("提取", "Extract"),
            (dialog, which) -> extract(activity, entryButton, inventory, selected))
        .show();
  }

  private static void extract(AppCompatActivity activity, Button entryButton,
      AppForgeAppInventory inventory, AppForgeAppInventory.Entry selected) {
    entryButton.setEnabled(false);
    var context = activity.getApplicationContext();
    CompletableFuture.supplyAsync(() -> {
      try {
        var store = new AppForgeApkStore(context);
        return selected.splitCount() == 0 ? store.extract(inventory, selected)
            : store.snapshotSplit(inventory, selected);
      } catch (IOException failure) {
        throw new CompletionException(failure);
      }
    }).whenComplete((receipt, failure) -> activity.runOnUiThread(() -> {
      if (!visible(activity)) return;
      entryButton.setEnabled(true);
      if (failure != null) {
        showFailure(activity, failure);
        return;
      }
      showSnapshotReceipt(activity, receipt);
    }));
  }

  private static void showSnapshotReceipt(AppCompatActivity activity, AppForgeApkStore.Receipt receipt) {
    boolean split = !receipt.splits().isEmpty();
    String hashLabel = split ? UiText.choose("基础 APK SHA-256 ", "Base APK SHA-256 ") : "SHA-256 ";
    var detail = new StringBuilder(receipt.packageName()).append("\nEXTRACTED\n").append(receipt.taskId())
        .append("\n").append(hashLabel).append(receipt.sha256())
        .append("\n").append(receipt.bytes()).append(" B");
    String title = UiText.choose("原始 APK 已提取", "Original APK extracted");
    if (!split) {
      message(activity, title, detail.toString());
      return;
    }
    detail.append("\n\nSplit (").append(receipt.splits().size()).append(")");
    for (var member : receipt.splits()) {
      detail.append("\n\n").append(member.name()).append(" · ").append(member.bytes()).append(" B")
          .append("\nSHA-256 ").append(member.sha256());
    }
    var dialog = new DshaDialogBuilder(activity).setTitle(title).setMessage(detail.toString())
        .setPositiveButton(android.R.string.ok, null).show();
    TextView body = dialog.findViewById(android.R.id.message);
    if (body != null) body.setTextIsSelectable(true);
  }

  private static boolean visible(AppCompatActivity activity) {
    return !activity.isFinishing() && !activity.isDestroyed();
  }

  private static void showFailure(AppCompatActivity activity, Throwable failure) {
    Throwable cause = failure instanceof CompletionException && failure.getCause() != null
        ? failure.getCause() : failure;
    String error = cause.getMessage();
    String code = error != null && error.matches("APPFORGE_[A-Z_]+") ? error : "APPFORGE_EXTRACTION_IO_FAILED";
    DiagnosticLog.record(activity, code, cause.getClass().getSimpleName());
    String detail = AppForgeApkStore.STORAGE_INSUFFICIENT.equals(code)
        ? UiText.choose("设备剩余空间不足，无法保存原始 APK 副本。释放空间后可重试。",
            "There is not enough free space to save the original APK copy. Free up space and try again.") + "\n" + code
        : code;
    message(activity, UiText.choose("无法提取 APK", "Could not extract APK"), detail);
  }

  private static void message(AppCompatActivity activity, String title, String text) {
    new DshaDialogBuilder(activity).setTitle(title).setMessage(text)
        .setPositiveButton(android.R.string.ok, null).show();
  }
}
