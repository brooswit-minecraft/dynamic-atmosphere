# Entity death emissions

Place one JSON file per rule under `data/<namespace>/atmosphere/entity_death_to_atmosphere/`. Each matching rule rolls once at the victim’s position when the server handles the death. A zombie killed by fire can release its usual fog and a separate puff of smoke.

```json
{
  "entity": "minecraft:player",
  "material": "dynamicatmosphere:drip_spray",
  "amount": 20,
  "chance_per_check": 1,
  "damage_type": "#minecraft:is_drowning",
  "in_water": true
}
```

| Field | Meaning |
| --- | --- |
| `entity`, `material` | Victim entity type and material to emit. |
| `damage_type` | Optional exact ID of the final damage source, or a damage-type tag prefixed with `#`. Custom damage types and tags use the same syntax. |
| `in_water` | Optional. True requires the victim to be in water at death. False requires it to be outside water. |
| `amount`, `chance_per_check` | Units to emit and probability per eligible death (0–1). Both default to 1. |
| `enabled` | Set to false in a higher-priority pack at the same path to disable a preset. |

## New presets

| Victim | Material | Conditions | Amount | Chance |
| --- | --- | --- | ---: | ---: |
| bee | pollen | Any death | 12 | 80% |
| mooshroom | spores | Any death | 24 | 90% |
| silverfish | basement_dust | Any death | 14 | 80% |
| cave_spider | cave_mist | Any death | 18 | 65% |
| slime | slime | Any death | 12 | 75% |
| bogged | bog_gas | Any death | 26 | 85% |
| breeze | cave_breath | Any death | 36 | 100% |
| warden | sculk_motes | Any death | 80 | 100% |
| creeper | exhaust | Any death | 18 | 75% |
| skeleton | chalk_dust | Any death | 14 | 65% |
| wither_skeleton | coal_dust | Any death | 30 | 85% |
| zombie_villager | grave_wisp | Any death | 20 | 75% |
| vex | grave_wisp | Any death | 12 | 70% |
| evoker | vault_dust | Any death | 26 | 80% |
| witch | bog_gas | Any death | 18 | 65% |
| enderman | chorus_musk | Any death | 32 | 85% |
| endermite | void_gas | Any death | 16 | 75% |
| ender_dragon | gateway_afterglow | Any death | 120 | 100% |
| wither | soul_mist | Any death | 96 | 100% |
| ghast | nether_fog | Any death | 42 | 95% |
| magma_cube | basalt_fume | Any death | 16 | 80% |
| hoglin | crimson_spores | Any death | 18 | 65% |
| zoglin | grave_wisp | Any death | 26 | 85% |
| strider | thermal_steam | in water | 28 | 90% |
| snow_golem | vapor | #is_fire | 24 | 100% |
| snow_golem | drip_spray | drown | 18 | 100% |
| drowned | drowned_silt | in water | 24 | 90% |
| elder_guardian | reef_mist | in water | 72 | 100% |
| glow_squid | glow_gas | in water | 26 | 90% |
| squid | drowned_silt | in water | 18 | 80% |
| tropical_fish | reef_mist | in water | 8 | 55% |
| pufferfish | reef_mist | in water | 12 | 70% |
| cod | drowned_silt | in water | 8 | 50% |
| salmon | drip_spray | in water | 10 | 65% |
| axolotl | lush_spores | in water | 14 | 70% |
| turtle | sea_spray | in water | 18 | 75% |
| dolphin | sea_spray | in water | 24 | 85% |
| skeleton | ash | #is_fire | 12 | 80% |
| zombie | smoke | #is_fire | 16 | 90% |
| husk | smoke | #is_fire | 12 | 80% |
| player | ice_crystals | #is_freezing | 24 | 100% |
| player | drip_spray | #is_drowning, in water | 20 | 100% |
| player | ash | #is_fire | 18 | 100% |
| player | dust | #is_fall | 20 | 85% |
| creeper | cinder_haze | #is_explosion | 22 | 90% |
| goat | canyon_grit | #is_fall | 16 | 75% |
| spider | ash | #is_fire | 12 | 75% |
| iron_golem | red_ochre | #is_explosion | 36 | 85% |
| allay | crystal_bloom | Any death | 18 | 90% |
