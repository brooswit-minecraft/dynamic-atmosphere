# Block sources during play

These rules produce existing atmospheric materials from loaded blocks during normal play. Edit individual JSON files in `data/<namespace>/atmosphere/block_to_atmosphere/`. A higher-priority pack can override a shipped rule by path or supply `{"enabled": false}` at that path.

A block replacement evaluates the removed block and the placed block independently. A same-block property update can trigger `state_changed` when the previous state failed the filter and the new state matches it. Changing an unrelated property on an already-matching block produces no additional emission. Placement and removal rules can also use a state filter, as can surface (`sampled`) or volume (`sampled_volume`) sampling. Sample intervals and source cooldowns are measured in server ticks. Chance is per eligible event.

```json
{
  "block": "minecraft:sculk_sensor",
  "material": "dynamicatmosphere:sculk_motes",
  "on": "state_changed",
  "chance_per_check": 0.7,
  "amount": 14,
  "state": {
    "sculk_sensor_phase": "active"
  },
  "cooldown_ticks": 100
}
```

## Added rules

| Setting | Blocks | Trigger | Material | Chance | Units |
|---|---|---|---|---:|---:|
| Meadows | sunflower, peony, lilac, rose bush, blue orchid, cornflower | removed | pollen | 40% | 12 |
| Meadows | hay block | removed | meadow_haze | 70% | 18 |
| Meadows | pink petals, cherry leaves | removed | cherry_pollen | 45% | 14 |
| Meadows | bee nest, beehive | state_changed (honey_level=5) | pollen | 75% | 18 |
| Meadows | wheat | state_changed (age=7) | meadow_haze | 35% | 8 |
| Woodlands | oak leaves, birch leaves, dark oak leaves, jungle leaves | removed | forest_haze | 12% | 8 |
| Woodlands | spruce log, spruce wood | removed | conifer_haze | 28% | 14 |
| Woodlands | brown mushroom, red mushroom, mushroom stem, brown mushroom block, red mushroom block, mycelium | removed | spores | 55% | 14 |
| Woodlands | spore blossom, moss carpet | removed | lush_spores | 65% | 20 |
| Wetlands | mangrove roots, clay | removed | peat_mist | 24% | 12 |
| Wetlands | flowering azalea | placed | lush_spores | 30% | 8 |
| Coasts | tube coral, brain coral, bubble coral, fire coral, horn coral | removed (waterlogged=true) | reef_mist | 50% | 14 |
| Coasts | wet sponge | placed | sea_spray | 65% | 16 |
| Snow and ice | ice, packed ice | removed | ice_crystals | 50% | 15 |
| Snow and ice | snow, snow block | removed | snow_haze | 40% | 12 |
| Snow and ice | packed ice | placed | frost_hollow | 25% | 10 |
| Dry ground | coarse dirt, sandstone, cut sandstone, dead bush | removed | loess | 25% | 12 |
| Dry ground | red sand, terracotta, red terracotta, orange terracotta, yellow terracotta, brown terracotta | removed | red_ochre | 40% | 16 |
| Dry ground | diorite, bone block | removed | chalk_dust | 45% | 18 |
| Mining | coal ore, deepslate coal ore, coal block | removed | coal_dust | 80% | 22 |
| Mining | copper ore, deepslate copper ore, raw copper block | removed | copper_dust | 65% | 18 |
| Mining | amethyst block, medium amethyst bud, large amethyst bud | removed | amethyst_haze | 65% | 18 |
| Mining | budding amethyst | sampled_volume | crystal_bloom | 40% | 10 |
| Caves and ruins | dripstone block | removed | cave_mist | 28% | 14 |
| Caves and ruins | cobweb, bookshelf, chiseled bookshelf | removed | basement_dust | 70% | 16 |
| Caves and ruins | cracked stone bricks, chiseled tuff bricks, tuff bricks | removed | vault_dust | 30% | 14 |
| Caves and ruins | sculk, sculk vein | removed | sculk_motes | 50% | 16 |
| Caves and ruins | sculk sensor, calibrated sculk sensor | state_changed (sculk_sensor_phase=active) | sculk_motes | 70% | 14 |
| Caves and ruins | vault | state_changed (vault_state=ejecting) | vault_dust | 100% | 28 |
| Hearths | furnace, smoker, blast furnace, campfire | state_changed (lit=true) | cinder_haze | 75% | 18 |
| Hearths | soul campfire | state_changed (lit=true) | soul_mist | 80% | 20 |
| Hearths | ash layer | removed | ash | 55% | 8 |
| Nether | crimson fungus, crimson roots, nether wart block, weeping vines | removed | crimson_spores | 50% | 14 |
| Nether | warped fungus, warped roots, warped wart block | removed | warped_spores | 50% | 14 |
| Nether | twisting vines | removed | twisting_spores | 50% | 7 |
| Nether | warped fungus | placed | warped_spores | 35% | 8 |
| Nether | crimson fungus | placed | crimson_spores | 35% | 8 |
| Nether | shroomlight | removed | glow_gas | 75% | 11 |
| Nether | magma block | removed | emberfall | 38% | 18 |
| Nether | nether quartz ore, nether gold ore | removed | brimstone | 32% | 14 |
| Nether | soul sand | removed | soul_mist | 45% | 14 |
| End | end stone, end stone bricks, purpur pillar | removed | end_haze | 25% | 12 |
| End | chorus plant | removed | chorus_pollen | 40% | 14 |
| End | chorus flower | state_changed (age=5) | chorus_pollen | 65% | 16 |
| End | end sand | placed | void_frost | 12% | 8 |

