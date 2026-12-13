package dev.watchhealth.sync;

import android.app.Activity;
import android.os.Bundle;
import android.widget.ScrollView;
import android.widget.TextView;

public final class HealthPrivacyActivity extends Activity {
    @Override protected void onCreate(Bundle saved) {
        super.onCreate(saved);
        ScrollView scroll = new ScrollView(this);
        TextView policy = new TextView(this);
        policy.setTextSize(17);
        policy.setPadding(32, 48, 32, 32);
        policy.setText("Watch Health Sync · Health permissions\n\n"
                + "If you explicitly enable real sync, this app reads the Health Connect data types you allow (activity, heart rate, HRV, blood oxygen, respiration, sleep and stages, exercise, nutrition, hydration, body measurements, blood pressure, blood glucose, temperature, VO2 max), including older history if you allow it, and sends daily summaries plus one row per exercise, sleep session and spot measurement to a separate, private Google spreadsheet you own. It does not send raw heart-rate samples, exercise routes, reproductive or sexual health data, recordings, or data to an AI service.\n\n"
                + "Use only an OAuth project you personally control. Disable real sync in the app or revoke Health Connect permissions in Android settings to stop future reads and exports. Previously exported rows remain in your spreadsheet until you delete them there.");
        scroll.addView(policy);
        setContentView(scroll);
    }
}
