package dev.aitigarr.commandai;

import com.mojang.brigadier.ParseResults;
import com.mojang.brigadier.exceptions.CommandSyntaxException;
import com.mojang.blaze3d.platform.InputConstants;
import net.fabricmc.api.ClientModInitializer;
import net.fabricmc.fabric.api.client.keybinding.v1.KeyBindingHelper;
import net.fabricmc.fabric.api.client.screen.v1.ScreenEvents;
import net.fabricmc.fabric.api.client.screen.v1.Screens;
import net.fabricmc.fabric.api.client.event.lifecycle.v1.ClientTickEvents;
import net.minecraft.client.KeyMapping;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.components.Button;
import net.minecraft.client.gui.screens.ChatScreen;
import net.minecraft.network.chat.Component;

public final class CommandAI implements ClientModInitializer {
    private static KeyMapping key;

    @Override public void onInitializeClient() {
        key = KeyBindingHelper.registerKeyBinding(new KeyMapping("key.commandai.open", InputConstants.Type.KEYSYM,
                InputConstants.KEY_K, KeyMapping.Category.MISC));
        ClientTickEvents.END_CLIENT_TICK.register(client -> {
            while (key.consumeClick()) if (client.player != null) client.setScreen(new AssistantScreen(client.screen));
        });
        ScreenEvents.AFTER_INIT.register((client, screen, width, height) -> {
            if (screen instanceof ChatScreen) {
                Screens.getButtons(screen).add(Button.builder(Component.literal("ИИ"), b -> client.setScreen(new AssistantScreen(screen)))
                        .bounds(width - 45, height - 40, 36, 20).build());
            }
        });
    }

    static String validate(Minecraft client, String command) {
        if (client.getConnection() == null) return "Нет подключения к миру";
        if (!command.startsWith("/")) return "Команда должна начинаться с /";
        var dispatcher = client.getConnection().getCommands();
        var source = client.getConnection().getSuggestionsProvider();
        ParseResults<?> result = dispatcher.parse(command.substring(1), source);
        if (!result.getReader().canRead() && result.getContext().getCommand() != null)
            return "Синтаксис принят клиентом; сервер может отклонить команду";
        if (!result.getExceptions().isEmpty()) {
            CommandSyntaxException ex = result.getExceptions().values().iterator().next();
            return "Проверка клиента: " + ex.getRawMessage().getString();
        }
        return result.getReader().canRead() ? "Неизвестный аргумент: " + result.getReader().getRemaining() : "Неполная команда";
    }

    static String localCommand(String request) {
        String s = request.toLowerCase(java.util.Locale.ROOT);
        if (s.trim().matches("(?:дай|создай|сделай|дай команду на|дай команду для)?\\s*меч бога(?:\\s*пожалуйста)?"))
            return "/give @s minecraft:netherite_sword[minecraft:enchantments={levels:{'minecraft:sharpness':255,'minecraft:unbreaking':255,'minecraft:fire_aspect':2,'minecraft:looting':3,'minecraft:mending':1}},minecraft:custom_name={text:'Меч Бога',color:'gold',italic:false}]";
        if ((s.contains("тотем") || s.contains("totem"))
                && (s.contains("съес") || s.contains("съедоб") || s.contains("поесть") || s.contains("eat") || s.contains("edible")))
            return "/give @s minecraft:totem_of_undying[minecraft:consumable={consume_seconds:1.6,animation:'eat'},minecraft:food={nutrition:1,saturation:0,can_always_eat:true}]";
        return null;
    }

    static String localHelp(Minecraft client, String request) {
        String s = request.toLowerCase(java.util.Locale.ROOT).trim();
        if (s.equals("execute") || s.equals("/execute")) return "execute: as — исполнитель; at — позиция; if/unless — условие; positioned — координаты; store — запись результата; run — команда.";
        if (s.equals("give") || s.equals("/give")) return "give: /give <цель> <предмет>[компоненты] [количество]. Сервер подскажет доступные предметы и компоненты.";
        return null;
    }

    static String commandContext(Minecraft client, String request) {
        if (client.getConnection() == null) return "Команды сервера недоступны.";
        var dispatcher = client.getConnection().getCommands();
        String names = dispatcher.getRoot().getChildren().stream()
                .map(node -> node.getName()).sorted().collect(java.util.stream.Collectors.joining(", "));
        StringBuilder context = new StringBuilder("Доступные вам корневые команды с подключённого сервера: " + names
                + ". Если нужной команды нет в списке, сообщи о недостатке прав, а не придумывай её.");
        String lower = request.toLowerCase(java.util.Locale.ROOT);
        String hint = (lower.contains("меч") || lower.contains("предмет") || lower.contains("выда") || lower.contains("тотем")) ? "give item" : "";
        if (lower.contains("моб") || lower.contains("призв")) hint += " summon";
        if (lower.contains("услов") || lower.contains("если")) hint += " execute";
        if (lower.contains("эффект") || lower.contains("скорост")) hint += " effect";
        for (var node : dispatcher.getRoot().getChildren()) {
            if (!lower.contains(node.getName()) && !hint.contains(node.getName())) continue;
            var usages = dispatcher.getSmartUsage(node, client.getConnection().getSuggestionsProvider());
            for (String syntax : usages.values()) {
                if (context.length() > 3500) break;
                context.append("\nСинтаксис /" + node.getName() + " " + syntax);
            }
        }
        return context + "\n"
                + " Примеры синтаксиса 1.21.11: /execute as @a at @s if block ~ ~-1 ~ minecraft:gold_block run effect give @s minecraft:speed 5 1 true;"
                + " /give @s minecraft:netherite_sword[minecraft:enchantments={levels:{'minecraft:sharpness':255}}];"
                + " /give @s minecraft:totem_of_undying[minecraft:consumable={consume_seconds:1.6,animation:'eat'},minecraft:food={nutrition:1,saturation:0,can_always_eat:true}].";
    }
}