## Recurring sources and Create stress

Edit or override the JSON files in `atmosphere/block_to_atmosphere/`, then use `/reload`. A same-path override containing only `{"enabled":false}` disables that source. Recurring smoke and kinetic dust are driven by these rules. The shared server work budget limits how many loaded chunks are serviced in a tick (`maxSmokeProducerChunksPerTick`). Sources of an essence have a budget of their own, half that size, so they never slow the others.

* `on: "ongoing"` checks all matching blocks in a bounded pass. `block` or `blocks` accepts block IDs and `#` block tags. `state` filters property values, including lists of eligible values. `amount_property` multiplies emission by an integer block property, such as the number of candles.
* `on: "create_rotation"` checks rotating kinetic block entities matching the selector. A stopped or overstressed part emits nothing. `min_abs_rpm` accepts either direction of rotation. Each point in `stress_curve` gives the expected units per successful check at a fraction of Create's network capacity. Points must run from load 0 to 1 in increasing order. Intermediate loads interpolate linearly; fractional units round probabilistically. Networks without positive capacity use the zero-load value.
* `on: "ongoing"` also accepts three ambient filters, checked only after the chance roll passes. `biome` takes a `#` biome tag and requires the source block to stand in that biome; a section whose biome palette cannot hold the tag is not scanned for that rule at all. `exposed_above: true` requires air directly above the source block, so only the open face of a floor emits. `max_fullness` (0 to 1) clamps each emission to the headroom left under that fraction of the destination cell's capacity for the rule's own material, so the source alone never fills a cell past it. That keeps ambient sources below thresholds that convert blocks, apply effects or spawn mobs.
* `takes_layer: true` makes an `ongoing` source pay with itself: each success takes one layer off the block and puts exactly `amount` units into the air. It is the only kind of source that may give a material marked `paid_only`. The selector names layered blocks, or full blocks that have a layered form, from any mod. Nothing is taken unless the whole amount fits under `max_fullness`, and the layer goes back if the air refuses the gas.
* `once_per_plant: true` counts a two-block plant once, by its lower half. Without it both halves match, and `state` can pick one.
* Both support `material`, `placement` (`above` or `at_block`), `chance_per_check`, and `check_interval_ticks`. Omitting the interval uses the server's producer interval. The shipped interval is 300 ticks.
* The recurring furnace, fire, campfire, lava, torch, lantern, candle, candle cake and blaze burner amounts come from their datapack files. Separate event-driven emissions such as fire ignition and lava removal retain their existing settings.

Flowers give off essence through `ongoing` rules too, with `once_per_plant`, so a tall flower counts once: see [flower essences](flower-essences.md).

### Glowstone and Slime

Glowstone and slime slowly turn into gas, one layer at a time. `glowstone_emits_layers.json` gives 64 Glowstone Gas (`glowstone_gas`) per layer and `slime_emits_layers.json` 20 Slime Block Gas (`slime_block_gas`) per layer. A full block becomes 15 layers, and the last layer leaves air. Layers on walls count too. Each block has a 1% chance a minute, and only while its cell is less than half full of that gas, so a closed room fills to half and then stops. A full block also needs open air beside it, so buried ones never empty from the inside, and one hanging free, with air above and below, stays whole, because its layers would have nothing to hold on to. Blocks at the very edge of loaded land wait until the land beside them is loaded.

