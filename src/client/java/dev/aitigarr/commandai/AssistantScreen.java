package dev.aitigarr.commandai;

import net.minecraft.client.gui.GuiGraphics;
import net.minecraft.client.gui.components.Button;
import net.minecraft.client.gui.components.EditBox;
import net.minecraft.client.gui.screens.ChatScreen;
import net.minecraft.client.gui.screens.Screen;
import net.minecraft.network.chat.Component;
import java.util.List;

final class AssistantScreen extends Screen {
    private final Screen previous;
    private EditBox prompt;
    private EditBox command;
    private String answer = "Опишите задачу или вставьте команду для проверки.";
    private String status = "Готов к запросу";

    AssistantScreen(Screen previous) { super(Component.literal("CommandAI")); this.previous = previous; }

    @Override protected void init() {
        int left = Math.max(10, width / 2 - 180), w = Math.min(360, width - 20);
        prompt = new EditBox(font, left, height / 2 - 80, w, 20, Component.literal("Задание"));
        prompt.setMaxLength(1024); prompt.setHint(Component.literal("Что должна сделать команда?")); addRenderableWidget(prompt);
        command = new EditBox(font, left, height / 2 + 22, w, 20, Component.literal("Команда"));
        command.setMaxLength(32500); command.setHint(Component.literal("Команда для проверки и вставки")); addRenderableWidget(command);
        addRenderableWidget(Button.builder(Component.literal("Составить"), b -> ask()).bounds(left, height / 2 - 55, 98, 20).build());
        addRenderableWidget(Button.builder(Component.literal("Вставить"), b -> {
            if (command.getValue().startsWith("/")) minecraft.setScreen(new ChatScreen(command.getValue(), false));
        }).bounds(left, height / 2 + 49, 85, 20).build());
        addRenderableWidget(Button.builder(Component.literal("Копировать"), b -> minecraft.keyboardHandler.setClipboard(command.getValue()))
                .bounds(left + 90, height / 2 + 49, 100, 20).build());
        addRenderableWidget(Button.builder(Component.literal("Проверить"), b -> answer = CommandAI.validate(minecraft, command.getValue()))
                .bounds(left + 195, height / 2 + 49, 95, 20).build());
        setInitialFocus(prompt);
    }

    private void ask() {
        String task = prompt.getValue().trim();
        if (task.isEmpty()) return;
        command.setValue("");
        String local = CommandAI.localHelp(minecraft, task);
        if (local != null) { status = "Справка"; answer = local; return; }
        status = "Составление команды";
        var reply = OfflineCommands.generate(task, minecraft);
        answer = reply.explanation();
        for (String candidate : reply.commands()) {
            if (minecraft.getConnection() != null) {
                String validation = CommandAI.validate(minecraft, candidate);
                if (!validation.startsWith("Синтаксис принят")) {
                    status = "Ошибка проверки";
                    answer = "Команда не прошла проверку: " + validation;
                    return;
                }
            }
        }
        if (!reply.commands().isEmpty()) command.setValue(reply.commands().get(0));
        status = reply.commands().isEmpty() ? "Нужны подробности" : "Готово";
    }

    @Override public void render(GuiGraphics graphics, int mouseX, int mouseY, float delta) {
        super.render(graphics, mouseX, mouseY, delta);
        int left = Math.max(10, width / 2 - 180), top = height / 2 - 106;
        graphics.drawString(font, title, left, top, 0xFFFFFF);
        graphics.drawString(font, status, left, top + 12, 0xA8DADC);
        int y = height / 2 - 30;
        for (var line : font.split(Component.literal(answer), Math.min(360, width - 20))) {
            if (y >= height / 2 + 15) break;
            graphics.drawString(font, line, left, y, 0xEEEEEE); y += 10;
        }
    }

    @Override public void onClose() { minecraft.setScreen(previous); }
}
