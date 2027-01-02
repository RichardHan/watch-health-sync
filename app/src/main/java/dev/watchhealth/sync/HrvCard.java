package dev.watchhealth.sync;

import android.content.Intent;
import android.view.LayoutInflater;
import android.view.View;
import android.view.ViewGroup;
import android.widget.TextView;

import androidx.appcompat.app.AppCompatActivity;
import androidx.lifecycle.Lifecycle;
import androidx.lifecycle.LifecycleEventObserver;

import java.util.List;

/**
 * Home-screen card for the watch HRV experiment, placed right after the AI card. Shown in preview
 * builds (which can talk to the watch app) or whenever readings exist; refreshed on every resume.
 */
final class HrvCard {
    static void attach(AppCompatActivity activity, ViewGroup content, int afterId) {
        if (WatchLink.get() == null && !HrvStore.any(activity)) return;
        View card = LayoutInflater.from(activity).inflate(R.layout.card_hrv, content, false);
        View after = content.findViewById(afterId);
        content.addView(card, after == null ? content.getChildCount() : content.indexOfChild(after) + 1);
        View.OnClickListener open = v -> activity.startActivity(new Intent(activity, HrvActivity.class));
        card.setOnClickListener(open);
        card.findViewById(R.id.hrv_card_open).setOnClickListener(open);
        TextView text = card.findViewById(R.id.hrv_card_text);
        activity.getLifecycle().addObserver((LifecycleEventObserver) (owner, event) -> {
            if (event == Lifecycle.Event.ON_RESUME) text.setText(summary(activity, HrvStore.all(activity)));
        });
    }

    static String summary(android.content.Context context, List<HrvReading> readings) {
        for (int i = readings.size() - 1; i >= 0; i--) {
            HrvReading r = readings.get(i);
            if (!r.ok()) continue;
            String hrv = context.getString(R.string.hrv_value, Math.round(r.rmssd));
            return r.stressScore < 0 ? hrv : hrv + " · " + HrvActivity.stressText(context, r);
        }
        return context.getString(R.string.hrv_card_empty);
    }

    private HrvCard() {}
}
