package dev.watchhealth.sync;

import android.content.Context;
import android.graphics.Canvas;
import android.graphics.Paint;
import android.graphics.RectF;
import android.util.AttributeSet;
import android.view.View;

import androidx.core.content.ContextCompat;

import com.google.android.material.color.MaterialColors;

import java.util.ArrayList;
import java.util.List;

/** Small charts for the home screen's body cards, drawn in the app's own colours. */
public final class BodyCharts {
    private BodyCharts() {}

    static float dp(View v, float value) { return value * v.getResources().getDisplayMetrics().density; }

    static int attr(View v, int attr) { return MaterialColors.getColor(v, attr); }

    static int alpha(int color, float a) {
        return (Math.round(a * 255) << 24) | (color & 0x00FFFFFF);
    }

    static Paint fill(int color) {
        Paint p = new Paint(Paint.ANTI_ALIAS_FLAG);
        p.setStyle(Paint.Style.FILL);
        p.setColor(color);
        return p;
    }

    static Paint label(View v, int color) {
        Paint p = new Paint(Paint.ANTI_ALIAS_FLAG);
        p.setColor(color);
        p.setTextSize(dp(v, 11));
        return p;
    }

    /** Seven day bars, today last and strongest, with a label under each. */
    public static final class DayBars extends View {
        private long[] values = new long[0];
        private String[] labels = new String[0];

        public DayBars(Context c, AttributeSet a) { super(c, a); }

        void set(long[] values, String[] labels) {
            this.values = values;
            this.labels = labels;
            invalidate();
        }

        @Override protected void onMeasure(int w, int h) {
            setMeasuredDimension(MeasureSpec.getSize(w), Math.round(dp(this, 96)));
        }

        @Override protected void onDraw(Canvas canvas) {
            if (values.length == 0) return;
            int primary = attr(this, androidx.appcompat.R.attr.colorPrimary);
            int muted = attr(this, com.google.android.material.R.attr.colorOnSurfaceVariant);
            int track = attr(this, com.google.android.material.R.attr.colorSurfaceContainerHighest);
            Paint text = label(this, muted);
            text.setTextAlign(Paint.Align.CENTER);
            float labelH = dp(this, 18);
            float top = dp(this, 4), bottom = getHeight() - labelH;
            float slot = getWidth() / (float) values.length;
            float bar = Math.min(dp(this, 14), slot * 0.5f);
            long max = 1;
            for (long v : values) max = Math.max(max, v);
            for (int i = 0; i < values.length; i++) {
                float cx = slot * i + slot / 2;
                RectF all = new RectF(cx - bar / 2, top, cx + bar / 2, bottom);
                canvas.drawRoundRect(all, bar / 2, bar / 2, fill(track));
                if (values[i] > 0) {
                    float h = Math.max(bar, (bottom - top) * values[i] / (float) max);
                    RectF r = new RectF(cx - bar / 2, bottom - h, cx + bar / 2, bottom);
                    boolean last = i == values.length - 1;
                    canvas.drawRoundRect(r, bar / 2, bar / 2, fill(last ? primary : alpha(primary, 0.45f)));
                }
                if (i < labels.length) canvas.drawText(labels[i], cx, getHeight() - dp(this, 4), text);
            }
        }
    }

    /** Today's heart rate: one bar per hour from lowest to highest, sleep shaded behind. */
    public static final class HeartDay extends View {
        private int[] lo = new int[0], hi = new int[0];
        private final List<float[]> shade = new ArrayList<>();
        private int currentHour = -1;

        public HeartDay(Context c, AttributeSet a) { super(c, a); }

        /** Sleep spans as {start, end} epoch ms; dayStart is today's local midnight. */
        void set(int[] lo, int[] hi, List<long[]> sleep, long dayStart, int currentHour) {
            this.lo = lo;
            this.hi = hi;
            this.currentHour = currentHour;
            shade.clear();
            long day = 24L * 3600_000L;
            for (long[] s : sleep) {
                float a = Math.max(0f, (s[0] - dayStart) / (float) day);
                float b = Math.min(1f, (s[1] - dayStart) / (float) day);
                if (b > a) shade.add(new float[]{a, b});
            }
            invalidate();
        }

        @Override protected void onMeasure(int w, int h) {
            setMeasuredDimension(MeasureSpec.getSize(w), Math.round(dp(this, 132)));
        }

