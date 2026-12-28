package dev.watchhealth.sync;

/**
 * Where the AI analysis runs, chosen by the person: the phone's built-in model (nothing leaves the
 * phone, no key, no cost), a model server on their own network (Ollama, LiteLLM, LM Studio and
 * so on), or a cloud service with their own key (which may charge per request).
 */
enum ModelSource {
    ON_DEVICE("device"), LOCAL("local"), CLOUD("cloud");

    final String key;

    ModelSource(String key) { this.key = key; }

    static ModelSource of(String key) {
        for (ModelSource source : values()) if (source.key.equals(key)) return source;
        return null;
    }

    /** Only a cloud service is paid per request with the person's own key. */
    boolean costsMoney() { return this == CLOUD; }

    /** Needs a network connection (and so a WorkManager network constraint). */
    boolean usesNetwork() { return this != ON_DEVICE; }
}
