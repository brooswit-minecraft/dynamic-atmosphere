"""Breaks the change in six places, so the server check has to notice each of them."""
from pathlib import Path
import sys

root = Path(sys.argv[1]) / "forge/src/main/java/io/github/brooswitminecraft/dynamicatmosphere"


def swap(name, old, new):
    path = root / name
    text = path.read_text()
    assert text.count(old) == 1, (name, old, text.count(old))
    path.write_text(text.replace(old, new))


swap("FlowerEcology.java", "replaced == null ? !old.isAir() : !old.is(replaced)", "replaced != null && !old.is(replaced)")
swap("FlowerEcology.java", "pick(colors.step(color, influence), level.random)", "pick(influence, level.random)")
swap("FlowerEcology.java", "level.getRawBrightness(pos, 0) >= minLight && ", "")
swap("SourceChange.java", "|| !runtime.emitPack(level, target, material, units)) return false;", ") return false;")
swap("RecurringSourcePass.java", "change != null && state.is(change.only()) && ", "change != null && ")
swap("AtmosphereRuleRunner.java", "        quiet = true;\n", "")
