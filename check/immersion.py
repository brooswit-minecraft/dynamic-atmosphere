"""Puts Layered Blocks Flowing Fluids Immersion 0.3.0 beside the others in the boot check."""
from pathlib import Path

path = Path("scripts/boot-layered-blocks.py")
text = path.read_text()
for old, new in (
    ("        (mods / f\"layeredslopes-{version}.jar\").write_bytes(layered_blocks)\n",
     "        (mods / f\"layeredslopes-{version}.jar\").write_bytes(layered_blocks)\n"
     "        (mods / \"immersion.jar\").write_bytes(download(\n"
     "            \"https://github.com/brooswit-minecraft/layered-blocks-flowing-fluids-immersion/releases/download/\"\n"
     "            \"v0.3.0/layeredslopesflowingfluids-0.3.0.jar\",\n"
     "            \"0f84059f7bdc9289f8709df0366a9c68a9fd3e84edb5a914c226617e79370d31f710fd24791dda369f5c33933510716c7dbf66b263b6969958e11b638d55ad14\"))\n"),
    ("        (mods / f\"layeredslopes-{version}.jar\").unlink()\n",
     "        (mods / f\"layeredslopes-{version}.jar\").unlink()\n        (mods / \"immersion.jar\").unlink()\n"),
):
    if text.count(old) != 1:
        raise SystemExit(f"expected exactly one {old!r}")
    text = text.replace(old, new)
path.write_text(text)
