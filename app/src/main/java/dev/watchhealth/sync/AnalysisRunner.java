package dev.watchhealth.sync;

import android.content.Context;
import android.content.SharedPreferences;

import com.google.android.gms.auth.api.identity.AuthorizationResult;
import com.google.android.gms.auth.api.identity.Identity;
import com.google.android.gms.tasks.Tasks;

import java.time.LocalDate;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.TreeMap;
import java.util.concurrent.TimeUnit;

/**
 * One AI summary from start to end: Google sign-in, reading the Daily tab, the prompt, and the
 * model the person chose (built-in, local network or cloud). Used by the screen and by
 * scheduled summaries. Runs on a background thread.
 */
final class AnalysisRunner {
    private AnalysisRunner() {}

    /** Steps the screen shows while it waits. */
    enum Stage { AUTH, READING, THINKING }

    interface Listener {
        void stage(Stage stage);

        /** The answer so far, for models that stream it. */
        void partial(String soFar);
    }

    /** The chosen model: where it runs, and for a server its address, model name and key. */
    static final class Model {
        final ModelSource source;
        final String url, name, key;

        Model(ModelSource source, String url, String name, String key) {
            this.source = source;
            this.url = url;
            this.name = name;
            this.key = key;
        }

        /** What the screen and history show as the model. */
        String label(Text text) { return source == ModelSource.ON_DEVICE ? text.get(R.string.source_device_name) : name; }
    }

    /** The source the person picked; a phone that already had a cloud endpoint keeps using it. */
    static ModelSource source(Context context) {
        SharedPreferences ai = SecretStore.prefs(context);
        ModelSource picked = ModelSource.of(ai.getString("source", ""));
        if (picked != null) return picked;
        return ai.getString("endpoint", "").isEmpty() ? ModelSource.ON_DEVICE : ModelSource.CLOUD;
    }

    /** The saved settings for the chosen source. Throws UserMessage when something is missing. */
    static Model model(Context context) {
        SharedPreferences ai = SecretStore.prefs(context);
        ModelSource source = source(context);
        switch (source) {
            case CLOUD: {
                String url = AiAnalysis.endpoint(ai.getString("endpoint", ""));
                String name = ai.getString("model", "");
                if (name.isEmpty()) throw new UserMessage(R.string.ai_model_missing);
                String key = SecretStore.loadKey(context, SecretStore.CLOUD);
                if (key.isEmpty()) throw new UserMessage(R.string.ai_key_missing);
                return new Model(source, url, name, key);
            }
            case LOCAL: {
                String url = AiAnalysis.endpoint(ai.getString("localEndpoint", ""), true);
                String name = ai.getString("localModel", "");
                if (name.isEmpty()) throw new UserMessage(R.string.ai_model_missing);
                return new Model(source, url, name, SecretStore.loadKey(context, SecretStore.LOCAL));
            }
            default:
                return new Model(source, "", "", "");
        }
    }

    /** Instructions for the model, asking for an answer in the phone's language. */
    static String system() {
        return AiAnalysis.system(AiAnalysis.language(Locale.getDefault()), SyncWorker.zone().getId());
    }

    /** Sends one prompt to the model and returns its answer, with the key removed. */
    static String ask(Model model, String prompt, Listener listener) throws Exception {
        String system = system();
        if (model.source == ModelSource.ON_DEVICE) return OnDeviceModel.generate(system, prompt);
        AiClient.Partial partial = listener == null ? null : soFar -> listener.partial(AiAnalysis.mask(soFar, model.key));
        return AiAnalysis.mask(AiClient.chat(model.url, model.key, model.name, system, prompt, partial), model.key);
    }

    /** Reads the sheet and returns the summary of the day, or of the 7 days ending on it. */
    static String run(Context context, Model model, LocalDate target, boolean week, Listener listener) throws Exception {
        String file = SyncWorker.prefs(context).getString("realFile", "");
        if (file.isEmpty()) throw new UserMessage(R.string.ai_choose_sheet_first);
        if (listener != null) listener.stage(Stage.AUTH);
        AuthorizationResult auth = Tasks.await(Identity.getAuthorizationClient(context)
                .authorize(SyncWorker.request(false)), 45, TimeUnit.SECONDS);
        if (auth.hasResolution() || auth.getAccessToken() == null) throw new UserMessage(R.string.ai_reauthorize);
        if (listener != null) listener.stage(Stage.READING);
        LocalDate from = target.minusDays(week ? 6 + AiAnalysis.WEEKLY_BASELINE_DAYS : AiAnalysis.DAILY_BASELINE_DAYS);
        List<List<String>> table = new SheetBook(auth.getAccessToken()).readDaily(file, from, target);
        TreeMap<LocalDate, Map<String, String>> days = AiAnalysis.days(table);
        boolean compact = model.source == ModelSource.ON_DEVICE;
        String prompt = week ? AiAnalysis.weeklyPrompt(days, target, compact) : AiAnalysis.dailyPrompt(days, target, compact);
        if (listener != null) listener.stage(Stage.THINKING);
        return ask(model, prompt, listener);
    }
}
