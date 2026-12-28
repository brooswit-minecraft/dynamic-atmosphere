from pathlib import Path
p = Path("forge/src/main/java/io/github/brooswitminecraft/dynamicatmosphere/FlowerEcology.java")
s = p.read_text()
new = "!LoadedWriteNeighborhood.readable(level, pos, loadedRadius())"
assert s.count(new) == 1
p.write_text(s.replace(new, "!level.hasChunksAt(pos.offset(-nearbyRadius, 0, -nearbyRadius), pos.offset(nearbyRadius, 0, nearbyRadius))"
    " || !LoadedWriteNeighborhood.readable(level, pos, 2)"))


def back(name, new, old):
    f = p.parent / name
    t = f.read_text()
    assert t.count(new) == 1, name
    f.write_text(t.replace(new, old))
back("FlowerEcology.java", "        if (!LoadedWriteNeighborhood.readable(level, origin, 0)) return false;\n", "")
back("ExactChange.java", "LoadedWriteNeighborhood.readable(level, pos, 1) && ", "")
back("SourceChange.java", "!LoadedWriteNeighborhood.readable(level, pos, 1)", "!level.hasChunksAt(pos.offset(-1, 0, -1), pos.offset(1, 0, 1))")
