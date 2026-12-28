# Natural spawn rates

Place one file per species at `data/<entity namespace>/atmosphere/natural_spawn/<entity path>.json`. For example, `data/minecraft/atmosphere/natural_spawn/hoglin.json` adjusts an eligible hoglin spawn. A higher-priority pack can replace that file or disable it with `{"enabled": false}`.

```json
{
  "base_rate": 1,
  "max_rate": 1.4,
  "modifiers": [
    {
      "material": "dynamicatmosphere:crimson_spores",
      "above_fullness": 0.12,
      "adjustment": 0.3,
      "scale_with_fullness": true
    },
    {
      "material": "dynamicatmosphere:brimstone",
      "above_fullness": 0.12,
      "adjustment": 0.1,
      "scale_with_fullness": true
    },
    {
      "material": "dynamicatmosphere:warped_spores",
      "above_fullness": 0.25,
      "adjustment": -0.4,
      "scale_with_fullness": true
    }
  ]
}
```

Each modifier reads its material’s fullness at the spawn position. The comparison to `above_fullness` is strict. With scaling enabled, the adjustment is multiplied by fullness (capped at 1). With scaling disabled, the entire adjustment applies once above the threshold. Adjustments add to `base_rate` and the result is clamped between zero and `max_rate`.

With only full crimson spores, an eligible hoglin keeps its original spawn and has a 30% chance of one extra attempt. With only full warped spores it has a 60% chance to spawn at all. At a configured rate of 2.4 the game keeps the original, queues one extra attempt and has a 40% chance to queue a second. Extra attempts need a valid nearby position. These rules act when the server processes an eligible natural spawn candidate, so they do not introduce species to new biomes.

Optional `dimension` and `exposed_only` restrict where a rule applies. Outside these restrictions normal spawning applies. The shipped zombie rule uses both to gate exposed Overworld zombies on vapor or void gas.

## Additional presets

All presets below start at rate 1 in clear air. Positive adjustments apply above 12% fullness and negative adjustments above 25%. Values shown are adjustments at full density.

| Species | Encouraged by | Further encouraged by | Suppressed by |
| --- | --- | --- | --- |
| cow | meadow_haze (+0.22) | pollen (+0.08) | smoke (-0.35) |
| sheep | dandelion_down (+0.24) | meadow_haze (+0.12) | ash (-0.28) |
| pig | peat_mist (+0.17) | forest_haze (+0.12) | cinder_haze (-0.28) |
| chicken | orchard_bloom (+0.2) | dandelion_down (+0.12) | smoke (-0.3) |
| horse | meadow_haze (+0.24) | loess (+0.1) | bog_gas (-0.25) |
| donkey | loess (+0.22) | dust (+0.1) | bog_gas (-0.2) |
| llama | canyon_grit (+0.18) | meadow_haze (+0.1) | ash (-0.25) |
| rabbit | dandelion_down (+0.26) | snow_haze (+0.12) | smoke (-0.3) |
| goat | chalk_dust (+0.2) | glacial_breath (+0.16) | bog_gas (-0.22) |
| armadillo | red_ochre (+0.24) | canyon_grit (+0.16) | peat_mist (-0.25) |
| fox | conifer_haze (+0.25) | pine_pollen (+0.12) | smoke (-0.28) |
| wolf | forest_haze (+0.2) | conifer_haze (+0.12) | exhaust (-0.22) |
| polar_bear | glacial_breath (+0.18) | ice_crystals (+0.1) | thermal_steam (-0.32) |
| panda | lush_spores (+0.18) | forest_haze (+0.1) | smoke (-0.3) |
| parrot | orchard_bloom (+0.2) | lush_spores (+0.12) | smoke (-0.34) |
| ocelot | forest_haze (+0.18) | lush_spores (+0.1) | ash (-0.24) |
| frog | reed_pollen (+0.24) | mangrove_tannin (+0.16) | saltpan_haze (-0.3) |
| mooshroom | spores (+0.22) | meadow_haze (+0.08) | ash (-0.28) |
| turtle | sea_spray (+0.2) | reef_mist (+0.1) | exhaust (-0.26) |
| cod | kelp_bloom (+0.22) | sea_spray (+0.12) | slime, slime_block_gas (-0.3 each) |
| salmon | drip_spray (+0.25) | glacial_breath (+0.1) | bog_gas (-0.25) |
| tropical_fish | reef_mist (+0.32) | kelp_bloom (+0.12) | drowned_silt (-0.32) |
| pufferfish | reef_mist (+0.22) | sea_spray (+0.1) | drowned_silt (-0.25) |
| squid | drowned_silt (+0.2) | kelp_bloom (+0.12) | thermal_steam (-0.3) |
| glow_squid | glow_gas, glowstone_gas (+0.25 each) | cave_mist (+0.12) | thermal_steam (-0.28) |
| dolphin | sea_spray (+0.2) | reef_mist (+0.12) | drowned_silt (-0.25) |
| axolotl | lush_spores (+0.25) | drip_spray (+0.12) | saltpan_haze (-0.3) |
| drowned | drowned_silt (+0.28) | mangrove_tannin (+0.12) | thermal_steam (-0.18) |
| guardian | reef_mist (+0.15) | sea_spray (+0.08) | peat_mist (-0.2) |
| skeleton | grave_wisp (+0.22) | chalk_dust (+0.1) | lush_spores (-0.16) |
| spider | basement_dust (+0.23) | cave_mist (+0.12) | smoke (-0.25) |
| creeper | cave_mist (+0.16) | forest_haze (+0.1) | cinder_haze (-0.22) |
| witch | bog_gas (+0.22) | peat_mist (+0.14) | frost_hollow (-0.18) |
| bogged | peat_mist (+0.28) | spores (+0.14) | saltpan_haze (-0.22) |
| enderman | chorus_musk (+0.24) | end_haze (+0.1) | drip_spray (-0.35) |
| ghast | nether_fog (+0.15) | soul_mist (+0.1) | warped_spores (-0.18) |
| magma_cube | basalt_fume (+0.26) | emberfall (+0.12) | void_frost (-0.3) |
| strider | thermal_steam (+0.22) | basalt_fume (+0.1) | frost_hollow (-0.35) |
| hoglin | crimson_spores (+0.3) | brimstone (+0.1) | warped_spores (-0.4) |
| piglin | crimson_spores (+0.18) | nether_fog (+0.08) | soul_mist (-0.28) |
| zombified_piglin | nether_gas (+0.22) | soul_mist (+0.14) | warped_spores (-0.16) |
| wither_skeleton | soul_mist (+0.2) | coal_dust (+0.12) | warped_spores (-0.18) |
| blaze | emberfall (+0.22) | brimstone (+0.14) | vapor (-0.3) |
