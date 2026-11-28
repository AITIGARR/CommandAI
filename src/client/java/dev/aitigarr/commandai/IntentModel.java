package dev.aitigarr.commandai;

import java.io.BufferedReader;
import java.io.InputStreamReader;
import java.nio.charset.StandardCharsets;
import java.util.HashMap;
import java.util.Locale;
import java.util.Map;

/** Character n-gram classifier trained by tools/train_intents.py, bundled with the mod. */
final class IntentModel {
    private static final Map<String, Map<String, Integer>> WEIGHTS = load();
    private IntentModel() {}

    static String classify(String request) {
        String s = request.toLowerCase(Locale.ROOT).trim().replaceAll("\\s+", " ");
        Map<String, Integer> query = new HashMap<>();
        for (int n = 3; n <= 4; n++) for (int i = 0; i + n <= s.length(); i++) {
            String gram = s.substring(i, i + n);
            if (!gram.isBlank()) query.merge(gram, 1, Integer::sum);
        }
        double qNorm = Math.sqrt(query.values().stream().mapToLong(v -> (long)v*v).sum());
        if (qNorm == 0) return "";
        String best = "";
        double top = 0, second = 0;
        for (var label : WEIGHTS.entrySet()) {
            long dot = 0, norm = 0;
            for (var e : label.getValue().entrySet()) {
                int w = e.getValue();
                dot += (long)query.getOrDefault(e.getKey(), 0)*w;
                norm += (long)w*w;
            }
            if (norm == 0) continue;
            double score = dot/(qNorm*Math.sqrt(norm));
            if (score > top) { second = top; top = score; best = label.getKey(); }
            else if (score > second) second = score;
        }
        return top >= 0.15 && top - second >= 0.04 ? best : "";
    }

    private static Map<String, Map<String, Integer>> load() {
        Map<String, Map<String, Integer>> labels = new HashMap<>();
        try (var stream = IntentModel.class.getResourceAsStream("/assets/commandai/intents.tsv")) {
            if (stream == null) throw new IllegalStateException("Missing bundled intent model");
            try (var reader = new BufferedReader(new InputStreamReader(stream, StandardCharsets.UTF_8))) {
                String line;
                while ((line = reader.readLine()) != null) {
                    String[] parts = line.split("\\t", 3);
                    if (parts.length == 3) labels.computeIfAbsent(parts[0], ignored -> new HashMap<>())
                            .put(parts[1], Integer.parseInt(parts[2]));
                }
            }
        } catch (Exception e) { throw new IllegalStateException("Cannot load bundled intent model", e); }
        return labels;
    }
}
