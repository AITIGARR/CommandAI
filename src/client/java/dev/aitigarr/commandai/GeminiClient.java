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
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Duration;
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.function.Consumer;
import net.fabricmc.loader.api.FabricLoader;

/** All network work runs away from Minecraft's render thread and has a fixed deadline. */
final class GeminiClient {
    record Reply(List<String> commands, String explanation, String error) {
        static Reply error(String message) { return new Reply(List.of(), "", message); }
    }
    private static final URI ENDPOINT = URI.create("https://generativelanguage.googleapis.com/v1beta/models/gemini-3.5-flash-lite:generateContent");
    private static final ExecutorService WORKERS = Executors.newSingleThreadExecutor(r -> {
        Thread thread = new Thread(r, "CommandAI-Gemini");
        thread.setDaemon(true);
        return thread;
    });
    private final HttpClient http;
    private final URI endpoint;
    private final Duration requestTimeout;
    private final String key;
    private final AtomicBoolean busy = new AtomicBoolean();

    GeminiClient() { this(loadKey(), ENDPOINT, Duration.ofSeconds(15)); }
    GeminiClient(String key, URI endpoint, Duration requestTimeout) {
        this.key = key.trim(); this.endpoint = endpoint; this.requestTimeout = requestTimeout;
        this.http = HttpClient.newBuilder().connectTimeout(Duration.ofSeconds(6)).build();
    }
    boolean configured() { return !key.isBlank(); }

    CompletableFuture<Reply> ask(String request, Consumer<String> stage) {
        if (!configured()) return CompletableFuture.completedFuture(Reply.error("Укажите Gemini API-ключ в config/commandai/gemini.key и перезапустите игру."));
        if (!busy.compareAndSet(false, true))
            return CompletableFuture.completedFuture(Reply.error("Предыдущий запрос ещё выполняется."));
        CompletableFuture<Reply> result;
        try {
            result = CompletableFuture.supplyAsync(() -> {
                try { return requestWithRetry(request, stage); }
                finally { busy.set(false); }
            }, WORKERS);
        } catch (RuntimeException ex) {
            busy.set(false);
            return CompletableFuture.completedFuture(Reply.error("Не удалось запустить сетевой запрос."));
        }
        // This bounds the UI even if the HTTP implementation does not respect its per-request timeout.
        return result.completeOnTimeout(Reply.error("Gemini не ответил за 36 секунд. Повторите запрос."), 36, java.util.concurrent.TimeUnit.SECONDS);
    }

    private Reply requestWithRetry(String request, Consumer<String> stage) {
        for (int attempt = 0; attempt < 2; attempt++) {
            stage.accept(attempt == 0 ? "Ожидание ответа Gemini" : "Повтор после временной ошибки");
            try {
                JsonObject body = body(request);
                HttpRequest httpRequest = HttpRequest.newBuilder(endpoint).timeout(requestTimeout)
                        .header("Content-Type", "application/json")
                        .header("x-goog-api-key", key)
                        .POST(HttpRequest.BodyPublishers.ofString(body.toString())).build();
                HttpResponse<String> response = http.send(httpRequest, HttpResponse.BodyHandlers.ofString(StandardCharsets.UTF_8));
                int code = response.statusCode();
                if (code == 200) return parseApiResponse(response.body());
                if (code == 401 || code == 403) return Reply.error("Gemini отклонил API-ключ или доступ к модели (HTTP " + code + ").");
                if (code == 404) return Reply.error("Модель Gemini недоступна для этого ключа (HTTP 404).");
                if (code == 429) return Reply.error("Лимит Gemini исчерпан (HTTP 429). Проверьте квоту и повторите позже.");
                if (code != 502 && code != 503 && code != 504) return Reply.error("Gemini HTTP " + code + ".");
                if (attempt == 1) return Reply.error("Gemini временно недоступен (HTTP " + code + ").");
            } catch (java.net.http.HttpTimeoutException ex) {
                if (attempt == 1) return Reply.error("Gemini не ответил вовремя. Проверьте сеть и повторите запрос.");
            } catch (InterruptedException ex) {
                Thread.currentThread().interrupt();
                return Reply.error("Запрос отменён.");
            } catch (Exception ex) {
                if (attempt == 1) return Reply.error("Не удалось подключиться к Gemini. Проверьте интернет.");
            }
            try { Thread.sleep(800); }
            catch (InterruptedException ex) { Thread.currentThread().interrupt(); return Reply.error("Запрос отменён."); }
        }
        return Reply.error("Gemini временно недоступен.");
    }

