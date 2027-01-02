package com.samsung.android.service.health.tracking;

import android.content.Context;

import com.samsung.android.service.health.tracking.data.HealthTrackerType;

public class HealthTrackingService {
    public HealthTrackingService(ConnectionListener listener, Context context) { throw new UnsupportedOperationException(); }
    public void connectService() { throw new UnsupportedOperationException(); }
    public void disconnectService() { throw new UnsupportedOperationException(); }
    public HealthTracker getHealthTracker(HealthTrackerType type) { throw new UnsupportedOperationException(); }
    public HealthTrackerCapability getTrackingCapability() { throw new UnsupportedOperationException(); }
}
