package cn.appforge.sprint1.adfixture;

import android.app.Activity;
import android.os.Bundle;
import android.widget.LinearLayout;
import android.widget.TextView;

public final class FixtureActivity extends Activity {
  @Override
  protected void onCreate(Bundle state) {
    super.onCreate(state);
    LinearLayout body = new LinearLayout(this);
    body.setOrientation(LinearLayout.VERTICAL);
    body.setPadding(32, 32, 32, 32);
    TextView content = new TextView(this);
    content.setText("AppForge article");
    content.setTextSize(24);
    body.addView(content);
    if (getResources().getBoolean(R.bool.fixture_ad_enabled)) {
      TextView ad = new TextView(this);
      ad.setText("Sponsored fixture banner");
      ad.setTextSize(20);
      body.addView(ad);
    }
    setContentView(body);
  }
}
