package com.samsung.android.service.health.tracking.data;

import java.util.List;

public class ValueKey<T> {
    public static class HeartRateSet {
        public static final ValueKey<Integer> HEART_RATE = new ValueKey<>();
        public static final ValueKey<Integer> HEART_RATE_STATUS = new ValueKey<>();
        public static final ValueKey<List<Integer>> IBI_LIST = new ValueKey<>();
        public static final ValueKey<List<Integer>> IBI_STATUS_LIST = new ValueKey<>();
    }
}
