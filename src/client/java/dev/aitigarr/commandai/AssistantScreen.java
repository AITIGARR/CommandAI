package dev.aitigarr.commandai;

import java.util.List;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.GuiGraphics;
import net.minecraft.client.gui.components.Button;
import net.minecraft.client.gui.components.EditBox;
import net.minecraft.client.gui.screens.ChatScreen;
import net.minecraft.client.gui.screens.Screen;
import net.minecraft.network.chat.Component;

final class AssistantScreen extends Screen {
    private static final GeminiClient GEMINI = new GeminiClient();
    private final Screen previous;
    private EditBox prompt;
    private EditBox command;
    private String answer = "Опишите задачу. Gemini составит команду, локальный режим доступен отдельно.";
    private String status = "Готов к запросу";
    private List<String> commands = List.of();
    private int selected;
    private boolean loading;
    private long startedAt;
    private int requestId;

    AssistantScreen(Screen previous) { super(Component.literal("CommandAI")); this.previous = previous; }

    @Override protected void init() {
        int left = Math.max(10, width / 2 - 180), w = Math.min(360, width - 20);
        prompt = new EditBox(font, left, height / 2 - 80, w, 20, Component.literal("Задание"));
        prompt.setMaxLength(1024); prompt.setHint(Component.literal("Например: шалкер с алмазами и тотемом")); addRenderableWidget(prompt);
        command = new EditBox(font, left, height / 2 + 22, w, 20, Component.literal("Команда"));
        command.setMaxLength(32500); command.setHint(Component.literal("Команда для проверки и вставки")); addRenderableWidget(command);
        addRenderableWidget(Button.builder(Component.literal("Спросить Gemini"), b -> askGemini()).bounds(left, height / 2 - 55, 130, 20).build());
        addRenderableWidget(Button.builder(Component.literal("Локально"), b -> askLocal()).bounds(left + 135, height / 2 - 55, 75, 20).build());
        addRenderableWidget(Button.builder(Component.literal("Вставить"), b -> {
            if (command.getValue().startsWith("/")) minecraft.setScreen(new ChatScreen(command.getValue(), false));
        }).bounds(left, height / 2 + 49, 75, 20).build());
        addRenderableWidget(Button.builder(Component.literal("Копировать"), b -> minecraft.keyboardHandler.setClipboard(command.getValue()))
                .bounds(left + 80, height / 2 + 49, 85, 20).build());
        addRenderableWidget(Button.builder(Component.literal("Проверить"), b -> answer = CommandAI.validate(minecraft, command.getValue()))
                .bounds(left + 170, height / 2 + 49, 85, 20).build());
        addRenderableWidget(Button.builder(Component.literal("Следующая"), b -> {
            if (!commands.isEmpty()) {
                selected = (selected + 1) % commands.size();
                command.setValue(commands.get(selected));
                answer = "Команда " + (selected + 1) + " из " + commands.size() + ". " + CommandAI.validate(minecraft, command.getValue());
            }
        }).bounds(left + 260, height / 2 + 49, 100, 20).build());
        setInitialFocus(prompt);
    }

    private void askGemini() {
        String task = prompt.getValue().trim();
        if (task.isEmpty() || loading) return;
        commands = List.of(); command.setValue("");
        loading = true; startedAt = System.nanoTime();
        status = "Подготовка запроса";
        answer = "Gemini обрабатывает ТЗ; максимум 36 секунд на один запрос.";
        int id = ++requestId;
        String spec = task + "\n" + CommandAI.commandContext(minecraft, task);
        GEMINI.ask(spec, stage -> Minecraft.getInstance().execute(() -> {
            if (minecraft.screen == this && id == requestId) status = stage;
        })).handle((reply, error) -> error == null ? reply : GeminiClient.Reply.error("Внутренняя ошибка запроса. Попробуйте ещё раз."))
                .thenAccept(reply -> Minecraft.getInstance().execute(() -> {
                    if (minecraft.screen == this && id == requestId) showGemini(reply);
                }));
    }

    private void askLocal() {
        if (loading) return;
        String task = prompt.getValue().trim();
        if (task.isEmpty()) return;
        String help = CommandAI.localHelp(minecraft, task);
        if (help != null) { status = "Справка"; answer = help; return; }
        var reply = OfflineCommands.generate(task, minecraft);
        showCommands(reply.commands(), reply.explanation());
    }

    private void showGemini(GeminiClient.Reply reply) {
        loading = false;
        if (!reply.error().isEmpty()) { status = "Ошибка Gemini"; answer = reply.error(); return; }
        showCommands(reply.commands(), reply.explanation());
    }

    private void showCommands(List<String> candidates, String explanation) {
        status = "Проверка синтаксиса";
        for (String candidate : candidates) {
            if (minecraft.getConnection() == null) continue;
            String validation = CommandAI.validate(minecraft, candidate);
            if (!validation.startsWith("Синтаксис принят")) {
                status = "Команда отклонена";
                answer = "Проверка не прошла: " + validation + ". Уточните ТЗ или попробуйте снова.";
                return;
            }
        }
        commands = candidates;
        selected = 0;
        if (!commands.isEmpty()) command.setValue(commands.get(0));
        status = commands.isEmpty() ? "Нужны подробности" : "Готово";
        answer = explanation;
        if (commands.size() > 1) answer += " Команда 1 из " + commands.size() + ".";
    }

    @Override public void render(GuiGraphics graphics, int mouseX, int mouseY, float delta) {
        super.render(graphics, mouseX, mouseY, delta);
        int left = Math.max(10, width / 2 - 180), top = height / 2 - 106;
        graphics.drawString(font, title, left, top, 0xFFFFFF);
        graphics.drawString(font, status + (loading ? " · " + (System.nanoTime() - startedAt)/1_000_000_000L + " с" : ""), left, top + 12, 0xA8DADC);
        int y = height / 2 - 30;
        for (var line : font.split(Component.literal(answer), Math.min(360, width - 20))) {
            if (y >= height / 2 + 15) break;
            graphics.drawString(font, line, left, y, 0xEEEEEE); y += 10;
        }
    }

    @Override public void onClose() { requestId++; minecraft.setScreen(previous); }
}
