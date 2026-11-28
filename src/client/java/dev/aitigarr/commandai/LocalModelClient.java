package dev.aitigarr.commandai;

import com.google.gson.JsonArray;
import com.google.gson.JsonObject;
import com.google.gson.JsonParser;
import net.fabricmc.loader.api.FabricLoader;
import java.io.IOException;
import java.net.*;
import java.net.http.*;
import java.nio.charset.StandardCharsets;
import java.nio.file.*;
import java.time.Duration;
import java.util.*;
import java.util.concurrent.CompletableFuture;
import java.util.function.Consumer;

final class LocalModelClient {
    record Reply(List<String> commands, String explanation, String error) {
        static Reply error(String message) { return new Reply(List.of(), "", message); }
    }

    private static final URI SERVER = URI.create("http://127.0.0.1:19341");
    private final Path home = FabricLoader.getInstance().getConfigDir().resolve("commandai");
    // Never use the machine's HTTP proxy: inference must remain on this device.
    private final HttpClient client = HttpClient.newBuilder().connectTimeout(Duration.ofSeconds(3))
            .proxy(new ProxySelector() {
                @Override public List<Proxy> select(URI uri) { return List.of(Proxy.NO_PROXY); }
                @Override public void connectFailed(URI uri, SocketAddress address, IOException ex) { }
            }).build();
    private final Map<String, Reply> cache = new LinkedHashMap<>() {
        @Override protected boolean removeEldestEntry(Map.Entry<String, Reply> entry) { return size() > 32; }
    };
    private Process ownedServer;
    private boolean busy;

    synchronized CompletableFuture<Reply> ask(String prompt, Consumer<String> progress) {
        if (cache.containsKey(prompt)) {
            progress.accept("Готово · локальный кеш");
            return CompletableFuture.completedFuture(cache.get(prompt));
        }
        if (busy) return CompletableFuture.completedFuture(Reply.error("Дождитесь завершения предыдущего запроса."));
        busy = true;
        progress.accept("Проверка локальной модели");
        return CompletableFuture.supplyAsync(() -> ready(progress))
                .thenCompose(problem -> problem != null
                        ? CompletableFuture.completedFuture(Reply.error(problem))
                        : generate(prompt, 2048, progress).thenCompose(reply -> {
                            if (!reply.error().equals("MAX_TOKENS")) return CompletableFuture.completedFuture(reply);
                            progress.accept("Повтор: лимит ответа");
                            return generate(prompt, 4096, progress);
                        }))
                .exceptionally(ex -> Reply.error("Локальная модель не ответила: " + ex.getClass().getSimpleName()))
                .thenApply(reply -> {
                    synchronized (this) {
                        busy = false;
                        if (reply.error().isEmpty()) cache.put(prompt, reply);
                    }
                    return reply.error().equals("MAX_TOKENS")
                            ? Reply.error("Модель прервала генерацию. Разделите задачу на части.") : reply;
                });
    }

    private String ready(Consumer<String> progress) {
        if (healthy()) return null;
        Path binary = home.resolve(System.getProperty("os.name").toLowerCase(Locale.ROOT).contains("win")
                ? "llama-server.exe" : "llama-server");
        Path model = home.resolve("model.gguf");
        if (!Files.isRegularFile(model) || !Files.isRegularFile(binary))
            return "Для локальной ИИ нужны config/commandai/model.gguf и llama-server. Установка — в README.";
        try {
            Files.createDirectories(home);
            synchronized (this) {
                if (ownedServer == null || !ownedServer.isAlive()) {
                    progress.accept("Загрузка модели с диска");
                    ownedServer = new ProcessBuilder(binary.toString(), "-m", model.toString(),
                            "--host", "127.0.0.1", "--port", "19341", "-c", "8192")
                            .redirectErrorStream(true).redirectOutput(home.resolve("engine.log").toFile()).start();
                    Process started = ownedServer;
                    Runtime.getRuntime().addShutdownHook(new Thread(started::destroy, "commandai-engine-shutdown"));
                }
            }
            for (int i = 0; i < 120; i++) {
                if (healthy()) return null;
                if (!ownedServer.isAlive()) return "Локальный движок завершился. Проверьте config/commandai/engine.log.";
                Thread.sleep(750);
            }
            return "Загрузка модели заняла больше 90 секунд. Проверьте config/commandai/engine.log.";
        } catch (Exception ex) {
            if (ex instanceof InterruptedException) Thread.currentThread().interrupt();
            return "Не удалось запустить локальную модель: " + ex.getClass().getSimpleName();
        }
    }

