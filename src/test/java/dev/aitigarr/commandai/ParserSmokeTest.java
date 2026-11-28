package dev.aitigarr.commandai;

import com.sun.net.httpserver.HttpServer;
import java.net.InetSocketAddress;
import java.net.URI;
import java.time.Duration;
import java.util.concurrent.TimeUnit;

public final class ParserSmokeTest {
    public static void main(String[] args) throws Exception {
        assertCommand("дай команду чтобы съесть тотем", "consumable");
        assertCommand("меч бога", "minecraft:enchantments={'minecraft:sharpness':255");
        assertGenerated("выдай алмаз", "/give @s minecraft:diamond");
        assertGenerated("призови зомби", "/summon minecraft:zombie ~ ~ ~");
        assertGenerated("дождь", "/weather rain");
        assertGenerated("дай 5 уровней опыта", "/experience add @s 5 levels");
        assertGenerated("убери дождь", "/weather clear");
        assertGenerated("убей всех зомби", "/kill @e[type=minecraft:zombie]");
        assertGenerated("телепортируй игрока на 10 64 10", "/tp @s 10 64 10");
        assertMissing("телепортируй меня");
        assertMissing("заполни область камнем");
        assertMissing("убей");
        assertMissing("нарисуй замок");
        String longCommand = "/give @s minecraft:stick[" + "a".repeat(2200) + "]";
        var parsed = GeminiClient.parseReply("{\"commands\":[\"" + longCommand + "\",\"/say ok\"],\"explanation\":\"ok\"}");
        if (!parsed.error().isEmpty() || parsed.commands().size() != 2 || !parsed.commands().get(0).equals(longCommand))
            throw new AssertionError("Commands truncated");
        if (GeminiClient.parseReply("{\"commands\":[").error().isEmpty()) throw new AssertionError("Partial JSON accepted");
        if (GeminiClient.parseApiResponse("{\"candidates\":[]}").error().isEmpty()) throw new AssertionError("Empty response accepted");
        testTimeoutRecovery();
    }
    private static void testTimeoutRecovery() throws Exception {
        HttpServer server = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
        server.createContext("/slow", exchange -> {
            try { Thread.sleep(900); } catch (InterruptedException ignored) { }
            try { exchange.sendResponseHeaders(503, -1); } catch (Exception ignored) { }
            exchange.close();
        });
        server.start();
        try {
            var api = new GeminiClient("test", URI.create("http://127.0.0.1:" + server.getAddress().getPort() + "/slow"), Duration.ofMillis(150));
            var reply = api.ask("test", stage -> {}).get(5, TimeUnit.SECONDS);
            if (reply.error().isEmpty()) throw new AssertionError("Timed-out request accepted");
            var next = api.ask("again", stage -> {}).get(5, TimeUnit.SECONDS);
            if (next.error().contains("Предыдущий запрос")) throw new AssertionError("Busy flag stuck after timeout");
        } finally { server.stop(0); }
    }
    private static void assertCommand(String request, String fragment) {
        if (CommandAI.localCommand(request) == null || !CommandAI.localCommand(request).contains(fragment))
            throw new AssertionError(request);
    }
    private static void assertGenerated(String request, String expected) {
        var result = OfflineCommands.generate(request, null);
        if (result.commands().size() != 1 || !result.commands().get(0).equals(expected))
            throw new AssertionError(request + " produced " + result.commands());
    }
    private static void assertMissing(String request) {
        if (!OfflineCommands.generate(request, null).commands().isEmpty())
            throw new AssertionError("Unsafe guess for: " + request);
    }
}
