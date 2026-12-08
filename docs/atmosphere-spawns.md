# Atmosphere-triggered encounters

Place a rule in `data/<namespace>/atmosphere/atmosphere_to_spawn_entity/`. Each eligible loaded atmosphere cell rolls its own chance on its configured interval. A successful roll searches the cell for room for one entity. The event pays the configured material cost on a successful join. Failed habitat checks, full local populations, blocked sites and canceled joins retain the material. These are direct event spawns, separate from natural-spawn rate adjustments.

```json
{
  "material": "dynamicatmosphere:kelp_bloom",
  "entity": "minecraft:cod",
  "spawn_site": "water",
  "min_fullness": 0.32,
  "chance_per_check": 0.03,
  "cost_on_success": 40,
  "check_interval_ticks": 280,
  "nearby_limit": 5,
  "nearby_radius": 24,
  "dimension": "minecraft:overworld",
  "biome": "#minecraft:is_ocean"
}
```

| Field | Meaning |
|---|---|
| `spawn_site` | `air` (default), `ground` (air over a sturdy upper face), `water` (water at the feet), or `lava_surface` (air directly above lava). The entity's spawn box needs clearance. |
| `dimension`, `biome` | Optional dimension ID and biome tag, e.g. `#minecraft:is_ocean`. |
| `sky`, `require_rain` | `any` (default), `open` or `covered`; optional precipitation at the candidate position. |
| `min_y`, `max_y`, `min_light`, `max_light` | Inclusive block Y and local brightness bounds. |
| `start_day_tick`, `end_day_tick` | Inclusive ticks from 0 to 23999. A start later than the end spans midnight. Fixed-time dimensions use their own clock. |
| `support_block` | Optional exact block ID or block tag required directly beneath the spawn position. |
| `nearby_limit`, `nearby_radius` | Count living entities of the same type in the cell's bounding box expanded on all sides (default 24 blocks). A limit of zero disables this check. Counts include entities from other rules or natural spawns. |
| `min_fullness`, `chance_per_check`, `check_interval_ticks` | Minimum cell density, chance per eligible check and server tick interval. |
| `cost_on_success`, `cost_capacity_fraction` | Spend the greater of the flat cost or the rounded fraction of cell capacity. |

Mob spawning must be enabled. Hostile-category encounters also require a difficulty above Peaceful.

## Bundled encounters

| Material | Entity | Site | Min fullness | Chance | Interval | Cost | Nearby limit |
|---|---|---|---:|---:|---:|---:|---:|
| pollen | bee | air | 0.25 | 2.5% | 300 | 48 | 3 |
| orchard_bloom | bee | air | 0.32 | 2% | 320 | 52 | 3 |
| cherry_pollen | bee | air | 0.32 | 1.8% | 320 | 48 | 3 |
| dandelion_down | rabbit | ground | 0.35 | 2% | 340 | 48 | 3 |
| meadow_haze | sheep | ground | 0.55 | 0.9% | 480 | 80 | 3 |
| conifer_haze | fox | ground | 0.48 | 1.5% | 420 | 72 | 2 |
| pine_pollen | rabbit | ground | 0.38 | 1.6% | 380 | 52 | 3 |
| peat_mist | frog | ground | 0.38 | 2.4% | 300 | 52 | 3 |
| bog_gas | frog | ground | 0.32 | 3.5% | 280 | 48 | 3 |
| reed_pollen | frog | ground | 0.42 | 1.8% | 360 | 56 | 3 |
| kelp_bloom | cod | water | 0.32 | 3% | 280 | 40 | 5 |
| drowned_silt | squid | water | 0.4 | 1.8% | 360 | 64 | 3 |
| reef_mist | tropical_fish | water | 0.3 | 3.5% | 280 | 36 | 6 |
| reef_mist | pufferfish | water | 0.58 | 0.9% | 460 | 72 | 2 |
| sea_spray | turtle | ground | 0.52 | 1.2% | 480 | 80 | 3 |
| glacial_breath | salmon | water | 0.42 | 2.2% | 320 | 52 | 4 |
| cave_mist | glow_squid | water | 0.42 | 1.8% | 360 | 72 | 3 |
| lush_spores | axolotl | water | 0.55 | 1.2% | 460 | 84 | 2 |
| drip_spray | bat | air | 0.38 | 2.4% | 300 | 48 | 4 |
| amethyst_haze | bat | air | 0.4 | 2% | 340 | 52 | 4 |
| basement_dust | spider | ground | 0.65 | 0.5% | 480 | 96 | 2 |
| vault_dust | silverfish | ground | 0.62 | 0.6% | 440 | 80 | 2 |
| sculk_motes | bat | air | 0.46 | 1.6% | 380 | 52 | 3 |
| canyon_grit | husk | ground | 0.65 | 0.6% | 500 | 100 | 2 |
| snow_haze | stray | ground | 0.64 | 0.6% | 500 | 100 | 2 |
| ice_crystals | polar_bear | ground | 0.65 | 0.5% | 600 | 120 | 2 |
| spores | mooshroom | ground | 0.6 | 0.9% | 480 | 84 | 3 |
| forest_haze | parrot | air | 0.48 | 1.2% | 400 | 64 | 3 |
| red_ochre | armadillo | ground | 0.42 | 1.8% | 360 | 64 | 3 |
| nether_fog | strider | lava_surface | 0.48 | 2% | 360 | 72 | 3 |
| brimstone | strider | lava_surface | 0.5 | 1.8% | 400 | 72 | 3 |
| basalt_fume | magma_cube | ground | 0.72 | 0.4% | 500 | 120 | 2 |
| crimson_spores | hoglin | ground | 0.72 | 0.4% | 550 | 140 | 2 |
| warped_spores | enderman | ground | 0.72 | 0.4% | 540 | 128 | 2 |
| grave_wisp | skeleton | ground | 0.68 | 0.5% | 480 | 96 | 2 |
| chorus_musk | enderman | ground | 0.64 | 0.6% | 480 | 108 | 3 |
| void_frost | endermite | ground | 0.72 | 0.3% | 500 | 112 | 2 |

The original three encounters remain: smoke ghasts (one nearby within 48 blocks of the cell), cave-roost bats (four within 24), and gateway-afterglow endermites (two within 24).
