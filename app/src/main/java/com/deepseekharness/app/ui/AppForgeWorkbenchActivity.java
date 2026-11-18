package com.deepseekharness.app.ui;

import android.content.Intent;
import android.graphics.Typeface;
import android.os.Bundle;
import android.view.Gravity;
import android.widget.Button;
import android.widget.LinearLayout;
import android.widget.ScrollView;
import android.widget.TextView;
import androidx.annotation.RequiresApi;
import androidx.appcompat.app.AppCompatActivity;
import com.deepseekharness.app.R;
import com.deepseekharness.app.core.AppForgeAccess;
import com.deepseekharness.app.util.UiText;
import java.util.EnumMap;

/** AppForge 的原生导航，具体操作沿用各自的权限检查。 */
@RequiresApi(30)
public class AppForgeWorkbenchActivity extends AppCompatActivity {
  private static final String SELECTED_TAB = "appforge.workbench.tab";
  private enum Tab { APPS, TASKS, SKILLS, PROFILE }

  private final EnumMap<Tab, Button> tabs = new EnumMap<>(Tab.class);
  private Tab selected = Tab.APPS;
  private LinearLayout body;
  private ScrollView scroll;

  static void open(AppCompatActivity activity) {
    activity.startActivity(new Intent(activity, AppForgeWorkbenchActivity.class));
  }

  @Override protected void onCreate(Bundle state) {
    super.onCreate(state);
    if (!AppForgeAccess.enabled() || android.os.Build.VERSION.SDK_INT < 30) {
      finish();
      return;
    }
    if (state != null) selected = Tab.valueOf(state.getString(SELECTED_TAB, Tab.APPS.name()));

    var root = new LinearLayout(this);
    root.setOrientation(LinearLayout.VERTICAL);
    root.setBackgroundColor(getColor(R.color.surface));
    scroll = new ScrollView(this);
    scroll.setFillViewport(true);
    root.addView(scroll, new LinearLayout.LayoutParams(-1, 0, 1));
    body = new LinearLayout(this);
    body.setOrientation(LinearLayout.VERTICAL);
    int padding = dp(20);
    body.setPadding(padding, padding, padding, padding);
    scroll.addView(body);

    var navigation = new LinearLayout(this);
    navigation.setBaselineAligned(false);
    navigation.setGravity(Gravity.BOTTOM);
    root.addView(navigation, new LinearLayout.LayoutParams(-1, -2));
    for (Tab tab : Tab.values()) {
      var button = new Button(this);
      button.setText(label(tab));
      button.setAllCaps(false);
      button.setMinWidth(0);
      button.setMinimumWidth(0);
      button.setMinimumHeight(dp(48));
      button.setPadding(dp(4), dp(6), dp(4), dp(6));
      button.setOnClickListener(v -> {
        selected = tab;
        render();
      });
      navigation.addView(button, new LinearLayout.LayoutParams(0, -2, 1));
      tabs.put(tab, button);
    }
    setContentView(root);
  }

  @Override protected void onResume() {
    super.onResume();
    if (body == null) return;
    if (AppForgeAccess.mode() == AppForgeAccess.Mode.RESTRICTED && AppForgeAccess.needsRetirement(this)) {
      finish();
      return;
    }
    render();
  }

  @Override protected void onSaveInstanceState(Bundle state) {
    super.onSaveInstanceState(state);
    state.putString(SELECTED_TAB, selected.name());
  }

  private void render() {
    tabs.forEach((tab, button) -> button.setSelected(tab == selected));
    body.removeAllViews();
    scroll.scrollTo(0, 0);
    var title = text(label(selected));
    title.setTypeface(null, Typeface.BOLD);
    title.setTextSize(24);
    switch (selected) {
      case APPS -> apps();
      case TASKS -> tasks();
      case SKILLS -> skills();
      case PROFILE -> profile();
    }
  }

