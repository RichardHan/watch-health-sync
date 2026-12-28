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

    /** Error from the model server, with a message that is safe to show. */
    static final class AiError extends IOException {
        final int status;
        AiError(int status, String message) { super(message); this.status = status; }
    }

    /** Receives the whole answer so far each time a new piece arrives. Called on the network thread. */
    interface Partial { void text(String soFar); }

    /** Sends the prompt and returns the answer. {@code url} is the full chat-completions URL. */
    static String chat(String url, String key, String model, String user) throws IOException, JSONException {
        return send(url, key, model, user, null);
    }

    /**
     * Like {@link #chat(String, String, String, String)}, but asks for a streamed answer and reports
     * it as it arrives. A server that ignores streaming just answers at the end; one that refuses
     * it (HTTP 400 or 422) is asked again without streaming.
     */
    static String chat(String url, String key, String model, String user, Partial partial) throws IOException, JSONException {
        if (partial == null) return send(url, key, model, user, null);
        try {
            return send(url, key, model, user, partial);
        } catch (AiError e) {
            if (e.status != 400 && e.status != 422) throw e;
            return send(url, key, model, user, null);
        }
    }

    private static String send(String url, String key, String model, String user, Partial partial) throws IOException, JSONException {
        if (key == null || key.trim().isEmpty()) throw new IllegalArgumentException("請先填 API key");
        boolean stream = partial != null;
        byte[] body = AiAnalysis.request(model, user, stream).toString().getBytes(StandardCharsets.UTF_8);
        HttpURLConnection connection = (HttpURLConnection) new URL(url).openConnection();
        try {
            connection.setInstanceFollowRedirects(false);
            connection.setConnectTimeout(20_000);
            // Reasoning models can take a while on a week of data.
            connection.setReadTimeout(180_000);
            connection.setRequestMethod("POST");
            connection.setDoOutput(true);
            connection.setRequestProperty("Authorization", "Bearer " + key.trim());
            connection.setRequestProperty("Content-Type", "application/json; charset=utf-8");
            connection.setRequestProperty("Accept", stream ? "text/event-stream, application/json" : "application/json");
            try (OutputStream output = connection.getOutputStream()) {
                output.write(body);
            }
            int code = connection.getResponseCode();
            if (code / 100 != 2) {
                String detail = errorDetail(read(connection.getErrorStream()));
                throw new AiError(code, AiAnalysis.scrub("模型伺服器回傳 HTTP " + code
                        + (detail.isEmpty() ? "" : "：" + detail) + hint(code), key.trim()));
            }
            String type = connection.getContentType();
            if (stream && type != null && type.toLowerCase(java.util.Locale.ROOT).contains("text/event-stream")) {
                return events(new BufferedReader(new InputStreamReader(connection.getInputStream(), StandardCharsets.UTF_8)), partial);
            }
            String text = read(connection.getInputStream());
            if (text.isEmpty()) throw new IOException("模型伺服器回傳空白");
            if (text.trim().startsWith("data:")) {
                // Streamed answer sent with another content type.
                return events(new BufferedReader(new java.io.StringReader(text)), partial);
            }
            JSONObject json;
            try {
                json = new JSONObject(text);
            } catch (JSONException e) {
                throw new IOException("回應不是 JSON，endpoint 可能不是 OpenAI 相容的 chat/completions");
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
        if (text.isEmpty()) throw new IOException("模型沒有回傳文字");
        return text;
    }

    private static String hint(int code) {
        if (code == 401 || code == 403) return "（請檢查 API key）";
        if (code == 404) return "（請檢查 endpoint 和 model 名稱）";
        if (code == 429) return "（額度用完或太頻繁，稍後再試）";
        if (code / 100 == 3) return "（endpoint 被轉址，請填最終的網址）";
        return "";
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
