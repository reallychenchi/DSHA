package org.appforge.samples.reader;

import android.app.Activity;
import android.os.Bundle;
import android.widget.LinearLayout;
import android.widget.TextView;

/** 自有第二夹具：广告来自代码常量方法，正文另有资源开关，避免资源名即广告的假设。 */
public final class ReaderActivity extends Activity {
  @Override protected void onCreate(Bundle state) {
    super.onCreate(state);
    LinearLayout body = new LinearLayout(this);
    body.setOrientation(LinearLayout.VERTICAL);
    if (getResources().getBoolean(R.bool.reader_content_visible)) {
      TextView article = new TextView(this);
      article.setText(R.string.reader_body);
      body.addView(article);
    }
    if (showSponsoredCard()) {
      TextView sponsor = new TextView(this);
      sponsor.setText(R.string.sponsored_card);
      body.addView(sponsor);
    }
    setContentView(body);
  }

  private boolean showSponsoredCard() { return true; }
}
