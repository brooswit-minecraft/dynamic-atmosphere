"""Adds the throwaway FlowerCheck driver to a checkout, for check builds only."""
from pathlib import Path
import shutil
import sys

pkg = Path(sys.argv[1]) / "forge/src/main/java/io/github/brooswitminecraft/dynamicatmosphere"
shutil.copy2(Path(__file__).parent / "FlowerCheck.java", pkg / "FlowerCheck.java")
main = pkg / "ForgeAtmospherePrototype.java"
text = main.read_text()
start = text.index("    void tick(MinecraftServer server, boolean runsNormally) {")
end = text.index("    void onChunkLoad(ChunkEvent.Load event) {")
body = text[start:end]
close = body.rindex("\n    }\n")
body = body[:close] + "\n        FlowerCheck.tick(this, server);" + body[close:] + """
    AtmosphereGrid<ResourceKey<Level>> checkGrid(String material) { return packGrid(material); }
    long checkTick() { return serverTicks; }
    int checkCapacity(ServerLevel level, AtmosphereGrid.CellKey<ResourceKey<Level>> key) {
        return materialCapacityAt(level, AtmosphereMaterial.fromId("dynamicatmosphere:red_essence"), key);
    }
    AtmosphereGrid.CellKey<ResourceKey<Level>> checkKey(net.minecraft.core.BlockPos pos) {
        return new AtmosphereGrid.CellKey<>(Level.OVERWORLD, pos.getX() >> 2, pos.getY() >> 2, pos.getZ() >> 2);
    }
    boolean checkReady(ServerLevel level, int x, int z) {
        var chunk = level.getChunkSource().getChunkNow(x, z);
        var state = chunks.get(new ChunkKey(level.dimension(), x, z));
        Integer cursor = chunk == null ? Integer.valueOf(0) : ForgeAtmosphereStorage.seedCursor(chunk);
        return chunk != null && state != null && state.chunk == chunk && (cursor == null || cursor < 0);
    }

"""
main.write_text(text[:start] + body + text[end:])

flowers = pkg / "FlowerEcology.java"
text = flowers.read_text()
for old in ("            var state = level.getBlockState(pos);\n            if (state.is(species) && !upperHalf(state) && level.random",
            "            if (!level.getBlockState(pos).is(grass)) continue;"):
    assert text.count(old) == 1
    text = text.replace(old, "            FlowerCheck.scans++;\n" + old)
flowers.write_text(text)
