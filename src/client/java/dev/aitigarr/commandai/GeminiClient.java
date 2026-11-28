package dev.aitigarr.commandai;

import com.google.gson.JsonArray;
import com.google.gson.JsonObject;
import com.google.gson.JsonParser;
import net.fabricmc.loader.api.FabricLoader;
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
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.concurrent.CompletableFuture;
import java.util.function.Consumer;

final class GeminiClient {
    record Reply(List<String> commands, String explanation, String error) {
        static Reply error(String message) { return new Reply(List.of(), "", message); }
    }

    private final HttpClient client = HttpClient.newBuilder().connectTimeout(Duration.ofSeconds(8)).build();
    private final Map<String, Reply> cache = new LinkedHashMap<>() {
        @Override protected boolean removeEldestEntry(Map.Entry<String, Reply> entry) { return size() > 32; }
    };
    private final String key;
    private boolean busy;

    GeminiClient() {
        String loaded = "";
        try (InputStream in = GeminiClient.class.getResourceAsStream("/commandai.key")) {
            if (in != null) loaded = new String(in.readAllBytes(), StandardCharsets.UTF_8).trim();
        } catch (Exception ignored) { }
        if (loaded.isEmpty()) {
            try {
                Path localKey = FabricLoader.getInstance().getConfigDir().resolve("commandai.key");
                if (Files.isRegularFile(localKey)) loaded = Files.readString(localKey, StandardCharsets.UTF_8).trim();
            } catch (Exception ignored) { }
        }
        key = loaded;
    }

    synchronized CompletableFuture<Reply> ask(String prompt, Consumer<String> progress) {
        if (key.isEmpty()) return CompletableFuture.completedFuture(Reply.error("Ключ не встроен; локальная справка доступна."));
        if (cache.containsKey(prompt)) { progress.accept("Готово · кеш"); return CompletableFuture.completedFuture(cache.get(prompt)); }
        if (busy) return CompletableFuture.completedFuture(Reply.error("Дождитесь завершения предыдущего запроса."));
        busy = true;
        progress.accept("Подготовка запроса");
        return generate(prompt, 4096, progress).thenCompose(reply -> {
                if (!reply.error().equals("MAX_TOKENS")) return CompletableFuture.completedFuture(reply);
                progress.accept("Повтор: лимит ответа");
                return generate(prompt, 8192, progress);
            })
                .exceptionally(ex -> Reply.error("Сеть недоступна или истекло время ожидания."))
                .thenApply(reply -> {
                    synchronized (this) {
                        busy = false;
                        if (reply.error().isEmpty()) cache.put(prompt, reply);
                    }
                    return reply.error().equals("MAX_TOKENS")
                            ? Reply.error("Ответ слишком длинный. Разбейте задачу на несколько команд или функцию датапака.") : reply;
                });
    }

    private CompletableFuture<Reply> generate(String prompt, int outputTokens, Consumer<String> progress) {
        JsonObject part = new JsonObject();
        part.addProperty("text", "Minecraft Java 1.21.11, vanilla. Answer in the request's language. Return only JSON with keys commands (array of COMPLETE slash-prefixed commands) and explanation (short string). If no valid command exists, use empty array and explain why. If one command is insufficient, return multiple complete commands; never output a partial command. Preserve the user's requested action exactly. For an edible item use consumable and food components, not an unrelated healing effect. For item enchantments use 1.21.11 item components, not legacy tag NBT. Correct example: /give @s minecraft:netherite_sword[minecraft:enchantments={levels:{'minecraft:sharpness':255}},minecraft:custom_name={text:'Меч Бога',color:'gold',italic:false}]. Never use display= or display.Name, which are legacy NBT. Use @s when the target is unspecified. Do not add markdown. Request: " + prompt);
        JsonArray parts = new JsonArray(); parts.add(part);
        JsonObject content = new JsonObject(); content.add("parts", parts);
        JsonArray contents = new JsonArray(); contents.add(content);
        JsonObject body = new JsonObject(); body.add("contents", contents);
        JsonObject config = new JsonObject();
        config.addProperty("temperature", 0.1);
        config.addProperty("maxOutputTokens", outputTokens);
        config.addProperty("responseMimeType", "application/json");
        JsonObject thinking = new JsonObject(); thinking.addProperty("thinkingLevel", "MINIMAL");
        config.add("thinkingConfig", thinking);
        body.add("generationConfig", config);
        progress.accept("Отправка в Gemini");
        HttpRequest request = HttpRequest.newBuilder(URI.create("https://generativelanguage.googleapis.com/v1beta/models/gemini-3.1-flash-lite:generateContent"))
                .timeout(Duration.ofSeconds(35)).header("Content-Type", "application/json")
                .header("x-goog-api-key", key).POST(HttpRequest.BodyPublishers.ofString(body.toString())).build();
        CompletableFuture<HttpResponse<String>> pending = client.sendAsync(request, HttpResponse.BodyHandlers.ofString());
        progress.accept("Ожидание ответа Gemini");
        return pending.thenApply(response -> {
            progress.accept("Ответ получен");
            if (response.statusCode() != 200)
                return Reply.error("Gemini HTTP " + response.statusCode() + "; повторите запрос позже.");
            try {
                JsonObject candidate = JsonParser.parseString(response.body()).getAsJsonObject()
                        .getAsJsonArray("candidates").get(0).getAsJsonObject();
                String reason = candidate.get("finishReason").getAsString();
                if (reason.equals("MAX_TOKENS")) return Reply.error(reason);
                if (!reason.equals("STOP")) return Reply.error("Gemini не завершил ответ: " + reason);
                StringBuilder text = new StringBuilder();
                candidate.getAsJsonObject("content").getAsJsonArray("parts").forEach(p -> {
                    if (p.getAsJsonObject().has("text")) text.append(p.getAsJsonObject().get("text").getAsString());
                });
                progress.accept("Разбор ответа");
                return parseReply(text.toString());
            } catch (RuntimeException ex) { return Reply.error("Gemini вернул ответ в неожиданном формате."); }
        });
    }

    static Reply parseReply(String json) {
        try {
            JsonObject root = JsonParser.parseString(json).getAsJsonObject();
            String explanation = root.get("explanation").getAsString();
            JsonArray items = root.getAsJsonArray("commands");
            if (items.size() > 16) return Reply.error("Слишком много команд; разделите запрос.");
            List<String> commands = new ArrayList<>();
            for (var item : items) {
                String command = item.getAsString().trim();
                if (!command.startsWith("/") || command.contains("\n") || command.contains("\r") || command.length() > 32500
                        || command.contains("display=") || command.contains("display.Name"))
                    return Reply.error("Некорректная или слишком длинная команда в ответе; ничего не вставлено.");
                commands.add(command);
            }
            return new Reply(List.copyOf(commands), explanation, "");
        } catch (RuntimeException ex) { return Reply.error("Gemini вернул неполный список команд; ничего не вставлено."); }
    }
}
