"""Throwaway: makes a checkout say which code opens a sealed block of the weathering test, with its call stack."""
import sys
from pathlib import Path
root = Path(sys.argv[1]) / "forge/src/main/java/io/github/brooswitminecraft/dynamicatmosphere"
path = root / "ForgeTerrainFacts.java"
text = path.read_text()
anchor = "        if (cache != null) cache.blockChanged("
assert text.count(anchor) == 1
text = text.replace(anchor, """        if (pos.getX() >= 60 && pos.getX() <= 144 && pos.getZ() >= 60 && pos.getZ() <= 144 && pos.getY() >= -4 && pos.getY() <= 56
            && (previous.is(net.minecraft.world.level.block.Blocks.COBWEB) || previous.is(net.minecraft.world.level.block.Blocks.BEDROCK))
            && !next.is(net.minecraft.world.level.block.Blocks.COBWEB) && !next.is(net.minecraft.world.level.block.Blocks.BEDROCK)) {
            var trace = new Throwable().getStackTrace();
            boolean placing = false;
            for (var frame : trace) placing |= frame.getMethodName().equals("place") && frame.getClassName().contains("Fixture");
            if (!placing) {
                var line = new StringBuilder("LEAK ").append(pos.toShortString()).append(' ').append(previous).append(" -> ").append(next);
                for (int i = 1; i < Math.min(trace.length, 26); i++) line.append(" | ").append(trace[i].getClassName().replaceAll(".*\\\\.", "")).append('.').append(trace[i].getMethodName()).append(':').append(trace[i].getLineNumber());
                System.out.println(line);
            }
        }
""" + anchor)
path.write_text(text)

path = root / "ForgeAtmospherePrototype.java"
text = path.read_text()
anchor = "                pressureAttempts++;\n"
assert text.count(anchor) == 1
text = text.replace(anchor, anchor + """                System.out.println("OVER " + source.x() * 4 + ", " + source.y() * 4 + ", " + source.z() * 4 + " holds " + current.amount()
                    + " of " + capacity + " grid " + (materialGrid == (Object) grid ? "vapor" : materialGrid == (Object) smokeGrid ? "smoke"
                    : materialGrids.entrySet().stream().filter(e -> e.getValue() == (Object) materialGrid).map(e -> e.getKey().id()).findFirst().orElse("?")));
""")
path.write_text(text)
