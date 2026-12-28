"""Adds phase timers to a checkout of Dynamic Atmosphere, for measurement builds only."""
from pathlib import Path
import shutil
import sys

root = Path(sys.argv[1])
pkg = root / "forge/src/main/java/io/github/brooswitminecraft/dynamicatmosphere"
# The wind check needs the liquid lift's own classes.
wind = (pkg / "EffectiveCurrent.java").exists()
for name in ("BenchTimer.java", "BenchLedger.java") + (("BenchWind.java",) if wind else ()):
    shutil.copy2(Path(__file__).parent / name, pkg / name)


def edit(path, pairs):
    text = path.read_text()
    for old, new in pairs:
        if text.count(old) != 1:
            raise SystemExit(f"{path.name}: expected exactly one match for {old!r}, found {text.count(old)}")
        text = text.replace(old, new)
    path.write_text(text)


main = pkg / "ForgeAtmospherePrototype.java"
text = main.read_text()
start = text.index("    void tick(MinecraftServer server, boolean runsNormally) {")
end = text.index("    void onChunkLoad(ChunkEvent.Load event) {")
body = text[start:end]


def after(old, phase):
    global body
    if body.count(old) != 1:
        raise SystemExit(f"tick: expected exactly one {old!r}")
    body = body.replace(old, f"{old}\n        BenchTimer.mark({phase});")


def before(old, phase):
    global body
    if body.count(old) != 1:
        raise SystemExit(f"tick: expected exactly one {old!r}")
    body = body.replace(old, f"BenchTimer.mark({phase});\n        {old}")


body = body.replace("        serverTicks++;\n", "        serverTicks++;\n        BenchTimer.begin();\n", 1)
after("importPendingChunks(server);", 0)
before("if (serverTicks % tuning().vapor().producerIntervalTicks() == 0) {", 1)
before("beginRecurringCycles();", 2)
after("beginRecurringCycles();", 3)
after("beginMaterialProducerCyclesIfDue();", 4)
after("processProducerChunks(server);", 5)
after("processSmokeProducerChunks(server);", 6)
after("processMaterialProducerChunks(server);", 7)
after("naturalSpawns.tick(server);", 8)
after("packRules.tick(server,serverTicks);", 9)
after("packRules.seedGeneratedChunks(server);", 10)
after("processFans(server);", 11)
after("advanceScheduledSimulations(server);", 12)
after("flushMaterialDirtyChunks(null, MATERIAL_DIRTY_KEYS_PER_TICK);", 13)
before("if (optionalMetrics.shouldSample(serverTicks)) {", 14)
close = body.rindex("\n    }\n")
body = body[:close] + """
        var pendingRecurring = new StringBuilder();
        for (var pass : recurringPasses) pendingRecurring.append(pass.schedule.pending()).append(' ');
        BenchTimer.end(server, ",\\"chunks\\":" + chunks.size() + ",\\"pending_loads\\":" + pendingLoads.size()
            + ",\\"seeding\\":" + packRules.benchSeeding() + ",\\"recurring_pending\\":\\"" + pendingRecurring + '"'
            + ",\\"material_pending\\":" + materialProducerSchedules.values().stream().mapToInt(s -> s.pending()).sum()
            + (BenchTimer.closing() ? BenchLedger.vapor(grid) + ",\\"other_cells\\":"
                + (smokeGrid.size() + materialGrids.values().stream().mapToInt(g -> g.size()).sum()) : ""));
        BenchLedger.tick(server, grid, serverTicks);""" + ("\n        BenchWind.tick(server, this, grid);" if wind else "") + body[close:]
main.write_text(text[:start] + body + text[end:])

edit(pkg / "AtmosphereRuleRunner.java", [(
    "    private final LinkedHashMap<ForgeAtmospherePrototype.ChunkKey, LevelChunk> seedQueue =",
    "    int benchSeeding() { return seedQueue.size(); }\n\n"
    "    private final LinkedHashMap<ForgeAtmospherePrototype.ChunkKey, LevelChunk> seedQueue =")])
edit(pkg / "BoundedChunkScanner.java", [(
    "            if (source.mayMatch(sectionIndex)) {\n",
    "            BenchTimer.sectionsChecked++;\n            if (source.mayMatch(sectionIndex)) {\n"
    "                BenchTimer.sectionsWalked++;\n")])

# "wide" is the same code with a larger share of work per tick, to see what that limit costs.
if len(sys.argv) > 2 and sys.argv[2] == "wide":
    edit(main, [("    static final int SPREAD_SLICE = 64;", "    static final int SPREAD_SLICE = 256;")])
