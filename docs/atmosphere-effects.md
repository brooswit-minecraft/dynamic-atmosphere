# Atmospheric exposure and potion effects

Rules live in `data/<namespace>/atmosphere/atmosphere_to_effect_entity/`. An eligible cell rolls once per check and applies the configured potion effect to each qualifying living entity. Leaving the cell stops refreshes; the remaining duration counts down normally. Vanilla effect immunity and stacking apply. Any configured cost is charged once for the check if at least one application succeeds, or once for each creature with `cost_per_entity`.

| Field | Meaning |
|---|---|
| `material`, `effect` | Atmospheric material ID and registered mob effect ID. |
| `min_fullness`, `chance_per_check` | Minimum cell density and probability per eligible cell check. |
| `check_interval_ticks`, `duration_ticks`, `amplifier` | Check cadence, duration after application and zero-based effect amplifier. |
| `cost_on_success`, `cost_per_entity` | Units spent (default 0). With `cost_per_entity: true` every creature that gets or renews the effect costs that much, and the check stops when the cell runs out. |
| `exposure` | `eyes` (default), `feet` (entity position), or `body` (any bounding-box overlap). |
| `activity` | `any` (default), `on_ground`, `airborne` (off ground and outside water/lava), `eyes_in_water`, `sprinting`, or `burning`. |
| `affected_entities`, `excluded_entities` | Arrays of entity IDs or `#namespace:tag` selectors. Empty inclusion allows all living types. Exclusion takes precedence. Spectators are skipped. |
| `ambient`, `show_particles`, `show_icon` | Vanilla effect display settings. New presets use quiet ambient effects with visible status icons. |

For example, dense sculk reveals sprinting creatures first. At 82% fullness a separate rule can reveal a stationary creature as well.

```json
{
  "material": "dynamicatmosphere:sculk_motes",
  "effect": "minecraft:glowing",
  "min_fullness": 0.6,
  "duration_ticks": 80,
  "check_interval_ticks": 60,
  "exposure": "body",
  "activity": "sprinting",
  "ambient": true,
  "show_particles": false,
  "show_icon": true
}
```

## Added presets

| Material | Effect | Fullness | Contact / activity | Targets | Duration / interval (ticks) |
|---|---|---:|---|---|---:|
| pollen | speed | 0.22 | body / airborne | bee | 100 / 60 |
| orchard_bloom | regeneration | 0.45 | body / any | bee | 120 / 120 |
| cherry_pollen | speed | 0.25 | body / airborne | bee | 100 / 60 |
| dandelion_down | jump_boost | 0.32 | feet / on_ground | rabbit | 120 / 80 |
| meadow_haze | regeneration | 0.55 | feet / on_ground | sheep, cow, rabbit | 100 / 160 |
| conifer_haze | speed | 0.38 | feet / on_ground | fox, wolf | 100 / 80 |
| reed_pollen | jump_boost | 0.3 | feet / on_ground | frog | 100 / 60 |
| peat_mist | slowness | 0.62 | feet / on_ground | All except frog, slime | 60 / 60 |
| mangrove_tannin | slowness | 0.62 | body / eyes_in_water | zombie, drowned | 60 / 60 |
| kelp_bloom | dolphins_grace | 0.4 | body / eyes_in_water | player | 80 / 60 |
| reef_mist | water_breathing | 0.48 | eyes / eyes_in_water | player | 100 / 60 |
| sea_spray | speed | 0.32 | body / eyes_in_water | cod, salmon, tropical_fish | 100 / 80 |
| drowned_silt | blindness | 0.8 | eyes / eyes_in_water | player | 45 / 60 |
| thermal_steam | water_breathing | 0.65 | eyes / eyes_in_water | player | 80 / 60 |
| glacial_breath | slowness | 0.68 | body / any | All except stray, polar_bear, snow_golem | 65 / 60 |
| frost_hollow | slowness | 0.6 | feet / on_ground | All except stray, polar_bear, snow_golem | 60 / 60 |
| snow_haze | speed | 0.34 | feet / on_ground | rabbit | 100 / 80 |
| canyon_grit | slowness | 0.65 | feet / sprinting | player | 50 / 60 |
| chalk_dust | mining_fatigue | 0.75 | eyes / any | player | 70 / 80 |
| coal_dust | weakness | 0.72 | eyes / any | All living | 80 / 80 |
| smoke | blindness | 0.85 | eyes / any | player | 45 / 60 |
| ash | slowness | 0.7 | feet / sprinting | player | 50 / 60 |
| amethyst_haze | night_vision | 0.52 | eyes / any | player | 300 / 60 |
| sculk_motes | glowing | 0.6 | body / sprinting | All living | 80 / 60 |
| cave_breath | slow_falling | 0.5 | body / airborne | player | 60 / 40 |
| lush_spores | regeneration | 0.5 | body / eyes_in_water | axolotl | 110 / 120 |
| basement_dust | mining_fatigue | 0.75 | eyes / any | player | 65 / 80 |
| slime, slime_block_gas | jump_boost | 0.52 | feet / on_ground | slime, frog, player | 80 / 60 |
| glow_gas, glowstone_gas | glowing | 0.3 | body / any | All except armor_stand | 100 / 80, 4 units each |
| emberfall | glowing | 0.48 | body / burning | All living | 90 / 80 |
| brimstone | weakness | 0.72 | eyes / any | All except blaze, magma_cube, strider | 80 / 80 |
| basalt_fume | mining_fatigue | 0.72 | eyes / any | player | 65 / 80 |
| crimson_spores | strength | 0.68 | body / any | hoglin | 80 / 80 |
| warped_spores | speed | 0.46 | feet / on_ground | enderman, strider | 100 / 80 |
| soul_mist | glowing | 0.52 | body / any | skeleton, wither_skeleton, stray | 100 / 80 |
| end_haze | slow_falling | 0.55 | body / airborne | player | 65 / 40 |
| chorus_pollen | jump_boost | 0.46 | feet / on_ground | player | 90 / 60 |
| gateway_afterglow | glowing | 0.55 | body / any | player, enderman, endermite | 80 / 60 |
| sculk_motes | glowing | 0.82 | body / any | All living | 100 / 60 |
