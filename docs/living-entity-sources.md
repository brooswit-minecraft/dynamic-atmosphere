# Living entity emissions

Each JSON file under `data/<namespace>/atmosphere/living_entity_to_atmosphere/` defines one independent rule for one entity type. Override the same namespace and filename in a higher-priority datapack to tune it.

```json
{
  "entity": "minecraft:bee",
  "material": "dynamicatmosphere:orchard_bloom",
  "on": "travelling",
  "amount": 3,
  "check_interval_ticks": 120,
  "chance_per_check": 0.35,
  "medium": "air",
  "trait": "carrying_nectar",
  "min_speed": 0.01,
  "emission_position": "eyes"
}
```

This bee has a 35% chance every 120 ticks to emit three units near its eyes while flying with nectar. Checks are staggered across entities. All specified conditions must match.

| Field | Behavior |
| --- | --- |
| `entity`, `material` | Registry IDs of the living entity and atmosphere material. |
| `on` | `tick` checks any activity, `moving` requires horizontal movement, `travelling` includes vertical movement, and `sprinting` requires the entity's sprint flag. |
| `min_speed` | Minimum displacement in blocks during the sampled tick. Uses horizontal distance for `moving` and three-dimensional distance otherwise. Defaults to zero. |
| `medium` | `any` (default), `ground`, `air`, `water`, or `lava`. Air requires an airborne entity outside water and lava. |
| `standing_on` | Optional supporting block ID or block tag prefixed with `#`. Requires ground contact. |
| `trait` | `any` (default), `baby`, `burning`, `sleeping`, `aggressive`, `gliding`, `carrying_nectar` (bee), or `charged` (creeper). |
| `emission_position` | `feet` (default) or `eyes`. |
| `amount`, `chance_per_check` | Units emitted on success and probability per eligible check (0–1). |
| `check_interval_ticks`, `cooldown_ticks` | Ticks between checks and optional per-entity cooldown after successful emission. Omitting the interval uses the server producer interval. |

## New presets

| Entity | Material | Trigger and conditions |
| --- | --- | --- |
| player | dust | sprinting, ground, sand |
| player | red_ochre | sprinting, ground, red_sand |
| player | snow_haze | sprinting, ground, snow_block |
| horse | loess | moving, ground, dirt_path |
| donkey | dust | moving, ground, gravel |
| camel | canyon_grit | moving, ground, sand |
| armadillo | red_ochre | moving, ground, red_sand |
| rabbit | snow_haze | travelling, ground, snow_block |
| goat | chalk_dust | moving, ground, calcite |
| sheep | meadow_haze | moving, ground, grass_block, baby |
| pig | peat_mist | moving, ground, mud |
| fox | conifer_haze | tick, ground, podzol, sleeping |
| panda | forest_haze | moving, ground, podzol |
| bee | orchard_bloom | travelling, air, carrying_nectar |
| parrot | lush_spores | travelling, air |
| mooshroom | spores | moving, ground, mycelium |
| slime | slime | travelling, air |
| frog | reed_pollen | moving, ground, mud |
| turtle | dust | moving, ground, sand |
| axolotl | lush_spores | travelling, water |
| cod | drowned_silt | travelling, water |
| salmon | drip_spray | travelling, air |
| dolphin | sea_spray | travelling, air |
| tropical_fish | reef_mist | travelling, water |
| glow_squid | glow_gas | travelling, water |
| guardian | reef_mist | travelling, water |
| drowned | drowned_silt | travelling, water |
| polar_bear | glacial_breath | tick, ground, snow_block |
| stray | frost_hollow | moving, ground |
| husk | dust | moving, ground, sand |
| zombie | smoke | tick, burning |
| skeleton | ash | tick, burning |
| creeper | glow_gas | tick, charged |
| warden | sculk_motes | moving, ground |
| blaze | brimstone | tick, aggressive |
| magma_cube | basalt_fume | travelling, lava |
| wither_skeleton | soul_mist | moving, ground, soul_sand |
| hoglin | crimson_spores | moving, ground, crimson_nylium |
| enderman | warped_spores | moving, ground, warped_nylium |
| phantom | grave_wisp | travelling, air |
| shulker | end_haze | tick |
| allay | crystal_bloom | travelling, air |
