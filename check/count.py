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


edit("AtmosphereRuleRunner.java", [
    ("                Object key = s.waiting.pollFirstEntry().getKey();\n", "                Object key = s.waiting.pollFirstEntry().getKey();\n                BenchTimer.check(s.rule.id());\n")
    if "serveInTurn" not in (pkg / "AtmosphereRuleRunner.java").read_text() else
    ("            Object key = s.waiting.pollFirstEntry().getKey();\n", "            Object key = s.waiting.pollFirstEntry().getKey();\n            BenchTimer.check(s.rule.id());\n"),
    ("    int benchSeeding() {", """    String benchWaiting() {
        var out = new StringBuilder();
        for (var s : scheduled) if (s.rule.material().equals("dynamicatmosphere:vapor") || s.rule.material().equals("dynamicatmosphere:smoke"))
            out.append(out.isEmpty() ? "" : ",").append('"').append(s.rule.id()).append("\\":").append(s.waiting.size());
        return "{" + out + "}";
    }

    int benchSeeding() {"""),
])
edit("ForgeAtmospherePrototype.java", [
    (',\\"seeding\\":" + packRules.benchSeeding()', ',\\"waiting\\":" + packRules.benchWaiting() + ",\\"checks\\":" + BenchTimer.checks() + ",\\"seeding\\":" + packRules.benchSeeding()'),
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
