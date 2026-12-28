package dev.watchhealth.sync;

import android.content.ActivityNotFoundException;
import android.content.Intent;
import android.content.pm.PackageManager;
import android.net.Uri;
import android.os.Bundle;
import android.view.View;
import android.widget.TextView;
import android.widget.Toast;

import java.util.Locale;

import androidx.appcompat.app.AppCompatActivity;
import androidx.core.graphics.Insets;
import androidx.core.view.ViewCompat;
import androidx.core.view.WindowInsetsCompat;

import com.google.android.material.appbar.MaterialToolbar;

/** What the app reads and where it goes. Health Connect also opens this from its permission screens. */
public final class HealthPrivacyActivity extends AppCompatActivity {
    @Override protected void onCreate(Bundle saved) {
        super.onCreate(saved);
        setContentView(R.layout.activity_privacy);
        View root = findViewById(R.id.root);
        ViewCompat.setOnApplyWindowInsetsListener(root, (view, insets) -> {
            Insets bars = insets.getInsets(WindowInsetsCompat.Type.systemBars() | WindowInsetsCompat.Type.displayCutout());
            view.setPadding(bars.left, bars.top, bars.right, bars.bottom);
            return insets;
        });
        MaterialToolbar toolbar = findViewById(R.id.toolbar);
        toolbar.setNavigationOnClickListener(v -> finish());

        findViewById(R.id.full_policy).setOnClickListener(v -> {
            try {
                startActivity(new Intent(Intent.ACTION_VIEW, Uri.parse(policyUrl(Locale.getDefault()))));
            } catch (ActivityNotFoundException ignored) {
                // No browser; the text above already covers the policy.
            }
        });

        TextView version = findViewById(R.id.version);
        version.setText(getString(R.string.privacy_version, versionName()));
        version.setOnClickListener(v -> {
            taps++;
            if (taps < DevMode.TAPS) return;
            taps = 0;
            boolean on = DevMode.toggle(this);
            Toast.makeText(this, on ? R.string.dev_mode_on : R.string.dev_mode_off, Toast.LENGTH_SHORT).show();
        });
    }

    private int taps;

    static final String SITE = "https://richardhan.github.io/watch-health-sync/";

    /** The published policy: Traditional Chinese for Taiwan, Hong Kong and Macau, English otherwise. */
    static String policyUrl(Locale locale) {
        boolean traditional = "zh".equals(locale.getLanguage())
                && ("Hant".equals(locale.getScript()) || java.util.Set.of("TW", "HK", "MO").contains(locale.getCountry()));
        return SITE + (traditional ? "zh-TW/" : "") + "privacy.html";
    }

    private String versionName() {
        try {
            String name = getPackageManager().getPackageInfo(getPackageName(), 0).versionName;
            return name == null ? "" : name;
        } catch (PackageManager.NameNotFoundException e) {
            return "";
        }
    }
}
