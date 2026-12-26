package dev.watchhealth.sync;

import org.json.JSONException;
import org.json.JSONObject;

import java.io.IOException;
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

    /** Sends the prompt and returns the answer. {@code url} is the full chat-completions URL. */
    static String chat(String url, String key, String model, String user) throws IOException, JSONException {
        if (key == null || key.trim().isEmpty()) throw new IllegalArgumentException("請先填 API key");
        byte[] body = AiAnalysis.request(model, user).toString().getBytes(StandardCharsets.UTF_8);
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
            connection.setRequestProperty("Accept", "application/json");
            try (OutputStream stream = connection.getOutputStream()) {
                stream.write(body);
            }
            int code = connection.getResponseCode();
            if (code / 100 != 2) {
                String detail = errorDetail(read(connection.getErrorStream()));
                throw new AiError(code, AiAnalysis.scrub("模型伺服器回傳 HTTP " + code
                        + (detail.isEmpty() ? "" : "：" + detail) + hint(code), key.trim()));
            }
            String text = read(connection.getInputStream());
            if (text.isEmpty()) throw new IOException("模型伺服器回傳空白");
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
