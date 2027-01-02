package dev.watchhealth.watch;

import java.util.List;

/** Something on the watch that reports inter-beat intervals. */
interface IbiSource {
    interface Sink {
        /** One batch: intervals in ms with their status flags (0 = normal), and the heart-rate status. */
        void beats(long timeMs, List<Integer> intervals, List<Integer> flags, int heartRateStatus);
        /** A short code such as tracker_permission_error; the reading ends. */
        void failed(String code);
    }

    /** Name written with each reading, e.g. samsung_sdk. */
    String name();

    void start(Sink sink);

    /** Asks for any batched data, then runs {@code done} (possibly on another thread). */
    void flush(Runnable done);

    void stop();
}
