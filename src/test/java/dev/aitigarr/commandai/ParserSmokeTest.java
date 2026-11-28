package dev.aitigarr.commandai;

public final class ParserSmokeTest {
    public static void main(String[] args) {
        assertCommand("дай команду чтобы съесть тотем", "consumable");
        assertCommand("меч бога", "custom_name=");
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
        if (!OfflineCommands.generate("нарисуй замок", null).commands().isEmpty())
            throw new AssertionError("Unknown requests must not produce invented commands");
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