    private boolean healthy() {
        try {
            HttpRequest request = HttpRequest.newBuilder(SERVER.resolve("/health"))
                    .timeout(Duration.ofSeconds(2)).GET().build();
            HttpResponse<String> response = client.send(request, HttpResponse.BodyHandlers.ofString());
            return response.statusCode() == 200
                    && JsonParser.parseString(response.body()).getAsJsonObject().get("status").getAsString().equals("ok");
        } catch (Exception ex) { return false; }
    }

    private CompletableFuture<Reply> generate(String prompt, int maxTokens, Consumer<String> progress) {
        JsonArray messages = new JsonArray();
        JsonObject system = new JsonObject();
        system.addProperty("role", "system");
        system.addProperty("content", "You translate natural language into complete Minecraft Java 1.21.11 commands. Reply in the user's language. Use only the game's current syntax. Return JSON with commands (array of complete slash-prefixed commands) and explanation (short string). If the request is impossible or ambiguous, return an empty array and explain. Never replace the requested action with a different one. Use @s for an unspecified target; use item components, not legacy display NBT. Do not execute anything.");
        messages.add(system);
        JsonObject user = new JsonObject();
        user.addProperty("role", "user");
        user.addProperty("content", prompt);
        messages.add(user);
        JsonObject body = new JsonObject();
        body.addProperty("model", "local-model");
        body.add("messages", messages);
        body.addProperty("temperature", 0.1);
        body.addProperty("max_tokens", maxTokens);
        body.addProperty("stream", false);
        JsonObject format = new JsonObject(); format.addProperty("type", "json_object");
        body.add("response_format", format);
        HttpRequest request = HttpRequest.newBuilder(SERVER.resolve("/v1/chat/completions"))
                .timeout(Duration.ofMinutes(3)).header("Content-Type", "application/json")
                .POST(HttpRequest.BodyPublishers.ofString(body.toString(), StandardCharsets.UTF_8)).build();
        progress.accept("Локальная модель формирует ответ");
        return client.sendAsync(request, HttpResponse.BodyHandlers.ofString()).thenApply(response -> {
            if (response.statusCode() != 200) return Reply.error("Локальная модель: HTTP " + response.statusCode());
            progress.accept("Разбор ответа");
            try {
                JsonObject candidate = JsonParser.parseString(response.body()).getAsJsonObject()
                        .getAsJsonArray("choices").get(0).getAsJsonObject();
                if (candidate.get("finish_reason").getAsString().equals("length")) return Reply.error("MAX_TOKENS");
                return parseReply(candidate.getAsJsonObject("message").get("content").getAsString());
            } catch (RuntimeException ex) { return Reply.error("Локальная модель вернула ответ не в формате JSON."); }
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
                if (!command.startsWith("/") || command.contains("\n") || command.contains("\r")
                        || command.length() > 32500 || command.contains("display=") || command.contains("display.Name"))
                    return Reply.error("Модель предложила некорректную команду; ничего не вставлено.");
                commands.add(command);
            }
            return new Reply(List.copyOf(commands), explanation, "");
        } catch (RuntimeException ex) { return Reply.error("Модель вернула неполный ответ; ничего не вставлено."); }
    }
}
