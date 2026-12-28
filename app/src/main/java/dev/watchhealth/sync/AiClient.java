package dev.watchhealth.sync;

import org.json.JSONException;
import org.json.JSONObject;

import java.io.BufferedReader;
import java.io.IOException;
import java.io.InputStreamReader;
import java.io.InputStream;
import java.io.OutputStream;
import java.net.HttpURLConnection;
import java.net.URL;
import java.nio.charset.StandardCharsets;
import java.util.Scanner;

/**
 * Calls an OpenAI-compatible chat-completions endpoint (OpenAI, Gemini's OpenAI endpoint,
 * OpenRouter, LiteLLM and so on). The key only goes in the Authorization header and is never
 * logged or included in an error shown on screen.
 */
final class AiClient {
    private AiClient() {}

    /** Error from the model server. {@code detail} is the server's own words, with the key removed. */
    static final class AiError extends IOException {
        final int status;
        final String detail;
        AiError(int status, String detail) {
            super("HTTP " + status + (detail.isEmpty() ? "" : ": " + detail));
            this.status = status;
            this.detail = detail;
        }

        /** The error in the phone's language, with a hint about what to check. */
        String explain(Text text) {
            String line = detail.isEmpty() ? text.get(R.string.ai_http, status) : text.get(R.string.ai_http_detail, status, detail);
            int hint = status == 401 || status == 403 ? R.string.ai_hint_key : status == 404 ? R.string.ai_hint_not_found
                    : status == 429 ? R.string.ai_hint_quota : status / 100 == 3 ? R.string.ai_hint_redirect : 0;
            return hint == 0 ? line : line + " " + text.get(hint);
        }
    }

    /** Receives the whole answer so far each time a new piece arrives. Called on the network thread. */
    interface Partial { void text(String soFar); }

    /** Sends the prompt and returns the answer. {@code url} is the full chat-completions URL. */
    static String chat(String url, String key, String model, String system, String user) throws IOException, JSONException {
        return send(url, key, model, system, user, null);
    }

    /**
     * Like {@link #chat(String, String, String, String, String)}, but asks for a streamed answer and reports
     * it as it arrives. A server that ignores streaming just answers at the end; one that refuses
     * it (HTTP 400 or 422) is asked again without streaming.
     */
    static String chat(String url, String key, String model, String system, String user, Partial partial)
            throws IOException, JSONException {
        if (partial == null) return send(url, key, model, system, user, null);
        try {
            return send(url, key, model, system, user, partial);
        } catch (AiError e) {
            if (e.status != 400 && e.status != 422) throw e;
            return send(url, key, model, system, user, null);
        }
    }

    private static String send(String url, String key, String model, String system, String user, Partial partial)
            throws IOException, JSONException {
        URL target = new URL(url);
        // Plain http only ever goes to this phone or the local network (checked again here, after
        // DNS, so a name that resolves to the internet never gets the key in clear text).
        if ("http".equalsIgnoreCase(target.getProtocol()) && !LocalNetwork.resolvesPrivately(target.getHost()))
            throw new UserMessage(R.string.local_endpoint_public_http);
        boolean stream = partial != null;
        byte[] body = AiAnalysis.request(model, system, user, stream).toString().getBytes(StandardCharsets.UTF_8);
        HttpURLConnection connection = (HttpURLConnection) target.openConnection();
        try {
            connection.setInstanceFollowRedirects(false);
            connection.setConnectTimeout(20_000);
            // Reasoning models can take a while on a week of data.
            connection.setReadTimeout(180_000);
            connection.setRequestMethod("POST");
            connection.setDoOutput(true);
            // A self-hosted server may need no key; a cloud service always gets one (checked by the caller).
            if (key != null && !key.trim().isEmpty()) connection.setRequestProperty("Authorization", "Bearer " + key.trim());
            connection.setRequestProperty("Content-Type", "application/json; charset=utf-8");
            connection.setRequestProperty("Accept", stream ? "text/event-stream, application/json" : "application/json");
            try (OutputStream output = connection.getOutputStream()) {
                output.write(body);
            }
            int code = connection.getResponseCode();
            if (code / 100 != 2) {
                String detail = errorDetail(read(connection.getErrorStream()));
                throw new AiError(code, AiAnalysis.scrub(detail, key == null ? "" : key.trim()));
            }
            String type = connection.getContentType();
            if (stream && type != null && type.toLowerCase(java.util.Locale.ROOT).contains("text/event-stream")) {
                return events(new BufferedReader(new InputStreamReader(connection.getInputStream(), StandardCharsets.UTF_8)), partial);
            }
            String text = read(connection.getInputStream());
            if (text.isEmpty()) throw new UserMessage(R.string.ai_empty_response);
            if (text.trim().startsWith("data:")) {
                // Streamed answer sent with another content type.
                return events(new BufferedReader(new java.io.StringReader(text)), partial);
            }
            JSONObject json;
            try {
                json = new JSONObject(text);
            } catch (JSONException e) {
                throw new UserMessage(R.string.ai_not_json);
            }
            return AiAnalysis.content(json);
        } finally {
            connection.disconnect();
        }
    }

    /** Reads a server-sent-event chat stream to its end, reporting the text so far after each piece. */
    static String events(BufferedReader reader, Partial partial) throws IOException {
        StringBuilder answer = new StringBuilder();
        try (BufferedReader lines = reader) {
            String line;
            while ((line = lines.readLine()) != null) {
                if (AiAnalysis.streamDone(line)) break;
                String piece = AiAnalysis.delta(line);
                if (piece.isEmpty()) continue;
                answer.append(piece);
                if (partial != null) partial.text(answer.toString());
            }
        }
        String text = answer.toString().trim();
        if (text.isEmpty()) throw new UserMessage(R.string.ai_empty_answer);
        return text;
    }

    private static String errorDetail(String text) {
        if (text.isEmpty()) return "";
        try {
            JSONObject json = new JSONObject(text);
            Object error = json.opt("error");
            if (error instanceof JSONObject object) return object.optString("message", "");
            if (error instanceof String value) return value;
            return json.optString("message", "");
        } catch (JSONException e) {
            return "";
        }
    }

    private static String read(InputStream input) throws IOException {
        if (input == null) return "";
        try (InputStream stream = input; Scanner scanner = new Scanner(stream, "UTF-8").useDelimiter("\\A")) {
            return scanner.hasNext() ? scanner.next() : "";
        }
    }
}
