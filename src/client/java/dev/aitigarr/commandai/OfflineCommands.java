package dev.aitigarr.commandai;

import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import net.minecraft.client.Minecraft;

/** Tiny trained intent model plus deterministic argument extraction and syntax checks. */
final class OfflineCommands {
    record Result(List<String> commands, String explanation) {}

    static Result generate(String request, Minecraft client) {
        String input = request.trim();
        String s = input.toLowerCase(Locale.ROOT);
        if (input.startsWith("/")) return new Result(List.of(input), "Проверяю введённую команду.");
        String template = CommandAI.localCommand(input);
        if (template != null) return new Result(List.of(template), "Готовый шаблон. Проверьте результат перед выполнением.");
        String player = selector(s), position = coords(s);
        String root = null, command = null;
        String intent = IntentModel.classify(s);
        if (intent.equals("give")) {
            root = "give";
            String item = item(s);
            if (item != null) command = "/give " + player + " " + item + amount(s);
        } else if (intent.equals("summon")) {
            root = "summon";
            String mob = mob(s);
            if (mob != null) command = "/summon " + mob + " " + position;
        } else if (intent.equals("tp")) {
            root = "tp";
            if (hasCoords(s)) command = "/tp " + player + " " + position;
        } else if (intent.equals("effect")) {
            root = "effect";
            String effect = effect(s);
            if (effect != null) command = "/effect give " + player + " " + effect + " " + duration(s) + " " + amplifier(s);
        } else if (intent.equals("setblock")) {
            root = "setblock";
            String block = item(s);
            if (block != null && hasCoords(s)) command = "/setblock " + position + " " + block;
        } else if (intent.equals("fill")) {
            root = "fill";
            String block = item(s);
            if (block != null && coordinateTriples(s).size() >= 2)
                command = "/fill " + coordinateTriples(s).get(0) + " " + coordinateTriples(s).get(1) + " " + block;
        } else if (intent.equals("time")) {
            root = "time";
            if (has(s, "ночь", "night", "день", "day"))
                command = "/time set " + (has(s, "ночь", "night") ? "night" : "day");
        } else if (intent.equals("weather")) {
            root = "weather";
            if (has(s, "ясно", "солн", "clear", "дожд", "rain", "гроз", "thunder"))
                command = "/weather " + (has(s, "убери", "выключи", "прекрати", "stop") ? "clear" : has(s, "гроз", "thunder") ? "thunder" : has(s, "дожд", "rain") ? "rain" : "clear");
        } else if (intent.equals("gamemode")) {
            root = "gamemode";
            if (has(s, "креатив", "creative", "приключ", "adventure", "наблюдат", "spectator", "выжива", "survival"))
                command = "/gamemode " + (has(s, "креатив", "creative") ? "creative" : has(s, "приключ", "adventure") ? "adventure" : has(s, "наблюдат", "spectator") ? "spectator" : "survival") + " " + player;
        } else if (intent.equals("clear")) {
            root = "clear"; command = "/clear " + player;
        } else if (intent.equals("kill")) {
            root = "kill";
            String targetMob = mob(s);
            command = targetMob != null ? "/kill @e[type=" + targetMob + "]" : (has(s, "меня", "себя", "@s") || !player.equals("@s") ? "/kill " + player : null);
        } else if (intent.equals("experience")) {
            root = "experience"; command = "/experience add " + player + " " + number(s, 10) + " levels";
        } else if (intent.equals("say")) {
            root = "say"; command = "/say " + input.replaceFirst("(?iu)^\\s*(?:скажи|say)\\s+", "");
        }
        if (command == null) return new Result(List.of(), "Не могу надёжно составить эту команду из описания. Напишите точный предмет, сущность, эффект или начните с / — я проверю синтаксис. Доступные корни: " + roots(client));
        if (client != null && client.getConnection() != null && client.getConnection().getCommands().getRoot().getChild(root) == null)
            return new Result(List.of(), "Команда /" + root + " недоступна с вашими правами на этом сервере.");
        return new Result(List.of(command), "Проверьте цель и координаты перед выполнением.");
    }

    private static String roots(Minecraft client) {
        if (client == null || client.getConnection() == null) return "подключитесь к миру";
        List<String> names = new ArrayList<>();
        client.getConnection().getCommands().getRoot().getChildren().forEach(node -> names.add(node.getName()));
        names.sort(String::compareTo);
        return String.join(", ", names);
    }

