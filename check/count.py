"""Counts scheduled rule checks per window in the timed builds, so added checks and any shortage show."""
from pathlib import Path
import sys

pkg = Path(sys.argv[1]) / "forge/src/main/java/io/github/brooswitminecraft/dynamicatmosphere"


def edit(name, pairs):
    path = pkg / name
    text = path.read_text()
    for old, new in pairs:
        if text.count(old) != 1:
            raise SystemExit(f"{name}: expected exactly one {old!r}")
        text = text.replace(old, new)
    path.write_text(text)


runner = (pkg / "AtmosphereRuleRunner.java").read_text()
lists = "List.of(scheduled,colorRules)" if "colorRules" in runner else "List.of(scheduled)"
edit("AtmosphereRuleRunner.java", [
    ("Object key = s.waiting.pollFirstEntry().getKey();\n", "Object key = s.waiting.pollFirstEntry().getKey();\n                BenchTimer.check(s.rule.id());\n"),
    ("    int benchSeeding() {", """    /** Every scheduled rule: how many cells or chunks it has, and its interval in ticks. */
    String benchWaiting() {
        var out = new StringBuilder();
        for (var rules : LISTS) for (var s : rules)
            out.append(out.isEmpty() ? "" : ",").append('"').append(s.rule.id()).append("\\":[").append(s.waiting.size())
                .append(',').append(s.interval()).append(']');
        return "{" + out + "}";
    }

    int benchSeeding() {""".replace("LISTS", lists)),
])
proto = (pkg / "ForgeAtmospherePrototype.java").read_text()
kind = '(pass.essence ? "essence" : "older")' if "pass.essence" in proto else '"shared"'
edit("ForgeAtmospherePrototype.java", [
    (',\\"seeding\\":" + packRules.benchSeeding()', ',\\"waiting\\":" + packRules.benchWaiting() + ",\\"checks\\":" + BenchTimer.checks() + ",\\"seeding\\":" + packRules.benchSeeding()'),
    ("            for (var key : pass.schedule.poll(1, candidate -> true)) {\n",
     "            for (var key : pass.schedule.poll(1, candidate -> true)) {\n"
     f'                BenchTimer.check("visit/" + {kind} + "/" + pass.interval);\n'),
    ("if (next == 0) advanceSimulation(server, limit);",
     'BenchTimer.check("slice/" + (next == 0 ? "vapor" : next == 1 ? "smoke" : materials[next - 2].key()));\n'
     "                if (next == 0) advanceSimulation(server, limit);"),
    ("        var pendingRecurring = new StringBuilder();\n",
     '        if (grid.hasDueWork(serverTicks)) BenchTimer.check("late/vapor");\n'
     '        if (smokeGrid.hasDueWork(serverTicks)) BenchTimer.check("late/smoke");\n'
     '        materialGrids.forEach((m, g) -> { if (g.hasDueWork(serverTicks)) BenchTimer.check("late/" + m.key()); });\n'
     "        var pendingRecurring = new StringBuilder();\n"),
])
edit("BenchTimer.java", [
    ("    static long sectionsChecked, sectionsWalked;\n", """    static long sectionsChecked, sectionsWalked;
    private static final java.util.Map<Object, int[]> checks = new java.util.TreeMap<>(java.util.Comparator.comparing(Object::toString));
    static void check(Object rule) { checks.computeIfAbsent(rule, k -> new int[1])[0]++; }
    static String checks() {
        int all = 0;
        var out = new StringBuilder();
        for (var e : checks.entrySet()) {
            all += e.getValue()[0];
            out.append(",\\"").append(e.getKey()).append("\\":").append(e.getValue()[0]);
        }
        return "{\\"all\\":" + all + out + "}";
    }
"""),
    ("        n = 0;\n", "        n = 0;\n        checks.clear();\n"),
])
