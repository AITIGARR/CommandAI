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
    private static final LocalModelClient API = new LocalModelClient();
    private final Screen previous;
    private EditBox prompt;
    private EditBox command;
    private String answer = "Опишите задачу или введите execute/give для локальной справки.";
    private List<String> commands = List.of();
    private int selected;
    private boolean loading;
    private String status = "Готов к запросу";
    private long startedAt;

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
        status = "Подготовка запроса";
        startedAt = System.nanoTime();
        String template = CommandAI.localCommand(task);
        if (template != null) {
            commands = List.of(template);
            command.setValue(template);
            status = "Готово · локальный шаблон";
            answer = task.toLowerCase(java.util.Locale.ROOT).contains("меч бога")
                    ? "Выдан незеритовый меч с чарами и именем." : "Выдан съедобный тотем: используйте его правой кнопкой. Обычный тотем не меняется.";
            return;
        }
        String local = CommandAI.localHelp(minecraft, task);
        if (local != null) { status = "Готово · локальная справка"; answer = local; return; }
        loading = true; answer = "Локальная модель переводит ТЗ в команды; результат будет проверен.";
        String spec = task + "\n" + CommandAI.commandContext(minecraft, task);
        API.ask(spec, this::updateStatus).thenAccept(reply -> Minecraft.getInstance().execute(() -> showReply(spec, reply, false)));
    }

    private void updateStatus(String stage) {
        Minecraft.getInstance().execute(() -> {
            if (minecraft.screen == this) status = stage;
        });
    }

    private void showReply(String task, LocalModelClient.Reply reply, boolean retried) {
            loading = false;
            if (minecraft.screen != this) return;
            if (!reply.error().isEmpty()) { status = "Ошибка"; answer = reply.error(); return; }
            status = "Проверка синтаксиса";
            for (String candidate : reply.commands()) {
                String root = candidate.substring(1).split(" ", 2)[0];
                if (minecraft.getConnection() != null) {
                    if (minecraft.getConnection().getCommands().getRoot().getChild(root) == null) {
                        status = "Команда недоступна";
                        answer = "/" + root + " отсутствует в командах этого сервера или у вас нет прав.";
                        return;
                    }
                    String validation = CommandAI.validate(minecraft, candidate);
                    if (!validation.startsWith("Синтаксис принят")) {
                        if (!retried) {
                            loading = true;
                            status = "Исправление команды";
                            answer = "Исправляю синтаксис…";
                            API.ask(task + "\nИсправь предыдущую команду, клиент обнаружил: " + validation + "\nКоманда: " + candidate, this::updateStatus)
                                    .thenAccept(fixed -> Minecraft.getInstance().execute(() -> showReply(task, fixed, true)));
                        } else { status = "Ошибка проверки"; answer = "Команда не прошла проверку: " + validation; }
                        return;
                    }
                }
            }
            commands = reply.commands();
            selected = 0;
            if (!commands.isEmpty()) command.setValue(commands.get(0));
            status = "Готово";
            answer = reply.explanation();
            if (commands.size() > 1) answer += " Команда 1 из " + commands.size() + " (кнопка «Следующая»).";
    }

    @Override public void render(GuiGraphics graphics, int mouseX, int mouseY, float delta) {
        super.render(graphics, mouseX, mouseY, delta);
        int left = Math.max(10, width / 2 - 180), top = height / 2 - 106;
        graphics.drawString(font, title, left, top, 0xFFFFFF);
        String progress = status + (loading ? " · " + ((System.nanoTime() - startedAt) / 1_000_000_000L) + " с" : "");
        graphics.drawString(font, progress, left, top + 12, 0xA8DADC);
        int y = height / 2 - 30;
        for (var line : font.split(Component.literal(answer), Math.min(360, width - 20))) {
            if (y >= height / 2 + 15) break;
            graphics.drawString(font, line, left, y, 0xEEEEEE); y += 10;
        }
    }

    @Override public void onClose() { minecraft.setScreen(previous); }
}
