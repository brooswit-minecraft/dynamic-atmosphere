# Ore and powder essences

The 16 essences and their colors are described in [flower essences](flower-essences.md).

## Ore blocks

An ore block standing in the world gives off a trace of the essence of its color.

| Color | Vanilla ores | Common tags of other mods |
|---|---|---|
| red | redstone | ruby, cinnabar, garnet |
| orange | copper | topaz, thorium |
| yellow | gold, nether gold | sulfur, citrine |
| green | emerald | uranium, jade |
| cyan | none | zinc, apatite |
| blue | lapis | sapphire, cobalt |
| purple | none | amethyst, iolite |
| magenta | none | tourmaline |
| pink | none | rose quartz |
| brown | iron, ancient debris | monazite, bauxite |
| lime | none | peridot |
| light blue | diamond | osmium, aquamarine, aluminum |
| white | nether quartz | tin, salt, niter, certus quartz |
| light gray | none | silver, nickel, platinum, iridium |
| gray | none | lead, tungsten, titanium |
| black | coal | graphite, onyx |

**This is a slow trace source.** It is the one place where essence appears without anything being paid: the ore is never changed, used up or broken. To keep that harmless, each ore has a 5% chance per 2400 ticks to give off 8 units. That is half the rate of a flower. It stops once its cell is 3% full of that essence, and essence fades by itself.

- The ore must be a block in the world. Ore as an item, dropped, in a chest or in an item frame, gives off nothing.
- The ore's 4×4×4 cell needs some open space. An ore buried in solid stone gives off nothing.
- Breaking coal, copper and Nether ores still gives off their dust or brimstone, and Nether ore floors still give off brimstone.

The colors are the block tags `#dynamicatmosphere:essence_ores/<color>`. They hold the common `c:ores/<name>` tags, so an ore of another mod that uses one of those counts by itself. A datapack adds any other ore to the tag of its color. An ore in more than one of these tags gives off each of those essences, and glints in each of their colors. The amounts are in the 16 `<color>_ores.json` files in `atmosphere/block_to_atmosphere/`.

**Glints.** Now and then a small glowing speck of the same color shows on an open face of an ore. It is only a particle: it changes no light level, follows the player's particle setting, and `oreGlints` in the client config turns it off.

## Nether powders

Four colored powders turn into essence, 8 units of powder into 8 units of essence in the same cell.

| Powder | Essence |
|---|---|
| crimson spores | red |
| warped spores | cyan |
| twisting spores | green |
| brimstone | yellow |

Each cell at least 10% full has a 5% chance per 800 ticks. If the essence doesn't fit, nothing changes and the powder stays.

The files are in `atmosphere/atmosphere_to_essence/`:

| Setting | Meaning |
|---|---|
| `material` | the powder |
| `essence` | an essence named in the color graph |
| `cost_on_success` | units moved from the powder to the essence, at least 1 |
| `min_fullness`, `chance_per_check`, `check_interval_ticks` | as in the other cell rules |

Vapor, smoke, glow gas, slime, dust, obsidian powder, void gas, exhaust, zombie fog, Nether gas and Nether fog are kept by their own mechanics. Glowstone Gas and Slime Block Gas, and any other material marked `paid_only`, are kept for the layers they came from. A rule that names one of these as its powder is refused, and so is a color graph that makes a built-in one an essence. The previous rules then stay. No rule ships for soul mist, basalt fume, cinder haze or emberfall, because they are mist, smoke and embers, not powder.

The checks of these rules have a limit of their own, 64 per tick, next to the 128 that all older rules share. In a very busy world the powders may turn more slowly than the table says, and every older rule keeps the pace it had without them.
