package io.github.brooswitminecraft.dynamicatmosphere;

import com.google.gson.JsonObject;
import com.google.gson.JsonParser;
import java.io.IOException;
import java.io.InputStreamReader;
import java.nio.charset.StandardCharsets;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.*;

/** The shipped dye graph, over every pair of the 16 colors. */
class ColorGraphTest {
    private static final Set<String> DYES = Set.of("white", "orange", "magenta", "light_blue", "yellow", "lime", "pink",
        "gray", "light_gray", "cyan", "purple", "blue", "brown", "green", "red", "black");
    private static final List<String> RING = List.of("red", "orange", "yellow", "green", "cyan", "blue", "purple", "magenta");

    private static JsonObject json() throws IOException {
        try (var in = ColorGraphTest.class.getResourceAsStream("/data/dynamicatmosphere/atmosphere/color_graph/dyes.json");
             var reader = new InputStreamReader(in, StandardCharsets.UTF_8)) {
            return JsonParser.parseReader(reader).getAsJsonObject();
        }
    }

    private static Set<Set<String>> links() throws IOException {
        var links = new HashSet<Set<String>>();
        for (var link : json().getAsJsonArray("links"))
            links.add(Set.of(link.getAsJsonArray().get(0).getAsString(), link.getAsJsonArray().get(1).getAsString()));
        return links;
    }

    /** Distances worked out without ColorGraph (Floyd-Warshall over the raw links). */
    private static Map<String, Map<String, Integer>> distances() throws IOException {
        var links = links();
        var distance = new HashMap<String, Map<String, Integer>>();
        for (var a : DYES) for (var b : DYES) distance.computeIfAbsent(a, ignored -> new HashMap<>())
            .put(b, a.equals(b) ? 0 : links.contains(Set.of(a, b)) ? 1 : 1000);
        for (var via : DYES) for (var a : DYES) for (var b : DYES)
            distance.get(a).merge(b, distance.get(a).get(via) + distance.get(via).get(b), Math::min);
        return distance;
    }

    @Test void everyPairMovesOneLinkAlongAShortestPathAndTiesFollowTheListedOrder() throws IOException {
        var graph = ColorGraph.parse(json());
        var links = links();
        var distance = distances();
        assertEquals(DYES, Set.copyOf(graph.colors()));
        assertEquals(16, graph.colors().size());
        assertEquals(21, links.size());
        int ties = 0;
        for (var from : DYES) for (var to : DYES) {
            var step = graph.step(from, to);
            if (from.equals(to)) {
                assertEquals(from, step);
                continue;
            }
            var choices = graph.colors().stream()
                .filter(next -> !next.equals(from) && links.contains(Set.of(from, next)))
                .filter(next -> distance.get(next).get(to) == distance.get(from).get(to) - 1).toList();
            assertEquals(choices.getFirst(), step, from + " toward " + to);
            if (choices.size() > 1) ties++;
            var at = from;
            for (int i = 0; i < distance.get(from).get(to); i++) at = graph.step(at, to);
            assertEquals(to, at, from + " reaches " + to + " in as many steps as links");
        }
        assertEquals(42, ties);
    }

    @Test void theHueRingIsKeptAndNeverShortcut() throws IOException {
        var graph = ColorGraph.parse(json());
        var distance = distances();
        for (int i = 0; i < 8; i++) for (int j = 0; j < 8; j++) {
            int around = Math.floorMod(j - i, 8);
            assertEquals(Math.min(around, 8 - around), distance.get(RING.get(i)).get(RING.get(j)));
        }
        assertEquals("cyan", graph.step("green", "blue"));
        assertEquals("yellow", graph.step("green", "red"));
        assertEquals("yellow", graph.step("green", "magenta"), "opposite hues: yellow is listed before cyan");
        assertEquals("light_gray", graph.step("white", "black"));
        assertEquals("green", graph.step("lime", "yellow"));
        assertEquals("orange", graph.step("brown", "red"));
    }

    @Test void everyColorHasItsOwnEssence() throws IOException {
        var graph = ColorGraph.parse(json());
        for (var dye : DYES) {
            assertEquals("dynamicatmosphere:" + dye + "_essence", graph.essence(dye));
            assertEquals(dye, graph.colorOf(graph.essence(dye)));
        }
        for (var other : List.of("vapor", "smoke", "slime", "glow_gas", "pollen"))
            assertNull(graph.colorOf("dynamicatmosphere:" + other));
    }

    @Test void brokenGraphsAreRefused() {
        var base = "{\"essences\":{\"red\":\"a:red\",\"blue\":\"a:%s\",\"green\":\"a:green\"},\"links\":[%s]}";
        assertDoesNotThrow(() -> parse(base.formatted("blue", "[\"red\",\"blue\"],[\"blue\",\"green\"]")));
        for (var links : List.of("[\"red\",\"blue\"]", "[\"red\",\"red\"],[\"blue\",\"green\"]",
            "[\"red\",\"pink\"],[\"blue\",\"green\"]", "[\"red\",\"blue\"],[\"blue\",\"red\"],[\"blue\",\"green\"]"))
            assertThrows(IllegalArgumentException.class, () -> parse(base.formatted("blue", links)), links);
        assertThrows(IllegalArgumentException.class,
            () -> parse(base.formatted("red", "[\"red\",\"blue\"],[\"blue\",\"green\"]")), "shared essence");
    }

    @Test void aKeptGasCanNeverBeAnEssence() {
        for (var kept : List.of("vapor", "smoke", "glow_gas", "slime", "dust", "obsidian_powder", "void_gas", "exhaust",
            "zombie_fog", "nether_gas", "nether_fog"))
            assertThrows(IllegalArgumentException.class, () -> parse(
                "{\"essences\":{\"red\":\"a:red\",\"yellow\":\"dynamicatmosphere:" + kept + "\"},\"links\":[[\"red\",\"yellow\"]]}"), kept);
    }

    private static ColorGraph parse(String json) { return ColorGraph.parse(JsonParser.parseString(json).getAsJsonObject()); }
}
