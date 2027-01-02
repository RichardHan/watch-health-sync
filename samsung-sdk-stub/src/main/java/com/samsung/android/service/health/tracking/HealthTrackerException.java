package com.samsung.android.service.health.tracking;

import android.app.Activity;

public class HealthTrackerException extends Exception {
    public int getErrorCode() { throw new UnsupportedOperationException(); }
    public boolean hasResolution() { throw new UnsupportedOperationException(); }
    public void resolve(Activity activity) { throw new UnsupportedOperationException(); }
}
