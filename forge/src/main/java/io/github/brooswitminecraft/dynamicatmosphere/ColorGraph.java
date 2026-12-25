package io.github.brooswitminecraft.dynamicatmosphere;

import com.google.gson.JsonObject;
import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * The dye colors as a graph. A color moves toward another one link at a time, always along a
 * shortest path. When several links start a shortest path, the color listed first in the data wins,
 * so every step has exactly one answer.
 */
final class ColorGraph {
    static final ColorGraph EMPTY = new ColorGraph(new LinkedHashMap<>(), List.of());

    private final List<String> colors;
    private final Map<String, String> essences;
    private final Map<String, String> colorsByEssence = new HashMap<>();
    private final Map<String, Map<String, String>> steps = new HashMap<>();

    /** {@code essences} maps each color to its material; its order is the tie order. */
    ColorGraph(LinkedHashMap<String, String> essences, List<List<String>> links) {
        this.essences = Map.copyOf(essences);
        colors = List.copyOf(essences.keySet());
        essences.forEach((color, essence) -> {
            // An essence is given off for free and made from powders, so a kept gas must never be one.
            if (AtmosphereMaterial.hasOwnMechanics(essence)) throw new IllegalArgumentException(essence + " can't be an essence");
            if (colorsByEssence.put(essence, color) != null)
                throw new IllegalArgumentException("Two colors share " + essence);
        });
        var linked = new HashMap<String, List<String>>();
        for (var color : colors) linked.put(color, new ArrayList<>());
        for (var link : links) {
            if (link.size() != 2 || link.get(0).equals(link.get(1)) || !colors.containsAll(link))
                throw new IllegalArgumentException("Expected a link between two listed colors: " + link);
            if (linked.get(link.get(0)).contains(link.get(1))) throw new IllegalArgumentException("Repeated link " + link);
            linked.get(link.get(0)).add(link.get(1));
            linked.get(link.get(1)).add(link.get(0));
        }
        for (var target : colors) {
            var distance = new HashMap<>(Map.of(target, 0));
            var queue = new ArrayDeque<>(List.of(target));
            while (!queue.isEmpty()) {
                var color = queue.remove();
                for (var next : linked.get(color))
                    if (distance.putIfAbsent(next, distance.get(color) + 1) == null) queue.add(next);
            }
            for (var from : colors) {
                if (!distance.containsKey(from)) throw new IllegalArgumentException(from + " cannot reach " + target);
                var step = from.equals(target) ? from : colors.stream()
                    .filter(next -> linked.get(from).contains(next) && distance.get(next) < distance.get(from))
                    .findFirst().orElseThrow();
                steps.computeIfAbsent(from, ignored -> new HashMap<>()).put(target, step);
            }
        }
    }

    static ColorGraph parse(JsonObject json) {
        var essences = new LinkedHashMap<String, String>();
        for (var entry : json.getAsJsonObject("essences").entrySet()) essences.put(entry.getKey(), entry.getValue().getAsString());
        var links = new ArrayList<List<String>>();
        for (var element : json.getAsJsonArray("links")) {
            var link = new ArrayList<String>();
            for (var color : element.getAsJsonArray()) link.add(color.getAsString());
            links.add(link);
        }
        return new ColorGraph(essences, links);
    }

    List<String> colors() { return colors; }
    String essence(String color) { return essences.get(color); }

    /** The color {@code material} is the essence of, or null when it is no essence. */
    String colorOf(String material) { return colorsByEssence.get(material); }
    boolean isEssence(String material) { return colorsByEssence.containsKey(material); }

    /** One link from {@code from} toward {@code target}; {@code from} itself when they are the same. */
    String step(String from, String target) { return steps.get(from).get(target); }
}
