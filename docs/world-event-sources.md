# World event emissions

Place one rule per JSON file in `data/<namespace>/atmosphere/world_event_to_atmosphere/`. For example, a landing on red sand can kick up ochre:

```json
{
  "on": "game_event",
  "material": "dynamicatmosphere:red_ochre",
  "game_event": "minecraft:hit_ground",
  "near_block": "minecraft:red_sand",
  "amount": 10,
  "chance_per_check": 0.5,
  "cooldown_ticks": 60
}
```

| Field | Meaning |
| --- | --- |
| `on` | `explosion` (default) uses the existing blast hook. `game_event` listens for the registered event named by `game_event`. |
| `game_event` | Namespaced game event ID. Modded IDs work when the mod posts the event through Minecraft’s game-event system. |
| `near_block` | Optional exact block ID at the event position or one block directly below, sampled when the event arrives. |
| `dimension` | Optional dimension ID. |
| `material`, `amount` | Atmosphere material ID and number of units emitted on success. |
| `chance_per_check` | Probability per matching event, from 0 to 1. Defaults to 1. |
| `cooldown_ticks` | Minimum ticks between successful emissions for this rule at the same block position in the same dimension. Defaults to 0. |
| `enabled` | Set to false to disable this rule. |

Rules roll independently. The original blast dust and smoke use the explosion hook. Adding a separate rule for `minecraft:explode` can give a blast another emission. Frequent sounds or particle effects only qualify if the game posts the configured event.

## Additional presets

| Event | Material | Nearby block | Dimension | Units | Chance | Cooldown (ticks) |
| --- | --- | --- | --- | ---: | ---: | ---: |
| lightning_strike | smoke | Any | Any | 36 | 100% | 40 |
| lightning_strike | thermal_steam | water | Any | 48 | 100% | 40 |
| lightning_strike | glow_gas | lightning_rod | Any | 32 | 100% | 40 |
| lightning_strike | cinder_haze | netherrack | Any | 30 | 90% | 40 |
| prime_fuse | exhaust | Any | Any | 12 | 90% | 10 |
| splash | sea_spray | Any | Any | 6 | 22% | 120 |
| splash | mangrove_tannin | mud | Any | 12 | 65% | 80 |
| splash | kelp_bloom | kelp | Any | 10 | 55% | 100 |
| splash | drowned_silt | clay | Any | 14 | 60% | 100 |
| hit_ground | dust | sand | Any | 10 | 50% | 60 |
| hit_ground | red_ochre | red_sand | Any | 10 | 50% | 60 |
| hit_ground | snow_haze | snow_block | Any | 12 | 60% | 60 |
| hit_ground | avalanche_powder | powder_snow | Any | 16 | 65% | 60 |
| hit_ground | chalk_dust | calcite | Any | 10 | 50% | 60 |
| hit_ground | crimson_spores | crimson_nylium | Any | 9 | 45% | 80 |
| hit_ground | warped_spores | warped_nylium | Any | 9 | 45% | 80 |
| hit_ground | soul_mist | soul_sand | Any | 10 | 45% | 100 |
| projectile_land | loess | dirt | Any | 6 | 35% | 40 |
| projectile_land | canyon_grit | terracotta | Any | 8 | 45% | 40 |
| projectile_land | coal_dust | coal_block | Any | 9 | 55% | 40 |
| projectile_land | amethyst_haze | amethyst_block | Any | 9 | 60% | 40 |
| teleport | chorus_musk | Any | the_end | 18 | 70% | 60 |
| teleport | warped_spores | Any | the_nether | 14 | 55% | 60 |
| teleport | end_haze | Any | overworld | 12 | 55% | 60 |
| shriek | sculk_motes | Any | Any | 42 | 100% | 100 |
| sculk_sensor_tendrils_clicking | sculk_motes | Any | Any | 8 | 40% | 100 |
| instrument_play | cave_breath | Any | Any | 10 | 45% | 160 |
| jukebox_play | basement_dust | jukebox | Any | 8 | 40% | 160 |
| note_block_play | crystal_bloom | amethyst_block | Any | 8 | 45% | 120 |
| container_open | vault_dust | barrel | Any | 6 | 25% | 300 |
| container_open | void_gas | ender_chest | Any | 12 | 55% | 140 |
| block_open | basement_dust | iron_trapdoor | Any | 6 | 30% | 140 |
| block_activate | copper_dust | copper_block | Any | 10 | 60% | 100 |
| fluid_pickup | drip_spray | Any | Any | 6 | 35% | 60 |
| fluid_place | thermal_steam | Any | the_nether | 12 | 50% | 80 |
| explosion | basalt_fume | Any | the_nether | 32 | 75% | 20 |
| explosion | void_frost | Any | the_end | 24 | 65% | 20 |
| explosion | sea_spray | water | Any | 32 | 90% | 20 |
