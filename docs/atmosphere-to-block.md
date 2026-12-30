# Atmosphere to block

A rule checks a loaded cell of its material at its tick interval. When fullness, available material and chance permit, it searches the cell for one eligible block. Successful checks change at most one position and spend the configured cost. Failed placement, unsuitable surroundings and growth at the maximum stage leave the material available.

Files belong in `data/<namespace>/atmosphere/atmosphere_to_block/`. Override by resource path; use `{"enabled":false}` to disable a preset.

* `replace` matches the input block. `minecraft:air` includes cave air. `block` sets the output.
* `support_block` optionally requires a specific block or block tag (`#namespace:tag`) immediately below the target. The output must also satisfy its normal survival check.
* `exposed_to` accepts `air`, `water`, or the default `any`. At least one of the six neighboring blocks must provide the requested exposure. Waterlogged neighbors count as water.
* `min_temperature` and `max_temperature` are inclusive. Adjusted biome temperature uses `daily_temperature_variation` (default 0.25).
* `copy_properties: true` carries shared block properties to a replacement, including facing, stair shape, slab type and waterlogging when supported by both blocks.
* `also_convert` lists further `replace` and `block` pairs for the same rule. They share its one check, chance and cost, so a success still changes one position. An unknown block fails the pack, unless its pair says `"required": false`, as in tags; such a pair is skipped while either block is missing. It cannot be combined with `increment_property` or `fluid_units`.
* `moisture` accepts `wet`, `dry` or the default `any`. A block is wet when it touches water, waterlogged neighbors included, or when it touches air and the vapor in its own cell is at least `wet_vapor_fullness` (default 0.5). Dry is exactly the opposite, so a wet rule and a dry rule with the same threshold never compete for one block. Vapor is only measured, not spent.
* `settle_layers` puts down one layer per success, through Layered Blocks, instead of a whole block. `replace` must be air and `block` must be a layered block of any mod. A new layer needs a sturdy dry face: below it, else above it over open air, else on one of its four sides. Only materials with a wall form in Layered Blocks 0.13.0 or newer (dirt, glowstone, slime, and any a mod adds) settle on walls. An existing stack of the same material stays on its side and takes one more until it holds `settle_layers` layers (1 to 16). Fluids and other blocks are never replaced.
* `required: false` skips the whole rule while its `block` or `replace` is missing. Otherwise an unknown block fails the pack.
* `increment_property` advances one integer property on the same block by one step, retaining all other state. A full snow layer or mature crop cannot consume material for another increment.
* `layered_snow: true` explicitly maps air → snow (new floor stack) or snow → snow with `increment_property: "layers"` (grow a floor stack, including legacy vanilla snow) into Layered Blocks snow. Each paid success adds exactly two sixteenths, preserves existing custom state, and requires dry vanilla-valid snow support. Full stacks and a 15/16 stack cannot accept a full increment; the rule refunds the attempted cost. It does not combine with property copying, additional pairs, one-layer settling, or fluid units. Unmarked rules keep their original behavior.
* `fluid_units` rules never leave liquid in midair: what does not top up liquid in the cell falls as one drop and is placed, level for level, where it lands (see [Falling drops](../README.md#falling-drops)). A drop spends the rule's cost once; whatever it cannot place goes back into the air.
* Fluid-unit rules retain their separate transfer behavior. Site and state-editing options apply to ordinary block rules.

## Examples

A cold avalanche cloud can build up a snow layer that is already on the ground. A separate snow haze rule starts new layers.

```json
{
  "material": "dynamicatmosphere:avalanche_powder",
  "replace": "minecraft:snow",
  "block": "minecraft:snow",
  "min_fullness": 0.42,
  "chance_per_check": 0.12,
  "cost_on_success": 25,
  "check_interval_ticks": 140,
  "layered_snow": true,
  "increment_property": "layers",
  "max_temperature": 0.5
}
```

## New presets

| Material | Input → output | Min fullness | Chance | Cost | Interval (ticks) | Site or state |
|---|---|---:|---:|---:|---:|---|
| ash | air → dynamicatmosphere:ash_layer | 0.18 | 12% | 24 | 120 | — |
| emberfall | air → dynamicatmosphere:ash_layer | 0.32 | 7% | 32 | 180 | — |
| cinder_haze | air → dynamicatmosphere:ash_layer | 0.4 | 4.5% | 40 | 200 | — |
| snow_haze | air → layered snow | 0.3 | 8% | 16 | 160 | layered_snow, max_temperature=0.5 |
| avalanche_powder | snow → layered snow +2/16 | 0.42 | 12% | 25 | 140 | layered_snow, increment_property=layers, max_temperature=0.5 |
| frost_hollow | air → layered snow | 0.35 | 6% | 20 | 200 | layered_snow, max_temperature=0.5 |
| ice_crystals | snow → layered snow +2/16 | 0.5 | 7% | 25 | 220 | layered_snow, increment_property=layers, max_temperature=0.5 |
| void_frost | air → layered snow | 0.48 | 6% | 25 | 240 | layered_snow, support_block=minecraft:end_stone |
| peat_mist | coarse_dirt → mud | 0.48 | 3.5% | 48 | 240 | exposed_to=water |
| mangrove_tannin | dirt → mud | 0.42 | 4% | 48 | 200 | exposed_to=water |
| drowned_silt | sand → clay | 0.52 | 2.5% | 64 | 260 | exposed_to=water |
| reef_mist | gravel → sand | 0.5 | 3% | 52 | 240 | exposed_to=water |
| sea_spray | coarse_dirt → gravel | 0.6 | 1.8% | 64 | 320 | exposed_to=water |
| loess | gravel → coarse_dirt | 0.57 | 2% | 60 | 300 | exposed_to=air |
| dust | grass_block → dirt → coarse_dirt, and their layers | 0.72 | 5% | 41 | 1200 | exposed_to=air, moisture=dry, copy_properties=true |
| dust | grass_block, dirt, coarse_dirt and their layers → mud | 0.5 | 5% | 41 | 1200 | moisture=wet, copy_properties=true |
| dust | stone, sandstone, red_sandstone, with their slabs and stairs, and stone layers → smooth | 0.72 | 5% | 41 | 1200 | exposed_to=air, copy_properties=true |
| dust | air → layered dirt, up to 4 layers | 0.6 | 5% | 32 | 1200 | moisture=dry, settle_layers=4 |
| glowstone_gas | air → layered glowstone, up to a full block | 0.6 | 5% | 64 | 1200 | settle_layers=16 |
| slime_block_gas | air → layered slime, up to 4 layers | 0.6 | 5% | 20 | 1200 | settle_layers=4 |
| red_ochre | sand → red_sand | 0.45 | 4.5% | 48 | 220 | exposed_to=air |
| red_ochre | terracotta → orange_terracotta | 0.62 | 2% | 64 | 300 | exposed_to=air |
| gypsum_dust | terracotta → white_terracotta | 0.6 | 2.5% | 64 | 300 | exposed_to=air |
| coal_dust | terracotta → gray_terracotta | 0.6 | 2.5% | 64 | 300 | exposed_to=air |
| cave_mist | cobblestone → mossy_cobblestone | 0.5 | 2.5% | 64 | 260 | exposed_to=air, copy_properties=true |
| drip_spray | stone_bricks → mossy_stone_bricks | 0.48 | 3% | 64 | 260 | exposed_to=air, copy_properties=true |
| cave_breath | cobblestone_stairs → mossy_cobblestone_stairs | 0.55 | 2.5% | 64 | 260 | exposed_to=air, copy_properties=true |
| forest_haze | cobblestone_slab → mossy_cobblestone_slab | 0.55 | 2.5% | 64 | 260 | exposed_to=air, copy_properties=true |
| forest_haze | cobblestone_wall → mossy_cobblestone_wall | 0.5 | 3% | 64 | 260 | exposed_to=air, copy_properties=true |
| drip_spray | stone_brick_stairs → mossy_stone_brick_stairs | 0.52 | 2.5% | 64 | 260 | exposed_to=air, copy_properties=true |
| peat_mist | stone_brick_slab → mossy_stone_brick_slab | 0.55 | 2.5% | 64 | 260 | exposed_to=air, copy_properties=true |
| cave_mist | stone_brick_wall → mossy_stone_brick_wall | 0.55 | 2.5% | 64 | 260 | exposed_to=air, copy_properties=true |
| sea_spray | cut_copper → exposed_cut_copper | 0.55 | 2.2% | 64 | 300 | exposed_to=air, copy_properties=true |
| sea_spray | cut_copper_slab → exposed_cut_copper_slab | 0.55 | 2.2% | 64 | 300 | exposed_to=air, copy_properties=true |
| sea_spray | cut_copper_stairs → exposed_cut_copper_stairs | 0.55 | 2.2% | 64 | 300 | exposed_to=air, copy_properties=true |
| thermal_steam | exposed_cut_copper → weathered_cut_copper | 0.5950000000000001 | 1.9% | 72 | 340 | exposed_to=air, copy_properties=true |
| thermal_steam | exposed_cut_copper_slab → weathered_cut_copper_slab | 0.5950000000000001 | 1.9% | 72 | 340 | exposed_to=air, copy_properties=true |
| thermal_steam | exposed_cut_copper_stairs → weathered_cut_copper_stairs | 0.5950000000000001 | 1.9% | 72 | 340 | exposed_to=air, copy_properties=true |
| cave_mist | weathered_cut_copper → oxidized_cut_copper | 0.64 | 1.6% | 80 | 380 | exposed_to=air, copy_properties=true |
| cave_mist | weathered_cut_copper_slab → oxidized_cut_copper_slab | 0.64 | 1.6% | 80 | 380 | exposed_to=air, copy_properties=true |
| cave_mist | weathered_cut_copper_stairs → oxidized_cut_copper_stairs | 0.64 | 1.6% | 80 | 380 | exposed_to=air, copy_properties=true |
| lush_spores | air → moss_carpet | 0.36 | 6.5% | 36 | 180 | support_block=minecraft:moss_block |
| forest_haze | air → fern | 0.52 | 3.5% | 48 | 240 | support_block=minecraft:podzol |
| conifer_haze | dirt → podzol | 0.55 | 2.5% | 64 | 300 | exposed_to=air |
| spores | air → brown_mushroom | 0.45 | 5.5% | 48 | 220 | support_block=minecraft:podzol |
| spores | air → red_mushroom | 0.5 | 3.5% | 48 | 260 | support_block=minecraft:mycelium |
| dandelion_down | air → dandelion | 0.44 | 4% | 40 | 240 | support_block=minecraft:grass_block |
| meadow_haze | air → short_grass | 0.46 | 4% | 40 | 240 | support_block=minecraft:grass_block |
| cherry_pollen | air → pink_petals | 0.42 | 5% | 40 | 220 | support_block=minecraft:grass_block |
| cherry_pollen | pink_petals → pink_petals | 0.48 | 5.5% | 40 | 220 | increment_property=flower_amount |
| orchard_bloom | azalea → flowering_azalea | 0.48 | 4.5% | 56 | 240 | — |
| orchard_bloom | azalea_leaves → flowering_azalea_leaves | 0.54 | 3.5% | 64 | 280 | copy_properties=true |
| pollen | wheat → wheat | 0.5 | 6% | 48 | 220 | increment_property=age |
| reed_pollen | dirt → rooted_dirt | 0.55 | 2.6% | 56 | 260 | exposed_to=water |
| crimson_spores | netherrack → crimson_nylium | 0.54 | 3.5% | 64 | 260 | exposed_to=air |
| warped_spores | netherrack → warped_nylium | 0.54 | 3.5% | 64 | 260 | exposed_to=air |
| crimson_spores | air → crimson_roots | 0.48 | 4% | 48 | 230 | support_block=minecraft:crimson_nylium |
| warped_spores | air → nether_sprouts | 0.48 | 4% | 48 | 230 | support_block=minecraft:warped_nylium |
| soul_mist | soul_soil → soul_sand | 0.62 | 2% | 72 | 320 | exposed_to=air |
| crystal_bloom | small_amethyst_bud → medium_amethyst_bud | 0.65 | 2% | 96 | 360 | copy_properties=true |
| crystal_bloom | medium_amethyst_bud → large_amethyst_bud | 0.65 | 2% | 96 | 360 | copy_properties=true |
| crystal_bloom | large_amethyst_bud → amethyst_cluster | 0.65 | 2% | 96 | 360 | copy_properties=true |
| vapor | cobblestone and stone_bricks, with their slabs, stairs, walls and layers → mossy | 0.5 | 5% | 33 | 1200 | exposed_to=air, copy_properties=true |
| smoke | stone_bricks, deepslate_bricks, deepslate_tiles, nether_bricks, polished_blackstone_bricks and their layers → cracked | 0.25 | 5% | 33 | 1200 | exposed_to=air, copy_properties=true |

### Vapor moss and smoke cracks

`vapor_moss.json` and `smoke_cracks.json` also reach blocks that players built. A cell that stays thick enough changes one exposed block about every 20 minutes on average, and each change takes 33 units, about 6% of a full open cell. The block has to share the material's four-block cell. Smoke also thins out by itself, so bricks crack only where something keeps feeding it. The layered pairs come from Layered Blocks and keep their layer count and floor or ceiling side; pairs that the installed release lacks are skipped. To keep builds unchanged, override a file with `{"enabled":false}`.

### Dust weathering

Four rules share the Dust in a cell, and each makes one change about every 20 minutes on average while the cell stays dusty enough. Wind plays no part.

* `dust_settles.json` lays thin dirt on floors, ledges, roofs and walls, one layer at a time up to a quarter block. It costs 32 units, twice what breaking a block releases, so digging the layers up again never pays for more. A layer rests only on a full dry face and hangs only over open air. Walls come last: a place with a floor or a roof uses that. Plants, carpets, fences, slabs with a low top, partial stacks and anything holding water carry none, and a stack that lost its full face stops growing.
* `dust_covers_grass.json` buries dry grass in two steps, first dirt and later coarse dirt. Grass can still spread back onto the dirt.
* `dust_mud.json` turns dirt, coarse dirt and grass into mud at wet sites. The dry steps never apply there, so wet always wins.
* `dust_smooths_stone.json` smooths exposed stone, sandstone and red sandstone. Vanilla has no smooth stone stairs, and Layered Blocks has no smooth sandstone layers yet, so stone stairs and sandstone layers stay as they are.

Like the vapor and smoke rules these reach player builds and spend material only on success. Override a file with `{"enabled":false}` to turn it off.

The older overfull deposit, set by `dust.gravelChance`, still works beside them and is not a datapack rule. It acts only on a cell holding more Dust than it has room for, ignores moisture, can build a stack up to a full block, and costs a quarter of the cell's current Dust. It needs the same firm, dry side as `dust_settles.json`.

### Glowstone and Slime settling

`glow_settles.json` and `slime_settles.json` turn thick Glowstone Gas and Slime Block Gas back into thin layers on floors, ledges, roofs and walls, on the same firm sides as Dust. They are the other half of [glowstone and slime giving off gas](block-sources.md#glowstone-and-slime): one layer costs exactly the gas that one layer gives, 64 or 20 units, so going back and forth never makes more of either. Glow Gas and Slime from shroomlights, slimes and other natural sources never settle. Glowstone can build up to a whole block again; slime stays a thin coat of at most four layers.

## Vapor condensation

The shipped `cold_water.json` rolls once per scheduled check. A successful placement converts one vapor unit into one finite water unit. Condensation samples the center of the cell before spending vapor. Temperature follows the biome and time of day. Humidity uses the biome's downfall value. Altitude is relative to the dimension's sea level.

At half fullness, temperature 0.5, sea level, and biome downfall 0.5 the environmental score is `base_chance`. Each factor shifts the log odds, so density and height can compensate for warmth, and thin or warm air can still condense.

```text
score = log(base_chance / (1 - base_chance))
      + fullness_weight * (fullness - 0.5)
      + cooling_weight  * (0.5 - local_temperature)
      + altitude_weight * (blocks_above_sea_level / 64)
      + humidity_weight * (biome_downfall - 0.5)
environmental_score = 1 / (1 + exp(-score))
```

Set a weight to zero to disregard that factor. The optional outer `chance_per_check` multiplier defaults to 1. Packs can continue using fixed temperature and fullness limits on fluid rules without a `condensation_chance` object. The 10-tick interval is the earliest opportunity, subject to the scheduler's work budget.

### Water formation by density

The shipped `formation_curve` gives the following probability of forming one unit of water per scheduled check at local temperature 0.5, sea level and biome downfall 0.5:

| Vapor fullness | Water formation chance |
| ---: | ---: |
| 25% | 2.5% |
| 50% | 10% |
| 75% | 25% |
| 100% or more | 50% |

Two quadratic segments meet smoothly at half fullness. `at_half_full` and `at_full` set the reference chances. `climate_weight` nudges the effective fullness using the difference between the local environmental score and its reference at the same density. The adjustment tapers to zero at empty and full, so the full-density rate is also the ceiling. The outer `chance_per_check` multiplies the result. Packs omitting `formation_curve` use the environmental score directly for water formation.

### Rain beneath vapor

The bundled vapor-to-water rule sets `condensation_chance.rain_threshold` to 0.50. A vapor cell rains from its lower face when its environmental score (including `chance_per_check`) reaches that value and the cell can pay the rule's vapor cost. The rain occupies the four-by-four footprint beneath the cell and each column stops at its first obstruction. Only rain-ready vapor makes rain: water and lava blocks never start it, and like any block they shelter the air beneath them. Local rain is a visual and positional weather effect; the normal scheduled condensation roll still controls actual water placement and vapor consumption. Omit `rain_threshold` to disable vapor rain for an individual condensation rule.

### Drips beneath exposed liquid

A water or lava block with open air immediately below it shows vanilla's warning drip from its lower face: `dripping_water` or `dripping_lava`, which then falls and lands as usual. A solid block or any liquid immediately below stops the drip. The effect is client-only and cosmetic.

Vanilla shows these drips only under a solid block with liquid above it; this case is new and vanilla's own drips are unchanged. The baseline is vanilla's animate tick, which visits random blocks near the player (667 iterations a tick, one block within 16 and one within 32) and spawns a fluid's warning drip on 1 in 10 visits, about once every 24 seconds per block nearby. Water drips keep that rate. Lava drips on every visit, ten times that rate, about once every 2.4 seconds per block. The drips ride those same visits, so there is no extra world scan, and they go through the normal particle path, so the client's particle setting and the particle engine's limits apply.
