package cn.appforge.sprint0.fixture;

import android.app.Activity;
import android.os.Bundle;
import android.widget.TextView;

public final class FixtureActivity extends Activity {
  @Override
  protected void onCreate(Bundle state) {
    super.onCreate(state);
    TextView message = new TextView(this);
    message.setText(R.string.fixture_message);
    message.setTextSize(24);
    message.setGravity(android.view.Gravity.CENTER);
    setContentView(message);
  }
}