  private void apps() {
    var installed = button(t("已安装应用", "Installed apps"));
    installed.setOnClickListener(v -> AppForgeInstalledApkDialog.open(this, installed));
    var modify = button(t("Harness APK 改造", "Harness APK modification"));
    var label = button(t("修改自有夹具名称", "Rename the owned fixture"));
    var plan = button(t("用 DeepSeek 生成 APK 计划", "Plan APK changes with DeepSeek"));
    var local = button(t("导入本地 APK", "Import local APK"));
    boolean managed = AppForgeAccess.allowsManagedApkTasks(this);
    modify.setEnabled(managed);
    label.setEnabled(managed);
    plan.setEnabled(managed);
    local.setEnabled(managed);
    modify.setOnClickListener(v -> {
      if (AppForgeAccess.allowsManagedApkTasks(this))
        AppForgeInstalledApkDialog.select(this, modify, (inventory, entry) ->
            AppForgeHarnessDialog.open(this, inventory, entry));
    });
    label.setOnClickListener(v -> {
      if (AppForgeAccess.allowsManagedApkTasks(this))
        AppForgeInstalledApkDialog.select(this, label, (inventory, entry) ->
            AppForgeHarnessDialog.renameFixture(this, inventory, entry));
    });
    plan.setOnClickListener(v -> {
      if (AppForgeAccess.allowsManagedApkTasks(this))
        AppForgeInstalledApkDialog.select(this, plan, (inventory, entry) ->
            AppForgeHarnessDialog.requestModelPlan(this, inventory, entry));
    });
    local.setOnClickListener(v -> {
      if (AppForgeAccess.allowsManagedApkTasks(this)) AppForgeHarnessImportActivity.open(this);
    });
    text(t("固定工具可在受限模式分析和构建；修改计划仍须批准，安装仍由系统确认。",
        "Managed tools analyze and build in restricted mode. Plans require approval; Android confirms installation."));
    button(t("准备 APK 工具环境", "Prepare APK tool environment"))
        .setOnClickListener(v -> AppForgeEnvironmentSetup.open(this));
  }

  private void tasks() {
    button(t("Harness 任务记录", "Harness task history"))
        .setOnClickListener(v -> AppForgeHarnessDialog.history(this));
    button(t("已签名任务草稿", "Signed task drafts"))
        .setOnClickListener(v -> AppForgeDraftActivity.open(this, null));
    button(t("ClawHub 发布记录", "ClawHub publication history"))
        .setOnClickListener(v -> AppForgePublishDialog.history(this));
  }

  private void skills() {
    var library = button(t("本地 Skills 与获取来源", "Local skills and sources"));
    library.setEnabled(AppForgeAccess.allowsWorkbench());
    library.setOnClickListener(v -> {
      if (AppForgeAccess.allowsWorkbench()) startActivity(new Intent(this, SkillsActivity.class));
    });
    if (!AppForgeAccess.allowsWorkbench())
      text(t("开启完全访问后可以导入、获取和管理 Skills。",
          "Enable full access to import, discover, and manage skills."));
  }

  private void profile() {
    text(switch (AppForgeAccess.mode()) {
      case RESTRICTED -> t("当前访问模式：受限", "Access mode: Restricted");
      case SUPERVISED -> t("当前访问模式：监督", "Access mode: Supervised");
      case FULL -> t("当前访问模式：完全访问", "Access mode: Full access");
    });
    text(getPackageManager().canRequestPackageInstalls()
        ? t("安装来源：系统已允许请求安装", "Installer source: Android permits installation requests")
        : t("安装来源：系统未授权", "Installer source: Android permission missing"));
    button(t("DeepSeek 模型凭据", "DeepSeek model credential"))
        .setOnClickListener(v -> AppForgeModelKeyDialog.open(this));
    button(t("应用权限设置", "App permission settings"))
        .setOnClickListener(v -> AppForgeInstalledApkDialog.openPermissionSettings(this));
    button(t("安装来源设置", "Installer source settings"))
        .setOnClickListener(v -> AppForgeInstallFlow.openSourceSettings(this));
    var signing = button(t("本地签名身份", "Local signing identity"));
    signing.setEnabled(AppForgeAccess.allowsWorkbench());
    signing.setOnClickListener(v -> {
      if (AppForgeAccess.allowsWorkbench()) AppForgeSigningIdentityActivity.open(this);
    });
    button(t("AppForge 操作日志", "AppForge operation log"))
        .setOnClickListener(v -> AppForgeTaskLogActivity.openOperations(this));
  }

  private String label(Tab tab) {
    return switch (tab) {
      case APPS -> t("应用", "Apps");
      case TASKS -> t("任务", "Tasks");
      case SKILLS -> "Skills";
      case PROFILE -> t("我的", "Profile");
    };
  }

  private TextView text(String value) {
    var view = new TextView(this);
    view.setText(value);
    view.setTextColor(getColor(R.color.text));
    view.setTextSize(16);
    view.setPadding(0, dp(8), 0, dp(8));
    body.addView(view);
    return view;
  }

  private Button button(String label) {
    var view = new Button(this);
    view.setText(label);
    view.setAllCaps(false);
    body.addView(view);
    return view;
  }

  private int dp(int value) {
    return Math.round(value * getResources().getDisplayMetrics().density);
  }

  private static String t(String chinese, String english) {
    return UiText.choose(chinese, english);
  }
}
