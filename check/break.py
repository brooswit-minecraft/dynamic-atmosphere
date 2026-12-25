"""Breaks the change in five places, so the server check has to notice each of them."""
from pathlib import Path
import sys

root = Path(sys.argv[1]) / "forge/src/main"
java = root / "java/io/github/brooswitminecraft/dynamicatmosphere/ForgeAtmospherePrototype.java"
text = java.read_text()
call = "            dissipateFraction(cellLevel, materialGrid, key, capacityAt, AtmospherePack.dissipation(material.key()));\n"
assert text.count(call) == 1
java.write_text(text.replace(call, ""))
data = root / "resources/data"
(data / "dynamicatmosphere/neoforge/biome_modifier/wildflowers.json").unlink()
(data / "dynamicatmosphere/loot_table/blocks/wild_violet.json").unlink()
(data / "dynamicatmosphere/recipe/lime_dye_from_bells_of_ireland.json").unlink()
rule = data / "dynamicatmosphere/atmosphere/block_to_atmosphere/red_flowers.json"
rule.write_text(rule.read_text().replace("red_essence", "blue_essence"))
