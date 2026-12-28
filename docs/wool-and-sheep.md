# Wool and sheep

Colored gases recolor wool blocks and sheep, one link of the [color links](flower-essences.md#how-colors-are-linked) at a time. Vapor leads them back to the color they had before.

| Gas | Leads wool and sheep toward | Least fullness | Chance per 800 ticks | Units spent |
|---|---|---|---|---|
| any essence | its own color | none | 10% | 2 |
| smoke | black | 10% | 5% | 4 |
| slime, slime block gas | green | 5% | 10% | 4 |
| glow gas, glowstone gas | yellow | 5% | 10% | 4 |
| dust, soot, spores and pollen, listed below | the color of the powder | 40% | 5% | 4 |
| vapor | the original color | 5% | 10% | 4 |

Units are spent only when a block or a sheep changes color. Gases and powders are used up by this like any other cost, and none of them turns into essence here. Glowstone gas and slime block gas spent on wool can't become glowstone or slime again.

There is one exception. While a wool block changes, another mod can put a different block in its place. The mod then puts the wool back and spends nothing. If the other block can't be replaced, the units stay spent although no wool was recolored, because the world did change. That place is no longer remembered as wool.

**Powders.** These need a dense cloud, so the thin haze of a biome doesn't slowly recolor a build. They are checked every 2400 ticks with a chance of 15%, which is the 5% per 800 ticks above.

| Toward | Powder |
|---|---|
| white | chalk dust, dandelion down, gypsum dust |
| light gray | ash, basement dust, vault dust |
| gray | basalt fume, coal dust, zombie fog |
| black | obsidian powder, void gas |
| brown | canyon grit, drowned silt, dust, mangrove tannin, spores |
| red | crimson spores, nether fog |
| orange | cinder haze, copper dust, emberfall, red ochre |
| yellow | brimstone, exhaust, loess, pine pollen, pollen, reed pollen |
| lime | lush spores |
| green | nether gas, twisting spores |
| cyan | sculk motes, warped spores |
| purple | chorus musk, crystal bloom |
| magenta | chorus pollen |
| pink | cherry pollen |

**Materials without a color.** Clear air, water in any form, scents and the faint haze of a biome leave wool alone. They would otherwise recolor every wool build by the place it stands in. These are amethyst haze, avalanche powder, bog gas, cave breath, cave mist, conifer haze, drip spray, end haze, forest haze, frost hollow, gateway afterglow, glacial breath, grave wisp, ice crystals, kelp bloom, meadow haze, orchard bloom, peat mist, reef mist, saltpan haze, sea spray, snow haze, soul mist, thermal steam and void frost. A data pack can still give any of them a color.

**Wool.** A gas cell is 4×4×4 blocks. The gas has to be in the same cell as the wool, and each check recolors at most one block of it. Only the 16 vanilla wool blocks take part. Carpets, beds, banners and wool from other mods keep their color.

**Sheep.** A sheep reacts to the gas in the cell it stands in and changes at most one link per check. Its wool drops in the color it has at that moment, and lambs get their color from their parents' present colors.

## The original color

The mod records a color only for wool and sheep it has changed, and saves it with the chunk or the sheep. Vapor uses that record. The record goes away when

- the wool or sheep is back to its original color,
- the wool is broken, moved by a piston or replaced by anything else, new wool of the same color included, or
- the sheep is dyed.

After that its present color is the original one. Vapor doesn't affect wool or sheep without a record.

A chunk keeps up to 4096 recolored blocks. Past that, wool in the chunk that isn't recorded yet keeps its color. Vapor looks at up to 64 recorded blocks per check of a chunk, so no search through the world is needed. In each check it restores at most one block of every 4×4×4 gas cell, as the other gases do.

## Rules

The rules are in `data/<namespace>/atmosphere/atmosphere_to_wool/`. A higher-priority pack replaces a rule by its path, or turns it off with `{"enabled": false}`.

```json
{
  "material": "dynamicatmosphere:smoke",
  "toward": "black",
  "min_fullness": 0.1,
  "check_interval_ticks": 800,
  "chance_per_check": 0.05,
  "cost_on_success": 4
}
```

`toward` is a dye color such as `light_blue`, or `original`. A pack is refused, and the previous rules stay, when `toward` is a color that the color links don't have.