        @Override protected void onDraw(Canvas canvas) {
            if (hi.length == 0) return;
            int heart = ContextCompat.getColor(getContext(), R.color.body_heart);
            int muted = attr(this, com.google.android.material.R.attr.colorOnSurfaceVariant);
            int band = attr(this, com.google.android.material.R.attr.colorSurfaceContainerHighest);
            int line = attr(this, com.google.android.material.R.attr.colorOutlineVariant);
            Paint text = label(this, muted);
            float valueW = dp(this, 28);
            float left = 0, right = getWidth() - valueW;
            float top = dp(this, 8), bottom = getHeight() - dp(this, 22);
            float width = right - left;
            for (float[] s : shade) canvas.drawRect(left + width * s[0], top, left + width * s[1], bottom, fill(band));
            Paint axis = fill(line);
            canvas.drawRect(left, bottom, right, bottom + dp(this, 1), axis);

            int min = Integer.MAX_VALUE, max = 0;
            for (int i = 0; i < hi.length; i++) {
                if (hi[i] <= 0) continue;
                min = Math.min(min, lo[i] > 0 ? lo[i] : hi[i]);
                max = Math.max(max, hi[i]);
            }
            text.setTextAlign(Paint.Align.CENTER);
            for (int h = 0; h <= 24; h += 6) {
                float x = left + width * h / 24f;
                if (h == 0) text.setTextAlign(Paint.Align.LEFT);
                else if (h == 24) text.setTextAlign(Paint.Align.RIGHT);
                else text.setTextAlign(Paint.Align.CENTER);
                canvas.drawText(String.valueOf(h), x, getHeight() - dp(this, 6), text);
            }
            if (max == 0) return;
            float floor = Math.max(0, min - 5), ceil = max + 5;
            float slot = width / 24f;
            float bar = Math.min(dp(this, 7), slot * 0.6f);
            for (int i = 0; i < hi.length && i < 24; i++) {
                if (hi[i] <= 0) continue;
                int low = lo[i] > 0 ? lo[i] : hi[i];
                float cx = left + slot * i + slot / 2;
                float y1 = bottom - (bottom - top) * (hi[i] - floor) / (ceil - floor);
                float y2 = bottom - (bottom - top) * (low - floor) / (ceil - floor);
                if (y2 - y1 < bar) y2 = y1 + bar;
                canvas.drawRoundRect(new RectF(cx - bar / 2, y1, cx + bar / 2, y2), bar / 2, bar / 2,
                        fill(i == currentHour ? heart : alpha(heart, 0.7f)));
            }
            text.setTextAlign(Paint.Align.RIGHT);
            canvas.drawText(String.valueOf(max), getWidth(), top + dp(this, 10), text);
            canvas.drawText(String.valueOf(min), getWidth(), bottom, text);
        }
    }

    /** Last night's sleep stages in four lanes: awake, REM, light, deep (top to bottom). */
    public static final class SleepStages extends View {
        private List<BodyToday.Stage> stages = new ArrayList<>();
        private long start, end;

        public SleepStages(Context c, AttributeSet a) { super(c, a); }

        void set(List<BodyToday.Stage> stages, long start, long end) {
            this.stages = stages;
            this.start = start;
            this.end = end;
            invalidate();
        }

        static int color(Context c, int level) {
            switch (level) {
                case BodyToday.AWAKE: return ContextCompat.getColor(c, R.color.sleep_awake);
                case BodyToday.REM: return ContextCompat.getColor(c, R.color.sleep_rem);
                case BodyToday.LIGHT: return ContextCompat.getColor(c, R.color.sleep_light);
                default: return ContextCompat.getColor(c, R.color.sleep_deep);
            }
        }

        @Override protected void onMeasure(int w, int h) {
            setMeasuredDimension(MeasureSpec.getSize(w), Math.round(dp(this, 112)));
        }

        @Override protected void onDraw(Canvas canvas) {
            if (stages.isEmpty() || end <= start) return;
            int line = attr(this, com.google.android.material.R.attr.colorOutlineVariant);
            float top = dp(this, 4), bottom = getHeight() - dp(this, 4);
            float lane = (bottom - top) / 4f;
            float w = getWidth();
            float span = end - start;
            Paint guide = fill(line);
            for (int i = 1; i < 4; i++) canvas.drawRect(0, top + lane * i - dp(this, 0.5f), w, top + lane * i + dp(this, 0.5f), guide);
            float r = dp(this, 3);
            Paint joint = fill(alpha(line, 1f));
            BodyToday.Stage prev = null;
            for (BodyToday.Stage s : stages) {
                float x1 = w * (s.start - start) / span, x2 = w * (s.end - start) / span;
                if (x2 - x1 < dp(this, 1.5f)) x2 = x1 + dp(this, 1.5f);
                float y1 = top + lane * s.level + lane * 0.18f, y2 = top + lane * (s.level + 1) - lane * 0.18f;
                if (prev != null && prev.level != s.level) {
                    float ya = top + lane * (Math.min(prev.level, s.level) + 0.5f);
                    float yb = top + lane * (Math.max(prev.level, s.level) + 0.5f);
                    canvas.drawRect(x1 - dp(this, 0.5f), ya, x1 + dp(this, 0.5f), yb, joint);
                }
                canvas.drawRoundRect(new RectF(x1, y1, x2, y2), r, r, fill(color(getContext(), s.level)));
                prev = s;
            }
        }
    }
}
