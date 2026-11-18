package com.deepseekharness.app.ui;

import android.content.Intent;
import android.os.Bundle;
import android.widget.Button;
import androidx.activity.result.contract.ActivityResultContracts;
import androidx.annotation.RequiresApi;
import androidx.appcompat.app.AppCompatActivity;
import com.deepseekharness.app.core.AppForgeAccess;
import com.deepseekharness.app.util.UiText;

/** 从系统文件选择器读取当前用户选择的 APK。 */
@RequiresApi(30)
public final class AppForgeHarnessImportActivity extends AppCompatActivity {
  private final androidx.activity.result.ActivityResultLauncher<String[]> picker =
      registerForActivityResult(new ActivityResultContracts.OpenDocument(), uri -> {
        if (uri != null && AppForgeAccess.allowsManagedApkTasks(this)) AppForgeHarnessDialog.analyzeDocument(this, uri);
      });

  static void open(AppCompatActivity activity) {
    activity.startActivity(new Intent(activity, AppForgeHarnessImportActivity.class));
  }

  @Override
  protected void onCreate(Bundle state) {
    super.onCreate(state);
    if (!AppForgeAccess.enabled() || !AppForgeAccess.allowsManagedApkTasks(this)) {
      finish();
      return;
    }
    var select = new Button(this);
    select.setText(UiText.choose("选择本地 APK 或 APK 集合", "Select a local APK or APK collection"));
    select.setOnClickListener(v -> picker.launch(new String[] {"*/*"}));
    var body = new android.widget.LinearLayout(this);
    body.setOrientation(android.widget.LinearLayout.VERTICAL);
    int pad = Math.round(24 * getResources().getDisplayMetrics().density);
    body.setPadding(pad, pad, pad, pad);
    body.addView(select);
    var installSet = new Button(this);
    installSet.setText(UiText.choose("安装已配好的 APK 集合", "Install a prepared APK set"));
    installSet.setEnabled(AppForgeAccess.allowsWorkbench());
    installSet.setOnClickListener(v -> AppForgeApkSetInstallActivity.open(this));
    body.addView(installSet);
    setContentView(body);
  }
}
