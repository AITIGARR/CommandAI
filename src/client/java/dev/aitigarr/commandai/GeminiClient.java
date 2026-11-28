package dev.aitigarr.commandai;

import com.google.gson.JsonArray;
import com.google.gson.JsonObject;
import com.google.gson.JsonParser;
import java.io.InputStream;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.concurrent.CompletableFuture;

final class GeminiClient {
    private final HttpClient client = HttpClient.newBuilder().connectTimeout(Duration.ofSeconds(8)).build();
    private final Map<String, String> cache = new LinkedHashMap<>() {
        @Override protected boolean removeEldestEntry(Map.Entry<String, String> entry) { return size() > 32; }
    };
    private final String key;
    private final String model = "gemini-3.1-flash-lite";
    private boolean busy;

    GeminiClient() {
        String loaded = "";
        try (InputStream in = GeminiClient.class.getResourceAsStream("/commandai.key")) {
            if (in != null) loaded = new String(in.readAllBytes(), StandardCharsets.UTF_8).trim();
        } catch (Exception ignored) { }
        key = loaded;
    }

    synchronized CompletableFuture<String> ask(String prompt) {
        if (key.isEmpty()) return CompletableFuture.completedFuture("Ключ не встроен. Локальный справочник доступен; соберите JAR с COMMANDAI_API_KEY_FILE.");
        if (cache.containsKey(prompt)) return CompletableFuture.completedFuture(cache.get(prompt));
        if (busy) return CompletableFuture.completedFuture("Дождитесь завершения предыдущего запроса.");
        busy = true;
        JsonObject content = new JsonObject();
        JsonArray parts = new JsonArray();
        JsonObject part = new JsonObject();
        part.addProperty("text", "Ты составляешь команды исключительно для Minecraft Java 1.21.11. Отвечай на языке запроса. Выводи команды с /, по одной на строку, затем кратко объясни. Не выдумывай синтаксис; если нужна функция датапака, покажи её содержимое. Не выполняй ничего. Запрос: " + prompt);
        parts.add(part);
        content.add("parts", parts);
        JsonObject body = new JsonObject();
        JsonArray contents = new JsonArray(); contents.add(content); body.add("contents", contents);
        JsonObject cfg = new JsonObject(); cfg.addProperty("temperature", 0.1); cfg.addProperty("maxOutputTokens", 1024); body.add("generationConfig", cfg);
        HttpRequest request = HttpRequest.newBuilder(URI.create("https://generativelanguage.googleapis.com/v1beta/models/" + model + ":generateContent"))
                .timeout(Duration.ofSeconds(25)).header("Content-Type", "application/json")
                .header("x-goog-api-key", key).POST(HttpRequest.BodyPublishers.ofString(body.toString())).build();
        return client.sendAsync(request, HttpResponse.BodyHandlers.ofString())
                .thenApply(response -> {
                    if (response.statusCode() != 200) return "Gemini HTTP " + response.statusCode() + "; повторите запрос позже или используйте локальный справочник.";
                    try {
                        JsonArray candidates = JsonParser.parseString(response.body()).getAsJsonObject().getAsJsonArray("candidates");
                        return candidates.get(0).getAsJsonObject().getAsJsonObject("content").getAsJsonArray("parts").get(0).getAsJsonObject().get("text").getAsString();
                    } catch (RuntimeException ex) { return "Gemini вернул пустой или неподдерживаемый ответ."; }
                }).exceptionally(ex -> "Сеть недоступна или истекло время ожидания.")
                .thenApply(answer -> { synchronized (this) { busy = false; if (answer.startsWith("/")) cache.put(prompt, answer); } return answer; });
    }
}