    private static JsonObject body(String request) {
        JsonObject part = new JsonObject();
        part.addProperty("text", "Составь команды Minecraft Java 1.21.11 точно по заданию. Верни JSON: commands — массив полных строк с /, explanation — краткое пояснение. Не придумывай доступные права, предметы и свойства. Для сложного предмета используй компоненты 1.21.11; зачарования: enchantments={'minecraft:sharpness':5}, без поля levels. Для шалкера используй container=[{slot:0,item:{id:'minecraft:diamond',count:1}}]. Если задание невозможно или неоднозначно, верни пустой массив и объясни. Не заменяй съедобный тотем эффектом лечения. Ответ без Markdown. Задание и команды сервера:\n" + request);
        JsonArray parts = new JsonArray(); parts.add(part);
        JsonObject content = new JsonObject(); content.add("parts", parts);
        JsonArray contents = new JsonArray(); contents.add(content);
        JsonObject body = new JsonObject(); body.add("contents", contents);
        JsonObject config = new JsonObject();
        config.addProperty("temperature", 0.1);
        config.addProperty("maxOutputTokens", 8192);
        config.addProperty("responseMimeType", "application/json");
        body.add("generationConfig", config);
        return body;
    }

    static Reply parseApiResponse(String json) {
        try {
            JsonObject root = JsonParser.parseString(json).getAsJsonObject();
            JsonArray candidates = root.getAsJsonArray("candidates");
            if (candidates == null || candidates.size() == 0) return Reply.error("Gemini не вернул ответ. Возможно, запрос отклонён фильтром.");
            JsonObject candidate = candidates.get(0).getAsJsonObject();
            String reason = candidate.has("finishReason") ? candidate.get("finishReason").getAsString() : "UNKNOWN";
            if (reason.equals("MAX_TOKENS")) return Reply.error("Ответ Gemini слишком длинный. Разбейте запрос на части.");
            if (!reason.equals("STOP")) return Reply.error("Gemini прервал ответ: " + reason);
            JsonArray parts = candidate.getAsJsonObject("content").getAsJsonArray("parts");
            StringBuilder content = new StringBuilder();
            for (var part : parts) if (part.getAsJsonObject().has("text")) content.append(part.getAsJsonObject().get("text").getAsString());
            return parseReply(content.toString());
        } catch (RuntimeException ex) { return Reply.error("Gemini вернул ответ в неожиданном формате."); }
    }

    static Reply parseReply(String json) {
        try {
            JsonObject root = JsonParser.parseString(json).getAsJsonObject();
            String explanation = root.has("explanation") ? root.get("explanation").getAsString() : "";
            JsonArray items = root.getAsJsonArray("commands");
            if (items == null || items.size() > 16) return Reply.error("Неверное количество команд в ответе.");
            List<String> commands = new ArrayList<>();
            for (var item : items) {
                String command = item.getAsString().trim();
                if (!command.startsWith("/") || command.contains("\n") || command.contains("\r") || command.length() > 32500)
                    return Reply.error("Неполная или слишком длинная команда; ничего не вставлено.");
                commands.add(command);
            }
            return new Reply(List.copyOf(commands), explanation, "");
        } catch (RuntimeException ex) { return Reply.error("Gemini вернул неполный JSON; ничего не вставлено."); }
    }

    private static String loadKey() {
        try {
            Path path = FabricLoader.getInstance().getConfigDir().resolve("commandai/gemini.key");
            if (Files.isRegularFile(path)) return Files.readString(path, StandardCharsets.UTF_8).trim();
        } catch (Exception ignored) { }
        try (InputStream in = GeminiClient.class.getResourceAsStream("/commandai.key")) {
            if (in != null) return new String(in.readAllBytes(), StandardCharsets.UTF_8).trim();
        } catch (Exception ignored) { }
        return "";
    }
}
