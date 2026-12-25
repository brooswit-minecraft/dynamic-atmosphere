"""Adds the throwaway MossCheck driver to a checkout, for check builds only."""
from pathlib import Path
import shutil
import sys

pkg = Path(sys.argv[1]) / "forge/src/main/java/io/github/brooswitminecraft/dynamicatmosphere"
shutil.copy2(Path(__file__).parent / "MossCheck.java", pkg / "MossCheck.java")
main = pkg / "ForgeAtmospherePrototype.java"
text = main.read_text()
start = text.index("    void tick(MinecraftServer server, boolean runsNormally) {")
end = text.index("    void onChunkLoad(ChunkEvent.Load event) {")
body = text[start:end]
close = body.rindex("\n    }\n")
body = body[:close] + "\n        MossCheck.tick(this, server);" + body[close:] + """
    AtmosphereGrid<ResourceKey<Level>> mosscheckGrid(boolean smoke) { return smoke ? smokeGrid : grid; }
    long mosscheckTick() { return serverTicks; }
    int mosscheckCapacity(ServerLevel level, AtmosphereGrid.CellKey<ResourceKey<Level>> key, boolean smoke) {
        return smoke ? smokeCapacityAt(level, key) : capacityAt(level, key);
    }
    boolean mosscheckReady(ServerLevel level, int x, int z) {
        var chunk = level.getChunkSource().getChunkNow(x, z);
        var state = chunks.get(new ChunkKey(level.dimension(), x, z));
        Integer cursor = chunk == null ? Integer.valueOf(0) : ForgeAtmosphereStorage.seedCursor(chunk);
        return chunk != null && state != null && state.chunk == chunk && (cursor == null || cursor < 0);
    }

"""
main.write_text(text[:start] + body + text[end:])
