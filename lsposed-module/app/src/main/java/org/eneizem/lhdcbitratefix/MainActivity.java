package org.eneizem.lhdcbitratefix;

import android.app.Activity;
import android.os.Bundle;
import android.widget.ScrollView;
import android.widget.TextView;

public final class MainActivity extends Activity {
    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);

        TextView text = new TextView(this);
        int padding = (int) (20 * getResources().getDisplayMetrics().density);
        text.setPadding(padding, padding, padding, padding);
        text.setText(getString(R.string.instructions));
        text.setTextSize(16f);

        ScrollView scrollView = new ScrollView(this);
        scrollView.addView(text);
        setContentView(scrollView);
    }
}
