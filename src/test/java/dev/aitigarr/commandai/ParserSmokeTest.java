package dev.aitigarr.commandai;

import com.google.gson.JsonArray;
import com.google.gson.JsonObject;

public final class ParserSmokeTest {
    public static void main(String[] args) {
        String longCommand = "/give @s minecraft:stick[" + "a".repeat(2200) + "]";
        JsonArray commands = new JsonArray();
        commands.add(longCommand);
        commands.add("/say second command");
        JsonObject response = new JsonObject();
        response.add("commands", commands);
        response.addProperty("explanation", "ok");
        var parsed = LocalModelClient.parseReply(response.toString());
        if (!parsed.error().isEmpty() || parsed.commands().size() != 2 || !parsed.commands().get(0).equals(longCommand))
            throw new AssertionError("Long or multiple commands were truncated");
        if (LocalModelClient.parseReply("{\"commands\":[").error().isEmpty())
            throw new AssertionError("Partial JSON was accepted");
        if (CommandAI.localCommand("дай команду чтобы съесть тотем") == null
                || !CommandAI.localCommand("дай команду чтобы съесть тотем").contains("consumable"))
            throw new AssertionError("Edible totem template missing");
        if (CommandAI.localCommand("меч бога") == null
                || !CommandAI.localCommand("меч бога").contains("custom_name="))
            throw new AssertionError("Sword template missing");
    }
}
