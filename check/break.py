"""Breaks the change in eight places, in two builds, so the server check has to notice each of them."""
from pathlib import Path
import sys

pkg = Path(sys.argv[1]) / "forge/src/main/java/io/github/brooswitminecraft/dynamicatmosphere"


def swap(name, old, new):
    path = pkg / name
    text = path.read_text()
    assert text.count(old) == 1, (path, old)
    path.write_text(text.replace(old, new))


what = sys.argv[2]
if what == "broken":
    swap("WoolColors.java", "if (color(previous) != null && (ourBlock == null || !ourBlock.is(chunk, pos))) forget(chunk, pos);", "")  # a changed block stays remembered
    swap("WoolColors.java", "if (sheep.hasData(SHEEP.get())) sheep.removeData(SHEEP.get());", "")  # so does a dyed sheep
    swap("WoolColors.java", "records.full()", "false")  # no limit
    swap("ForgeAtmospherePrototype.java", "        if (cost>0) target.emit(key,cost,serverTicks,capacity);\n", "")  # pays for nothing
else:  # "forgets"
    swap("WoolColors.java", "return chunk == otherChunk && pos.equals(otherPos);", "return pos.equals(otherPos);")  # any dimension
    swap("WoolColors.java", "if (next != null && firstInCell(tried, pos))", "if (next != null)")  # a whole cell at once
    swap("WoolColors.java", "return records.isEmpty() ? null : new IntArrayTag(records.save());", "return null;")  # lost in a restart
    swap("WoolColors.java", "DyeColor.byName(graph.step(now.getName(), toward), null)", "DyeColor.byName(toward, null)")  # jumps
