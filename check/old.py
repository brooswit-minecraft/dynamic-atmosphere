from pathlib import Path
p = Path("forge/src/main/java/io/github/brooswitminecraft/dynamicatmosphere/FlowerEcology.java")
s = p.read_text()
new = "!LoadedWriteNeighborhood.readable(level, pos, loadedRadius())"
assert s.count(new) == 1
p.write_text(s.replace(new, "!level.hasChunksAt(pos.offset(-nearbyRadius, 0, -nearbyRadius), pos.offset(nearbyRadius, 0, nearbyRadius))"
    " || !LoadedWriteNeighborhood.readable(level, pos, 2)"))
