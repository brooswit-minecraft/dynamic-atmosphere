"""Adds the throwaway BucketCheck driver to a checkout, for check builds only."""
from pathlib import Path
import shutil
import sys

pkg = Path(sys.argv[1]) / "forge/src/main/java/io/github/brooswitminecraft/dynamicatmosphere"
shutil.copy2(Path(__file__).parent / "BucketCheck.java", pkg / "BucketCheck.java")
main = pkg / "ForgeAtmospherePrototype.java"
text = main.read_text()
start = text.index("    void tick(MinecraftServer server, boolean runsNormally) {")
end = text.index("    void onChunkLoad(ChunkEvent.Load event) {")
body = text[start:end]
close = body.rindex("\n    }\n")
body = body[:close] + "\n        BucketCheck.tick(this, server);" + body[close:] + """
    int bucketcheckAmount(ServerLevel level, String material, int x, int y, int z) {
        var cell = packGrid(material).get(new AtmosphereGrid.CellKey<>(level.dimension(), Math.floorDiv(x, 4), Math.floorDiv(y, 4), Math.floorDiv(z, 4)));
        return cell == null ? 0 : cell.amount();
    }
    boolean bucketcheckReady(ServerLevel level, int x, int z) {
        var chunk = level.getChunkSource().getChunkNow(x, z);
        var state = chunks.get(new ChunkKey(level.dimension(), x, z));
        Integer cursor = chunk == null ? Integer.valueOf(0) : ForgeAtmosphereStorage.seedCursor(chunk);
        return chunk != null && state != null && state.chunk == chunk && (cursor == null || cursor < 0)
            && level.isPositionEntityTicking(new BlockPos(x * 16, 64, z * 16));
    }

"""
main.write_text(text[:start] + body + text[end:])


BROKEN = {
    "consume-first": ("BucketThrow.java", "player.getGameProfile())) return false;",
        "player.getGameProfile())) { player.setItemInHand(event.getHand(), new ItemStack(Items.BUCKET)); return false; }"),
    "keep-dispenser-bucket": ("BucketThrow.java", "return consumeWithRemainder(source, stack, new ItemStack(Items.BUCKET));", "return stack;"),
    "never-ask": ("BucketThrow.java", "if (!level.mayInteract(actor, pos)) return false;", "if (true) return true;"),
    "lose-the-rest": ("FallingCondensation.java", "            settle(placed);\n            return;", "            if (placed > 0) settle(load.units());\n            return;"),
    "forget-amount": ("FallingCondensation.java", 'tag.putInt("Units", load.units());', 'tag.putInt("Units", load.units() > 0 ? 8 : 0);'),
}
if len(sys.argv) > 2 and sys.argv[2] != "none":
    name, old, new = BROKEN[sys.argv[2]]
    source = (pkg / name).read_text()
    assert source.count(old) == 1, sys.argv[2]
    (pkg / name).write_text(source.replace(old, new))
