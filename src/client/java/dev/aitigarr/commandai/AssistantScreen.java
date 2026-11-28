package dev.aitigarr.commandai;

import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.GuiGraphics;
import net.minecraft.client.gui.components.Button;
import net.minecraft.client.gui.components.EditBox;
import net.minecraft.client.gui.screens.ChatScreen;
import net.minecraft.client.gui.screens.Screen;
import net.minecraft.network.chat.Component;
import java.util.List;

final class AssistantScreen extends Screen {
    private static final GeminiClient API = new GeminiClient();
    private final Screen previous;
    private EditBox prompt;
    private EditBox command;
    private String answer = "Опишите задачу или введите execute/give для локальной справки.";
    private List<String> commands = List.of();
    private int selected;
    private boolean loading;

    AssistantScreen(Screen previous) { super(Component.literal("CommandAI")); this.previous = previous; }

    @Override protected void init() {
        int left = Math.max(10, width / 2 - 180), w = Math.min(360, width - 20);
        prompt = new EditBox(font, left, height / 2 - 80, w, 20, Component.literal("Задание"));
        prompt.setMaxLength(1024); prompt.setHint(Component.literal("Что должна сделать команда?")); addRenderableWidget(prompt);
        command = new EditBox(font, left, height / 2 + 22, w, 20, Component.literal("Команда"));
        command.setMaxLength(32500); command.setHint(Component.literal("Команда для проверки и вставки")); addRenderableWidget(command);
        addRenderableWidget(Button.builder(Component.literal("Спросить ИИ"), b -> ask()).bounds(left, height / 2 - 55, 98, 20).build());
        addRenderableWidget(Button.builder(Component.literal("Вставить"), b -> {
            if (command.getValue().startsWith("/")) minecraft.setScreen(new ChatScreen(command.getValue(), false));
        }).bounds(left, height / 2 + 49, 85, 20).build());
        addRenderableWidget(Button.builder(Component.literal("Копировать"), b -> minecraft.keyboardHandler.setClipboard(command.getValue()))
                .bounds(left + 90, height / 2 + 49, 100, 20).build());
        addRenderableWidget(Button.builder(Component.literal("Проверить"), b -> answer = CommandAI.validate(minecraft, command.getValue()))
                .bounds(left + 195, height / 2 + 49, 95, 20).build());
        addRenderableWidget(Button.builder(Component.literal("Следующая"), b -> {
            if (!commands.isEmpty()) {
                selected = (selected + 1) % commands.size();
                command.setValue(commands.get(selected));
                answer = "Команда " + (selected + 1) + " из " + commands.size() + ". " + CommandAI.validate(minecraft, command.getValue());
            }
        }).bounds(left + 295, height / 2 + 49, 65, 20).build());
        setInitialFocus(prompt);
    }

    private void ask() {
        String task = prompt.getValue().trim();
        if (loading || task.isEmpty()) return;
        commands = List.of();
        command.setValue("");
        String template = CommandAI.localCommand(task);
        if (template != null) {
            commands = List.of(template);
            command.setValue(template);
            answer = task.toLowerCase(java.util.Locale.ROOT).contains("меч бога")
                    ? "Выдан незеритовый меч с чарами и именем." : "Выдан съедобный тотем: используйте его правой кнопкой. Обычный тотем не меняется.";
            return;
        }
        String local = CommandAI.localHelp(minecraft, task);
        if (local != null) { answer = local; return; }
        loading = true; answer = "Генерация…";
        API.ask(task).thenAccept(reply -> Minecraft.getInstance().execute(() -> showReply(task, reply, false)));
    }

    private void showReply(String task, GeminiClient.Reply reply, boolean retried) {
            loading = false;
            if (minecraft.screen != this) return;
            if (!reply.error().isEmpty()) { answer = reply.error(); return; }
            for (String candidate : reply.commands()) {
                String root = candidate.substring(1).split(" ", 2)[0];
                if (minecraft.getConnection() != null && minecraft.getConnection().getCommands().getRoot().getChild(root) != null) {
                    String validation = CommandAI.validate(minecraft, candidate);
                    if (!validation.startsWith("Синтаксис принят")) {
                        if (!retried) {
                            loading = true;
                            answer = "Исправляю синтаксис…";
                            API.ask(task + "\nИсправь предыдущую команду, клиент обнаружил: " + validation + "\nКоманда: " + candidate)
                                    .thenAccept(fixed -> Minecraft.getInstance().execute(() -> showReply(task, fixed, true)));
                        } else answer = "Команда не прошла проверку: " + validation;
                        return;
                    }
                }
            }
            commands = reply.commands();
            selected = 0;
            if (!commands.isEmpty()) command.setValue(commands.get(0));
            answer = reply.explanation();
            if (commands.size() > 1) answer += " Команда 1 из " + commands.size() + " (кнопка «Следующая»).";
    }

    @Override public void render(GuiGraphics graphics, int mouseX, int mouseY, float delta) {
        super.render(graphics, mouseX, mouseY, delta);
        int left = Math.max(10, width / 2 - 180), top = height / 2 - 106;
        graphics.drawString(font, title, left, top, 0xFFFFFF);
        int y = height / 2 - 30;
        for (var line : font.split(Component.literal(answer), Math.min(360, width - 20))) {
            if (y >= height / 2 + 15) break;
            graphics.drawString(font, line, left, y, 0xEEEEEE); y += 10;
        }
    }

    @Override public void onClose() { minecraft.setScreen(previous); }
}