    private static boolean has(String s, String... terms) {
        for (String t : terms) if (s.contains(t)) return true;
        return false;
    }
    private static String selector(String s) {
        if (has(s, "всем игрок", "всем ", "@a")) return "@a";
        if (has(s, "ближайш", "@p")) return "@p";
        if (has(s, "всем сущност", "@e")) return "@e";
        var m = java.util.regex.Pattern.compile("(?iu)(?:игроку|игрока|для игрока)\\s+([a-z0-9_]{3,16})").matcher(s);
        return m.find() ? m.group(1) : "@s";
    }
    private static java.util.List<String> coordinateTriples(String s) {
        var m = java.util.regex.Pattern.compile("(?<![\\w.~-])(-?\\d{1,8}|~(?:-?\\d{1,8})?)\\s+(-?\\d{1,8}|~(?:-?\\d{1,8})?)\\s+(-?\\d{1,8}|~(?:-?\\d{1,8})?)(?![\\w.])").matcher(s);
        java.util.List<String> found = new java.util.ArrayList<>();
        while (m.find()) found.add(m.group(1) + " " + m.group(2) + " " + m.group(3));
        return found;
    }
    private static boolean hasCoords(String s) { return !coordinateTriples(s).isEmpty(); }
    private static String coords(String s) {
        var triples = coordinateTriples(s);
        return triples.isEmpty() ? "~ ~ ~" : triples.get(0);
    }
    private static String item(String s) {
        String[][] pairs = {{"незеритовый меч", "netherite_sword"}, {"незеритового меч", "netherite_sword"}, {"алмазный меч", "diamond_sword"}, {"алмазного меч", "diamond_sword"}, {"алмазный блок", "diamond_block"}, {"алмазн блок", "diamond_block"}, {"блок команд", "command_block"}, {"тотем", "totem_of_undying"}, {"незерит", "netherite_ingot"}, {"алмаз", "diamond"}, {"изумруд", "emerald"}, {"золот морков", "golden_carrot"}, {"яблок", "apple"}, {"камень", "stone"}, {"земл", "dirt"}, {"бедрок", "bedrock"}, {"тнт", "tnt"}, {"динамит", "tnt"}, {"меч", "iron_sword"}};
        for (String[] p : pairs) if (s.contains(p[0])) return "minecraft:" + p[1];
        var m = java.util.regex.Pattern.compile("(?:minecraft:)[a-z0-9_]+(?:\\[[^\\n]*\\])?").matcher(s);
        return m.find() ? m.group() : null;
    }
    private static String mob(String s) {
        String[][] pairs = {{"зомби", "zombie"}, {"крипера", "creeper"}, {"крипер", "creeper"}, {"скелет", "skeleton"}, {"визер", "wither"}, {"дракон", "ender_dragon"}, {"житель", "villager"}, {"коров", "cow"}, {"кошк", "cat"}, {"волк", "wolf"}, {"пиглин", "piglin"}, {"warden", "warden"}};
        for (String[] p : pairs) if (s.contains(p[0])) return "minecraft:" + p[1];
        var m = java.util.regex.Pattern.compile("minecraft:[a-z0-9_]+").matcher(s);
        return m.find() ? m.group() : null;
    }
    private static String effect(String s) {
        if (has(s, "скорост", "speed")) return "minecraft:speed";
        if (has(s, "регенерац", "regeneration")) return "minecraft:regeneration";
        if (has(s, "невидим", "invisibility")) return "minecraft:invisibility";
        if (has(s, "силу", "strength")) return "minecraft:strength";
        var m = java.util.regex.Pattern.compile("minecraft:[a-z0-9_]+").matcher(s);
        return m.find() ? m.group() : null;
    }
    private static int number(String s, int fallback) {
        var m = java.util.regex.Pattern.compile("(?<![\\w.-])([1-9]\\d{0,4})(?![\\w.])").matcher(s);
        return m.find() ? Integer.parseInt(m.group(1)) : fallback;
    }
    private static String amount(String s) {
        int n = number(s, 1);
        return n == 1 ? "" : " " + Math.min(n, 2304);
    }
    private static int duration(String s) { return number(s, 30); }
    private static int amplifier(String s) { return has(s, "уровень 2", "ii", " ii") ? 1 : 0; }
}
