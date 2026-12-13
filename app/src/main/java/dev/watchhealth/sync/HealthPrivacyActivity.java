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
                + "If you explicitly enable real sync, this app reads Samsung Health steps, heart rate and sleep sessions from Health Connect and sends only daily summaries to a separate, private Google spreadsheet you own. It does not send raw samples, notes, identifiers for individual watches, recordings, or data to an AI service.\n\n"
                + "Use only an OAuth project you personally control. Disable real sync in the app or revoke Health Connect permissions in Android settings to stop future reads and exports. Previously exported rows remain in your spreadsheet until you delete them there.");
        scroll.addView(policy);
        setContentView(scroll);
    }
}
