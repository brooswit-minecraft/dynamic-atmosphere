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
| Nether | warped fungus, warped roots, warped wart block, twisting vines | removed | warped_spores | 50% | 14 |
| Nether | warped fungus | placed | warped_spores | 35% | 8 |
| Nether | crimson fungus | placed | crimson_spores | 35% | 8 |
| Nether | shroomlight, glowstone | removed | glow_gas | 75% | 22 |
| Nether | magma block | removed | emberfall | 38% | 18 |
| Nether | nether quartz ore, nether gold ore | removed | brimstone | 32% | 14 |
| Nether | soul sand | removed | soul_mist | 45% | 14 |
| End | end stone, end stone bricks, purpur pillar | removed | end_haze | 25% | 12 |
| End | chorus plant | removed | chorus_pollen | 40% | 14 |
| End | chorus flower | state_changed (age=5) | chorus_pollen | 65% | 16 |
| End | end sand | placed | void_frost | 12% | 8 |

## Recurring combustion and machine wear

Lit furnaces, blast furnaces, smokers, campfires and soul campfires emit smoke above the block on each smoke producer visit (20 units by default). Fire emits 40, lava emits 4, and torches or lanterns emit 2. Lit candles emit 2 units per flame, including a single flame on a candle cake. Heated Create blaze burners use the furnace amount. These ongoing checks use the server's `runtime.producerIntervalTicks` (300 by default) and the bounded chunk scheduler. An ignition puff configured by a block transition is a separate, one-time emission.

With Create installed, each rotating block in `#dynamicatmosphere:wooden_kinetics` gets one dust check per Dust producer visit. The expected yield is `0.25 + 1.75 × network stress / network capacity` units, with the load fraction clamped to 0–1. Fractional units are rolled probabilistically. A wheel turning in reverse sheds the same amount; a stopped or overstressed part produces none. Edit the block tag in a datapack to change which wooden parts or add-on machines participate.
