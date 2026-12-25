# Wool and sheep

Colored gases recolor wool blocks and sheep, one link of the [color links](flower-essences.md#how-colors-are-linked) at a time. Vapor leads them back to the color they had before.

| Gas | Leads wool and sheep toward | Least fullness | Chance per 800 ticks | Units spent |
|---|---|---|---|---|
| any essence | its own color | none | 10% | 2 |
| smoke | black | 10% | 5% | 4 |
| slime | green | 5% | 10% | 4 |
| glow gas | yellow | 5% | 10% | 4 |
| vapor | the original color | 5% | 10% | 4 |

Units are spent only when a block or a sheep changes color. Smoke, slime and glow gas are used up by this like any other cost, and never turn into essence.

**Wool.** A gas cell is 4×4×4 blocks. The gas has to be in the same cell as the wool, and each check recolors at most one block of it. Only the 16 vanilla wool blocks take part. Carpets, beds, banners and wool from other mods keep their color.

**Sheep.** A sheep reacts to the gas in the cell it stands in and changes at most one link per check. Its wool drops in the color it has at that moment, and lambs get their color from their parents' present colors.

## The original color

The mod records a color only for wool and sheep it has changed, and saves it with the chunk or the sheep. Vapor uses that record. The record goes away when

- the wool or sheep is back to its original color,
- the wool is broken, moved by a piston or replaced by anything else, or
- the sheep is dyed.

After that its present color is the original one. Vapor doesn't affect wool or sheep without a record.

A chunk keeps up to 4096 recolored blocks. Past that, wool in the chunk that isn't recorded yet keeps its color. Vapor looks at up to 64 recorded blocks per check of a chunk, so no search through the world is needed.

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
