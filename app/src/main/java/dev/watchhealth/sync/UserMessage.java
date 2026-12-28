package dev.watchhealth.sync;

/**
 * A problem the person can fix, carrying the id of the sentence that explains it, so code
 * without a Context can still report it in the phone's language.
 */
final class UserMessage extends IllegalStateException {
    final int id;
    final transient Object[] args;

    UserMessage(int id, Object... args) {
        super("string " + id);
        this.id = id;
        this.args = args;
    }

    /** The sentence for a UserMessage, the plain message for any other error, or null. */
    static String text(Text text, Throwable error) {
        if (error instanceof UserMessage message) return text.get(message.id, message.args);
        return error.getMessage();
    }
}