Thick gas [settles back as layers](atmosphere-to-block.md#glowstone-and-slime-settling) at the same price. Player builds are included. To keep them unchanged, override the two files with `{"enabled":false}`.

New worlds follow the same rule: glowstone that the Nether generates gets no free gas with it.

Both gases look like Glow Gas and Slime and affect creatures the same way, but are kept apart from them. Their files say `"paid_only": true`: a datapack in which any other source gives them is refused when it loads. So every layer that settles was a layer before. Glow Gas and Slime still come from nature as before, keep their look, spawns and effects, and never settle, however thick they are or whatever they mix with. Gas saved in a world from before this change counts as free too:

| Gas | Source | Units | Chance |
|---|---|---:|---:|
| Glow Gas | a generated shroomlight, once | 28 | 28% |
| Glow Gas | a shroomlight in a Nether biome, while its cell is under 30% full | 2 | 5% every 300 ticks |
| Glow Gas | a broken shroomlight | 11 | 75% |
| Glow Gas | a generated sea lantern in water, in the Overworld, once | 18 | 8% |
| Glow Gas | a swimming glow squid | 2 | 35% every 180 ticks |
| Glow Gas | a glow squid that dies in water | 13 | 90% |
| Glow Gas | a charged creeper | 2 | 45% every 140 ticks |
| Glow Gas | lightning at a lightning rod | 16 | always, once per 40 ticks |
| Slime | a moving slime | 2 | 40% every 80 ticks |
| Slime | a slime that dies | 6 | 75% |
| Slime | the underground of slime chunks (`slime.undergroundEmission`) | 33 | 1 in `slime.undergroundChanceDenominator` per check |

There is one deliberate way from free gas to a block: thick, warm Slime still rains slimeballs, as it did before, and nine of them craft into a slime block, like those a slime drops. Set `slimePrecipitation.rainChance` to `0` to turn that off.

Ore blocks do as well, as a slow trace source that never uses up the ore: see [ore essences](ore-essences.md).

### Ambient Nether sources

Natural Nether ground and organic blocks emit a gentle, color-matched atmosphere through shared `ongoing` rules grouped by color family. Every rule uses `biome: "#minecraft:is_nether"`, so it works in the Nether dimension and in any other dimension that places Nether biomes, such as the Nether Depths overlay below Y=0, while Overworld builds made of the same blocks stay quiet. Floors emit only from an exposed top face into the air above. All rules run on the shared 300-tick recurring pass and stop at a low `max_fullness`.

| Rule | Blocks | Material | Placement | Chance | Units | Stops at |
|---|---|---|---|---:|---:|---:|
| nether_crimson_flora | crimson fungus, crimson roots, weeping vines, nether wart | crimson_spores | at block | 4% | 3 | 0.30 |
| nether_crimson_growth | crimson stem, crimson hyphae, nether wart block | crimson_spores | at block | 1% | 2 | 0.30 |
| nether_crimson_floor | crimson nylium | crimson_spores | above, exposed | 2% | 3 | 0.30 |
| nether_warped_flora | warped fungus, warped roots | warped_spores | at block | 4% | 3 | 0.30 |
| nether_warped_growth | warped stem, warped hyphae, warped wart block | warped_spores | at block | 1% | 2 | 0.30 |
| nether_warped_floor | warped nylium | warped_spores | above, exposed | 2% | 3 | 0.30 |
| nether_twisting_vines | twisting vines, nether sprouts | twisting_spores | at block | 8% | 4 | 0.35 |
| nether_soul_floor | soul sand, soul soil | soul_mist | above, exposed | 2% | 3 | 0.30 |
| nether_ashen_floor | blackstone, gilded blackstone, gravel | basalt_fume | above, exposed | 1% | 2 | 0.25 |
| nether_magma_floor | magma block | emberfall | above, exposed | 3% | 3 | 0.22 |
| nether_ore_floor | nether quartz ore, nether gold ore, ancient debris | brimstone | above, exposed | 2% | 3 | 0.30 |
| nether_fossil_floor | bone block | chalk_dust | above, exposed | 2% | 3 | 0.30 |
| nether_glow_growth | shroomlight | glow_gas | at block | 5% | 2 | 0.30 |
| nether_layered_soul_floor | floor-anchored layered soul sand and soul soil | soul_mist | above, exposed | 2% | 3 | 0.30 |
| nether_layered_ashen_floor | floor-anchored layered blackstone and layered gravel | basalt_fume | above, exposed | 1% | 2 | 0.25 |
| nether_layered_magma_floor | floor-anchored layered magma block | emberfall | above, exposed | 3% | 3 | 0.22 |

Layered Block Generation replaces natural Nether floors with Layered Blocks variants. The three `nether_layered_*` rules cover those, each through its own block tag (`dynamicatmosphere:layered_nether_soul_floor`, `layered_nether_ashen_floor`, `layered_nether_magma_floor`). Each tag lists the exact `dynamicterrain:layered_*` ids as optional entries, so the pack loads without Layered Blocks installed. The rules match only `anchor=floor` layers and otherwise copy the full-block rule's material, Nether biome gate, exposure, chance and cap. Layered basalt and layered smooth basalt stay inert like their full blocks.

Netherrack keeps its existing `nether_gas` volume sampling, glowstone [gives off its own layers](#glowstone-and-slime), and lava and fire their recurring smoke. Basalt, polished basalt and smooth basalt have no ambient rule. `twisting_spores` is a vivid green that rests near the floor of the dimension, so it hangs low in both the Nether and the Nether Depths layer.

[Wooden kinetics rule](../forge/src/main/resources/data/dynamicatmosphere/atmosphere/block_to_atmosphere/wooden_kinetic_dust.json) · [Furnace rule](../forge/src/main/resources/data/dynamicatmosphere/atmosphere/block_to_atmosphere/ongoing_furnaces.json)
