"""Breaks the change in four places, so the server check has to notice each of them."""
from pathlib import Path
import sys

root = Path(sys.argv[1]) / "forge/src/main"
pkg = root / "java/io/github/brooswitminecraft/dynamicatmosphere"


def swap(path, old, new):
    text = path.read_text()
    assert text.count(old) == 1, (path, old)
    path.write_text(text.replace(old, new))


swap(pkg / "PowderToEssence.java", "there.amount() + units <= there.capacity() && ", "")  # overfills
swap(pkg / "PowderToEssence.java", "essence, units);", "essence, units + 1);")  # makes a unit from nothing
tags = root / "resources/data/dynamicatmosphere/tags/block/essence_ores"
swap(tags / "blue.json", "#c:ores/lapis", "#c:ores/diamond")  # wrong color, and lapis gives off nothing
swap(pkg / "RecurringSourcePass.java", "        runtime.emitPack(level,target,rule.material(),whole);\n",
     "        runtime.emitPack(level,target,rule.material(),whole);\n"
     "        if (OreEssences.color(state) != null) level.removeBlock(pos, false);\n")  # uses the ore up
