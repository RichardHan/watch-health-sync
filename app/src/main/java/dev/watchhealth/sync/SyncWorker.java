package dev.watchhealth.sync;

import android.content.Context;
import android.content.SharedPreferences;
import androidx.annotation.NonNull;
import androidx.work.*;
import com.google.android.gms.auth.api.identity.AuthorizationRequest;
import com.google.android.gms.auth.api.identity.AuthorizationResult;
import com.google.android.gms.auth.api.identity.Identity;
import com.google.android.gms.common.api.ApiException;
import com.google.android.gms.common.api.Scope;
import com.google.android.gms.tasks.Tasks;
import java.io.IOException;
import java.time.LocalDate;
import java.time.ZoneId;
import java.util.List;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.TimeoutException;

public final class SyncWorker extends Worker {
    private static final Object LOCK = new Object();
    static final ZoneId TAIPEI = ZoneId.of("Asia/Taipei");
    static final String SCOPE = "https://www.googleapis.com/auth/drive.file";
    static SharedPreferences prefs(Context c) { return c.getSharedPreferences("sync", Context.MODE_PRIVATE); }

    static AuthorizationRequest request(boolean pick) {
        AuthorizationRequest.Builder builder = AuthorizationRequest.builder()
                .setRequestedScopes(List.of(new Scope(SCOPE))).setOptOutIncludingGrantedScopes(true);
        if (pick) builder.setPrompt(AuthorizationRequest.Prompt.CONSENT)
                .addResourceParameter(AuthorizationRequest.ResourceParameter.PICKER_OAUTH_TRIGGER, "true")
                .addResourceParameter(AuthorizationRequest.ResourceParameter.PICKER_MIMETYPES,
                        "application/vnd.google-apps.spreadsheet");
        return builder.build();
    }

    private static Constraints network() {
        return new Constraints.Builder().setRequiredNetworkType(NetworkType.CONNECTED).build();
    }
    static void schedule(Context context) {
        WorkManager.getInstance(context).enqueueUniquePeriodicWork("daily", ExistingPeriodicWorkPolicy.KEEP,
                new PeriodicWorkRequest.Builder(SyncWorker.class, 24, TimeUnit.HOURS)
                        .setInitialDelay(24, TimeUnit.HOURS).setConstraints(network()).build());
    }
    static void queue(Context context, int delayMinutes) {
        prefs(context).edit().putString("status", delayMinutes == 0
                ? "Queued · waiting for network or scheduler" : "Queued · close the app for the background test").apply();
        WorkManager.getInstance(context).enqueueUniqueWork("manual-" + delayMinutes, ExistingWorkPolicy.KEEP,
                new OneTimeWorkRequest.Builder(SyncWorker.class).setInitialDelay(delayMinutes, TimeUnit.MINUTES)
                        .setConstraints(network()).build());
    }
    public SyncWorker(@NonNull Context context, @NonNull WorkerParameters params) { super(context, params); }

    @NonNull @Override public Result doWork() {
        synchronized (LOCK) { return sync(); }
    }
    private Result sync() {
        Context context = getApplicationContext();
        SharedPreferences state = prefs(context);
        String file = state.getString("file", "");
        if (file.isEmpty() || state.getBoolean("paused", false)) return Result.success();
        try {
            AuthorizationResult auth = Tasks.await(Identity.getAuthorizationClient(context)
                    .authorize(request(false)), 45, TimeUnit.SECONDS);
            if (auth.hasResolution() || auth.getAccessToken() == null)
                return pause(state, "Google authorization required. Select your sheet again.");
            LocalDate today = LocalDate.now(TAIPEI);
            new Sheets(auth.getAccessToken()).sync(file, Summaries.fixtures(today));
            state.edit().putLong("verified", System.currentTimeMillis())
                    .putString("status", "Verified 6 sample rows through " + today.minusDays(1)).apply();
            return Result.success();
        } catch (Sheets.HttpError e) {
            if (e.status != 408 && e.status != 429 && e.status < 500)
                return pause(state, "Google returned HTTP " + e.status + ". Check API setup and sheet access, then reconnect.");
        } catch (ExecutionException e) {
            if (!(e.getCause() instanceof ApiException api) || api.getStatusCode() != 7)
                return pause(state, "Google authorization failed. Check your account and Android OAuth registration.");
        } catch (IllegalStateException e) {
            return pause(state, e.getMessage() + ". Fix the sheet and reconnect.");
        } catch (org.json.JSONException e) {
            return pause(state, "Unexpected Google response. Check the selected sheet and reconnect.");
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            return Result.retry();
        } catch (TimeoutException | IOException e) {
            // Always read before the next write, including after a lost HTTP response.
        }
        state.edit().putString("status", "Connection or verification failed · retry scheduled").apply();
        return Result.retry();
    }
    private Result pause(SharedPreferences state, String reason) {
        state.edit().putBoolean("paused", true).putString("status", reason).apply();
        return Result.failure();
    }
}
