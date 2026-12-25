"""Adds the throwaway FallCheck driver to a checkout, for check builds only."""
from pathlib import Path
import shutil
import sys

pkg = Path(sys.argv[1]) / "forge/src/main/java/io/github/brooswitminecraft/dynamicatmosphere"
shutil.copy2(Path(__file__).parent / "FallCheck.java", pkg / "FallCheck.java")
main = pkg / "ForgeAtmospherePrototype.java"
text = main.read_text()
start = text.index("    void tick(MinecraftServer server, boolean runsNormally) {")
end = text.index("    void onChunkLoad(ChunkEvent.Load event) {")
body = text[start:end]
close = body.rindex("\n    }\n")
body = body[:close] + "\n        FallCheck.tick(this, server);" + body[close:] + """
    AtmospherePack.Rule fallcheckRule() { return java.util.Objects.requireNonNull(AtmosphereRuleRunner.fallcheck); }
    int fallcheckAmount(ServerLevel level, String material, int x, int y, int z) {
        var cell = packGrid(material).get(new AtmosphereGrid.CellKey<>(level.dimension(), Math.floorDiv(x, 4), Math.floorDiv(y, 4), Math.floorDiv(z, 4)));
        return cell == null ? 0 : cell.amount();
    }
    void fallcheckFill(ServerLevel level, int x, int y, int z, int amount) {
        grid.set(new AtmosphereGrid.CellKey<>(level.dimension(), Math.floorDiv(x, 4), Math.floorDiv(y, 4), Math.floorDiv(z, 4)), amount, serverTicks, 512);
    }
    boolean fallcheckReady(ServerLevel level, int x, int z) {
        var chunk = level.getChunkSource().getChunkNow(x, z);
        var state = chunks.get(new ChunkKey(level.dimension(), x, z));
        Integer cursor = chunk == null ? Integer.valueOf(0) : ForgeAtmosphereStorage.seedCursor(chunk);
        return chunk != null && state != null && state.chunk == chunk && (cursor == null || cursor < 0)
            && level.isPositionEntityTicking(new BlockPos(x * 16, 64, z * 16));
    }

"""
main.write_text(text[:start] + body + text[end:])
facts = pkg / "ForgeTerrainFacts.java"
source = facts.read_text()
at = source.index("{", source.index("static void blockChanged(")) + 1
at = source.index("return;", at) + len("return;")  # after the client and no-change exit
facts.write_text(source[:at] + "\n        FallCheck.changes++;" + source[at:])
runner = pkg / "AtmosphereRuleRunner.java"
source = runner.read_text()
head = "void configure(AtmospherePack.Snapshot pack, long now) {"
assert source.count(head) == 1
runner.write_text(source.replace(head, "static AtmospherePack.Rule fallcheck;\n    " + head
    + "\n        for (var r : pack.rules()) if (r.id().getPath().endsWith(\"cold_water\")) fallcheck = r;"))
