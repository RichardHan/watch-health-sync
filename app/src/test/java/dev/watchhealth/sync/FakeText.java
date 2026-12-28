package dev.watchhealth.sync;

import java.util.Arrays;

/** Writes the string id and its values instead of real words, so tests can compare them. */
final class FakeText implements Text {
    @Override public String get(int id, Object... args) {
        return args.length == 0 ? "<" + id + ">" : "<" + id + Arrays.toString(args) + ">";
    }

    @Override public String plural(int id, int count, Object... args) {
        return "<" + id + "#" + count + Arrays.toString(args) + ">";
    }

    static String of(int id, Object... args) { return new FakeText().get(id, args); }

    static String plural(int id, int count, Object... args) { return new FakeText().plural(id, count, args); }
}
