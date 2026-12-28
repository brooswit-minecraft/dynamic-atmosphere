# Worldgen atmosphere catalog

The presets give common terrain a low chance to emit and use higher chances for landmarks such as spore blossoms and chorus flowers. Source blocks stay intact. Placement and chance can be tuned independently per rule. Material colors are atmospheric tints; all listed materials use the existing volume renderer.

| Material ID | Appearance | Base resting Y |
|---|---|---:|
| `pollen` | Golden haze over flower meadows | 78 |
| `cherry_pollen` | Rose-colored air around flowering cherry canopies | 84 |
| `forest_haze` | Soft green haze among broadleaf trees | 78 |
| `conifer_haze` | Cool gray-green air in spruce stands | 88 |
| `spores` | Earthy haze around mushrooms and decaying forest floors | 62 |
| `peat_mist` | Gray-green ground mist over wet organic soil | 62 |
| `sea_spray` | Pale salt haze just above open ocean water | 65 |
| `ice_crystals` | Blue-white ice haze above cold surfaces | 97 |
| `loess` | Fine buff dust over dry earth and weathered masonry | 68 |
| `red_ochre` | Rust-red mineral dust in badlands | 71 |
| `chalk_dust` | Pale dust along exposed calcite and limestone-like deposits | 57 |
| `cave_mist` | Cool blue-gray air released by cave events such as breaking dripstone; caves no longer fill with it on their own (cave fog is vapor) | -8 |
| `lush_spores` | Fern-green spores in lush cave pockets | 30 |
| `amethyst_haze` | Lilac pockets inside exposed geodes | 24 |
| `sculk_motes` | Deep teal haze around sculk growth | -42 |
| `coal_dust` | Soot-gray mineral dust at exposed coal seams | 25 |
| `copper_dust` | Ruddy dust at copper ore and copper ruins | 40 |
| `ash` | Dry gray ash over basalt and blackstone | 44 |
| `brimstone` | Yellow mineral haze around magma and lava | 38 |
| `crimson_spores` | Muted red spore clouds in crimson growth | 56 |
| `warped_spores` | Blue-green spore clouds in warped growth | 60 |
| `soul_mist` | Low cyan mist along soul sand and soul soil | 38 |
| `end_haze` | Desaturated lavender haze along End island edges | 63 |
| `chorus_pollen` | Purple pollen near the tips of chorus growth | 77 |
| `cinder_haze` | Warm haze around ember-lit ruins | 72 |
| `vault_dust` | Aged olive-gray dust in trial chambers and strongholds | 25 |
| `reef_mist` | Sea-green haze at exposed reef edges | 64 |
| `meadow_haze` | Faint warm air at the tops of grass and crops | 72 |
| `basement_dust` | Stale brown dust around dungeon and mineshaft fittings | 36 |
| `snow_haze` | Dry white haze on exposed snowfields | 110 |

The base heights above apply in the middle temperature band. The supplied materials use offsets of −8 blocks below 0.5 and +12 blocks at 0.8 or above. Dimension settings govern whether altitude drift applies.

## Presets using these and existing materials

| Rule | Generated source blocks | Material | Chance | Units |
|---|---|---|---:|---:|
| `wildflowers` | dandelion, poppy, blue orchid, allium, azure bluet, oxeye daisy, cornflower, lily of the valley, orange tulip, red tulip, pink tulip, white tulip | `pollen` | 18% | 10 |
| `tall_flowers` | sunflower, lilac, rose bush, peony | `pollen` | 12% | 14 |
| `bee_nests` | bee nest, beehive, flowering azalea, flowering azalea leaves | `pollen` | 14% | 16 |
| `cherry_canopy` | cherry leaves, pink petals | `cherry_pollen` | 3.5% | 14 |
| `broadleaf_canopy` | oak leaves, birch leaves, dark oak leaves, acacia leaves, jungle leaves, mangrove leaves | `forest_haze` | 0.7% | 10 |
| `spruce_canopy` | spruce leaves, spruce log, spruce wood | `conifer_haze` | 0.9% | 12 |
| `forest_trunks` | oak log, birch log, dark oak log, jungle log, acacia log, oak wood, birch wood, jungle wood, dark oak wood, acacia wood | `forest_haze` | 0.4% | 7 |
| `forest_floor` | podzol, mycelium, rooted dirt, brown mushroom, red mushroom | `spores` | 4.5% | 14 |
| `giant_mushrooms` | brown mushroom block, red mushroom block, mushroom stem | `spores` | 3.5% | 12 |
| `woodland_undergrowth` | fern, large fern, sweet berry bush, vine, cocoa, bamboo, bamboo sapling | `forest_haze` | 1.8% | 9 |
| `young_growth` | oak sapling, spruce sapling, birch sapling, jungle sapling, acacia sapling, dark oak sapling, cherry sapling, mangrove propagule | `pollen` | 6% | 8 |
| `grasslands` | grass block, short grass, tall grass | `meadow_haze` | 0.3% | 8 |
| `farmland` | wheat, carrots, potatoes, beetroots, melon stem, pumpkin stem, attached melon stem, attached pumpkin stem, hay block | `meadow_haze` | 3.2% | 10 |
| `reed_beds` | sugar cane, lily pad, mangrove roots, mangrove log | `peat_mist` | 3.5% | 12 |
| `wet_clay` | clay | `peat_mist` | 1.2% | 10 |
| `ocean_surface` | water | `sea_spray` | 7.5% | 14 |
| `coastal_sand` | sand, gravel | `sea_spray` | 4.5% | 12 |
| `coral_edges` | tube coral block, tube coral, tube coral fan, tube coral wall fan, brain coral block, brain coral, brain coral fan, brain coral wall fan, bubble coral block, bubble coral, bubble coral fan, bubble coral wall fan, fire coral block, fire coral, fire coral fan, fire coral wall fan, horn coral block, horn coral, horn coral fan, horn coral wall fan | `reef_mist` | 11% | 12 |
| `ocean_ruins` | prismarine, prismarine bricks, dark prismarine, sea lantern, wet sponge, sponge | `reef_mist` | 2.5% | 12 |
| `frozen_edges` | ice, blue ice, packed ice, frosted ice | `ice_crystals` | 3.5% | 14 |
| `snowfields` | snow, snow block, powder snow | `snow_haze` | 3.5% | 12 |
| `dry_scrub` | dead bush, cactus, coarse dirt, dirt path, gravel | `loess` | 1.8% | 12 |
| `badlands_strata` | red sand, red sandstone, cut red sandstone, chiseled red sandstone, smooth red sandstone, terracotta, white terracotta, orange terracotta, magenta terracotta, light blue terracotta, yellow terracotta, lime terracotta, pink terracotta, gray terracotta, light gray terracotta, cyan terracotta, purple terracotta, blue terracotta, brown terracotta, green terracotta, red terracotta, black terracotta | `red_ochre` | 1.7% | 12 |
| `sandstone_bluffs` | sandstone, smooth sandstone, cut sandstone, chiseled sandstone, sandstone stairs, sandstone slab, sandstone wall | `loess` | 2.3% | 12 |
| `calcite_bluffs` | calcite, diorite, polished diorite, bone block | `chalk_dust` | 2.6% | 12 |
| `lush_caves` | moss block, moss carpet, azalea, azalea leaves, hanging roots, small dripleaf, big dripleaf, big dripleaf stem, cave vines, cave vines plant | `lush_spores` | 3.7% | 12 |
| `spore_blossoms` | spore blossom | `lush_spores` | 90% | 36 |
| `geodes` | amethyst block, budding amethyst, small amethyst bud, medium amethyst bud, large amethyst bud, amethyst cluster | `amethyst_haze` | 8.5% | 16 |
| `deep_dark` | sculk, sculk vein, sculk catalyst, sculk shrieker, sculk sensor, calibrated sculk sensor | `sculk_motes` | 4.7% | 14 |
| `coal_seams` | coal ore, deepslate coal ore, coal block | `coal_dust` | 5% | 12 |
| `copper_seams` | copper ore, deepslate copper ore, raw copper block | `copper_dust` | 5% | 12 |
| `ore_faces` | iron ore, deepslate iron ore, gold ore, deepslate gold ore, raw iron block, raw gold block, lapis ore, deepslate lapis ore, redstone ore, deepslate redstone ore, diamond ore, deepslate diamond ore, emerald ore, deepslate emerald ore | `dust` | 2.4% | 10 |
| `basalt_deltas` | basalt, smooth basalt, polished basalt, blackstone, gilded blackstone | `ash` | 2.4% | 14 |
| `magma_vents` | magma block | `brimstone` | 15% | 22 |
| `nether_lava` | lava | `brimstone` | 5.5% | 18 |
| `crimson_forest` | crimson nylium, crimson fungus, crimson roots, crimson stem, crimson hyphae, nether wart block, weeping vines, weeping vines plant | `crimson_spores` | 3.3% | 14 |
| `warped_forest` | warped nylium, warped fungus, warped roots, warped stem, warped hyphae, warped wart block, twisting vines, twisting vines plant, nether sprouts | `warped_spores` | 3.3% | 14 |
| `soul_valley` | soul sand, soul soil, soul fire, soul lantern, soul campfire | `soul_mist` | 4% | 16 |
| `shroomlights` | shroomlight | `glow_gas` | 28% | 18 |
| `nether_fortresses` | nether bricks, cracked nether bricks, chiseled nether bricks, red nether bricks, nether brick fence, nether brick stairs, nether brick slab | `ash` | 1.2% | 10 |
| `nether_minerals` | nether quartz ore, nether gold ore, ancient debris | `brimstone` | 2.5% | 12 |
| `end_islands` | end stone, end stone bricks | `end_haze` | 0.8% | 10 |
| `chorus_flowers` | chorus flower | `chorus_pollen` | 65% | 24 |
| `chorus_stalks` | chorus plant | `chorus_pollen` | 3.5% | 9 |
| `end_cities` | purpur block, purpur pillar, purpur stairs, purpur slab, end rod, end gateway, end portal frame | `end_haze` | 4% | 14 |
| `dungeon_fittings` | cobweb, spawner, rail, powered rail, detector rail, activator rail, chain, iron bars | `basement_dust` | 5% | 12 |
| `stronghold_masonry` | stone bricks, cracked stone bricks, mossy stone bricks, chiseled stone bricks, infested stone bricks, infested mossy stone bricks, infested cracked stone bricks, infested chiseled stone bricks | `vault_dust` | 1.2% | 12 |
| `trial_chambers` | trial spawner, vault, chiseled tuff, chiseled tuff bricks, tuff bricks, polished tuff, heavy core | `vault_dust` | 5.5% | 16 |
| `oxidized_copper` | cut copper, chiseled copper, copper grate, copper bulb, exposed cut copper, exposed chiseled copper, exposed copper grate, exposed copper bulb, weathered cut copper, weathered chiseled copper, weathered copper grate, weathered copper bulb, oxidized cut copper, oxidized chiseled copper, oxidized copper grate, oxidized copper bulb | `copper_dust` | 2.4% | 11 |
| `ancient_archives` | bookshelf, chiseled bookshelf, lectern, barrel, chest, trapped chest | `basement_dust` | 5.5% | 14 |
| `ruined_masonry` | cobblestone, mossy cobblestone, cobblestone wall, mossy cobblestone wall, bricks, packed mud, mud bricks | `dust` | 1% | 9 |
| `settlement_embers` | lantern | `cinder_haze` | 15% | 12 |
| `abandoned_woodwork` | oak planks, oak fence, spruce planks, spruce fence, birch planks, birch fence, jungle planks, jungle fence, acacia planks, acacia fence, dark oak planks, dark oak fence, mangrove planks, mangrove fence, cherry planks, cherry fence, bamboo planks, bamboo fence, crimson planks, crimson fence, warped planks, warped fence | `basement_dust` | 0.3% | 8 |

The full preset directory also contains sand dust, ember smoke, lava smoke and fog, netherrack gases and obsidian haze. Natural glowstone has no generated haze: its gas settles as glowstone again, so it only comes from [layers the glowstone gives up](block-sources.md#glowstone-and-slime).

## Additional materials and gameplay

| Material | Generated sources | Placement |
|---|---|---|
| `glacial_breath` | packed_ice, blue_ice | `cave_mouth` |
| `frost_hollow` | snow_block, packed_ice, powder_snow | `below_air` |
| `avalanche_powder` | snow_block, powder_snow | `below_air` · min_y=100 |
| `pine_pollen` | spruce_leaves | `adjacent_air` |
| `dandelion_down` | dandelion | `above_air` |
| `orchard_bloom` | flowering_azalea, flowering_azalea_leaves, cherry_leaves | `adjacent_air` |
| `bog_gas` | mud, muddy_mangrove_roots | `above_air` |
| `reed_pollen` | sugar_cane | `above_air` |
| `mangrove_tannin` | mangrove_roots, muddy_mangrove_roots | `adjacent_water` |
| `gypsum_dust` | calcite, diorite | `adjacent_air` |
| `saltpan_haze` | sand, sandstone | `above_air` · biome=#minecraft:is_badlands |
| `canyon_grit` | terracotta, red_sandstone, orange_terracotta, red_terracotta | `below_air` |
| `cave_breath` | stone, deepslate, tuff, andesite | `cave_mouth` |
| `vapor` (generation v2 grant) | water blocks and bubble columns; glow lichen, berry-bearing cave vines | exact source units in the original cell, or 32 for luminous plants |
| `drip_spray` | pointed_dripstone | `below_air` |
| `crystal_bloom` | amethyst_cluster, large_amethyst_bud | `adjacent_air` |
| `drowned_silt` | mossy_stone_bricks, chiseled_stone_bricks, gravel, suspicious_gravel, suspicious_sand | `adjacent_water` |
| `kelp_bloom` | kelp | `adjacent_water` |
| `thermal_steam` | magma_block | `adjacent_water` |
| `emberfall` | netherrack, blackstone | `below_air` · dimension=minecraft:the_nether |
| `basalt_fume` | basalt, smooth_basalt, blackstone | `adjacent_air` · nearby_fluid=lava |
| `grave_wisp` | soul_sand, soul_soil | `above_air` |
| `void_frost` | end_stone | `below_air` · dimension=minecraft:the_end |
| `gateway_afterglow` | end_gateway, end_portal | `adjacent_air` |
| `chorus_musk` | chorus_flower, chorus_plant | `adjacent_air` |

`below_air` emits underneath an overhang. `adjacent_water` chooses a neighboring water-bearing position, including flowing water. `cave_mouth` chooses sheltered air connected horizontally to sky-visible air within four blocks. The optional `nearby_fluid` filter accepts `water` or `lava` and checks the six faces of the source. These searches stay inside the generated chunk. The optional `max_fullness` skips a roll when the destination cell of that material is already at least that full, so large sources such as underground lakes stop seeding at a set density instead of overfilling.

| Gameplay rule family | New interactions |
|---|---|
| Block → atmosphere | Breaking blue ice releases glacial breath. Harvesting chorus flowers releases chorus musk. Spruce leaves, flowering azalea, reeds, geodes and other sources have their own emissions. |
| Atmosphere → block | Dense bog gas wets dirt into mud, glacial breath packs ice, drowned silt turns gravel into clay, and canyon grit roughens dirt. Each conversion spends material. |
| Atmosphere → spawn | Concentrated cave breath can spawn bats. Dense gateway afterglow can spawn endermites. |
| Atmosphere → effect | Void frost and thermal steam grant brief Slow Falling. Crystal bloom grants Night Vision, grave wisps mark entities with Glowing, avalanche powder slows movement, and bog gas causes Mining Fatigue. |
| Living entity → atmosphere | Moving bees shed pollen, bats emit cave breath, squid stir silt, striders shed embers, snow golems throw up powder, and endermen carry chorus musk. |
| Dead entity → atmosphere | Strays leave frost, husks leave grit, blazes leave embers, phantoms leave wisps, guardians leave silt and shulkers leave afterglow. |
| World event → atmosphere | Explosions kick up 24 units of dust alongside the existing smoke burst. |
| Natural spawn | Cave breath, frost hollows, canyon grit and bog gas can increase existing natural spawn attempts for bats, strays, husks and slimes respectively. Each retains a base rate of 1. |

### Smoke fallout

Smoke at 12% fullness or above checks for ash deposition every 100 ticks. Each check has an 8% chance to try placing a layer in air within the smoke cell. The surface below must have a sturdy upper face. A successful placement spends 24 smoke units. The ash layer is one sixteenth of a block high, has no movement collision, and drops itself when broken. Edit `atmosphere/atmosphere_to_block/smoke_ash_layer.json` to tune the deposition. The block ID is `dynamicatmosphere:ash_layer`.

## Landmark presets

These rules match blocks during first-time chunk seeding. The names describe likely landmarks. Matching blocks in other generated features in the same dimension can also emit. Submerged brickwork and monument lamps seed a neighboring water block. The deep candle rule only runs at Y −30 or lower.

| Dimension | Source blocks | Material | Chance per source | Units |
| --- | --- | --- | ---: | ---: |
| overworld | suspicious_gravel, decorated_pot | loess | 16% | 36 |
| overworld | suspicious_sand | gypsum_dust | 22% | 42 |
| overworld | decorated_pot, bricks | drowned_silt | 6% | 48 |
| overworld | sea_lantern | glow_gas | 8% | 36 |
| overworld | wet_sponge | drip_spray | 8% | 42 |
| overworld | grindstone | chalk_dust | 22% | 36 |
| overworld | hay_block | dandelion_down | 6% | 30 |
| overworld | composter | spores | 22% | 36 |
| overworld | loom, fletching_table | basement_dust | 16% | 30 |
| overworld | stonecutter | gypsum_dust | 24% | 36 |
| overworld | blast_furnace, smithing_table | coal_dust | 18% | 36 |
| overworld | smoker | cinder_haze | 20% | 36 |
| overworld | brewing_stand | lush_spores | 15% | 30 |
| overworld | bookshelf | vault_dust | 1.5% | 24 |
| overworld | dispenser, tripwire_hook | basement_dust | 14% | 30 |
| overworld | crying_obsidian | void_gas | 15% | 54 |
| overworld | candle, soul_lantern | grave_wisp | 7% | 36 |
| overworld | reinforced_deepslate | sculk_motes | 3.5% | 54 |
| overworld | waxed_copper_bulb, waxed_exposed_copper_bulb, waxed_weathered_copper_bulb, waxed_oxidized_copper_bulb | copper_dust | 5.5% | 36 |
| overworld | waxed_copper_grate, waxed_exposed_copper_grate, waxed_weathered_copper_grate, waxed_oxidized_copper_grate | vault_dust | 2.5% | 30 |
| the_nether | gilded_blackstone | brimstone | 12% | 48 |
| the_nether | chain | ash | 4% | 30 |
| the_nether | nether_wart | crimson_spores | 4.5% | 36 |
| the_nether | spawner | emberfall | 55% | 72 |
| the_nether | lodestone | nether_gas | 45% | 54 |
| the_end | end_rod | crystal_bloom | 12% | 36 |
| the_end | brewing_stand | chorus_musk | 65% | 54 |
| the_end | dragon_head, dragon_wall_head | void_frost | 75% | 66 |
| the_end | ender_chest | gateway_afterglow | 45% | 48 |

## Surface haze and cloud banks

Block seeding now emits three times the previous amount per successful preset. The twelve additional `surface_air` rules match only the top block in each column and seed air above it. Grass and gravel carry light dust, grasslands add meadow haze, forest canopies carry forest haze or pollen, mud carries peat mist, and snow releases snow haze. Covered terrain still uses the existing block rules.

A file under `data/<namespace>/atmosphere/worldgen_cloud_to_atmosphere/` defines one cloud field. Overworld vapor begins as maritime stratus around Y 120 (up to 24 blocks deep), middle billows Y 166 (32), high billows Y 220 (28), and wind-swept cirrus Y 274 (12). Terrain and the build limit can cut the fields off; a field describes its initial shape, not a second kind of vapor with its own resting height. Mountains, forests and badlands have ice, pollen and ochre accents. End islands can get end haze. These are real atmosphere cells subject to normal movement and material rules. Seeding runs once as a new chunk enters the generation queue.

| Cloud field | Meaning |
| --- | --- |
| `material`, `dimension` | Required namespaced IDs. |
| `biome` | Optional surface biome tag starting with #. |
| `base_y`, `height_variation` | Altitude and maximum variation in blocks. Terrain can cut through a bank. |
| `scale_blocks`, `scale_z_blocks` | Horizontal noise scales in blocks; Z defaults to X. Streak fields choose an axis from their salt. |
| `shape` | `legacy` is the original two-scale smooth field; `stratus`, `billows`, and `streak` change the noise profile and taper density at both vertical edges. |
| `threshold` | Noise cutoff from 0 to 1. Lower values fill more of the sky. |
| `layers`, `amount` | Maximum vertical thickness in four-block cells and maximum units per cell. Edges thin out. |
| `enabled` | Set false in an overriding pack to disable one field. |

## Moving water

The separate `block_to_atmosphere/moving_water.json` rule rolls a 0.5% chance per completed fluid tick that increased the water volume at a receiving block. It checks at most one receiver per tick and transfers one water unit into one vapor unit if local vapor fullness is at most 40% and the transfer can complete. The normal temperature-dependent water rule still runs separately.

## Cave visibility

Cave fog is ordinary vapor, so it uses the same cells, sync, rendering, drift and condensation as vapor everywhere else. Only damp caves get it; a dry cave stays clear.

Generation v2 grants the actual stored 1–8 fluid units of every naturally generated water block, including aquifers and bubble columns, to vapor in its original cell without consuming the liquid. Glow lichen and only berry-bearing cave vines/plant grant 32 vapor units once. Waterlogged solid hosts are not water blocks. Luminous plants use their own cell, or a free neighbouring cell in the same chunk if sealed. The original, not a later placed or moved source, determines the grant. The chunk keeps its versioned generation cursor, original-state overrides and any pending credit in its save; unreadable or temporarily full/sealed cells wait rather than lose or duplicate mass. A completed marker stays, and old chunks are not retro-seeded. The old chance-based initial cave, ocean, frost and marsh vapor presets have been retired.

The ongoing water-cycle rules are deliberately unchanged by generation v2. Loaded Overworld chunks, including older chunks, currently keep damp caves topped up through `block_to_atmosphere/cave_water_vapor.json`. It samples one underground position per scheduled check (20 ticks, subject to the shared scheduler budget). When that position is water and its cell is below 25% vapor fullness, the cell receives 48 vapor units. The water itself is not drained. Vapor that later condenses returns to the cave as water.

Vapor that reaches the top of an enclosed cave pools at the ceiling, because it can only rise into air. A vapor cell whose top is at least eight blocks below the surface of its column never starts local rain or lightning, so cave fog stays fog. The vapor's own condensation still forms water in the cave.

Existing worlds keep whatever atmosphere they already stored; only new chunks get the v2 natural grant. A pending legacy cursor finishes its other-material scan without reinterpreting later blocks as naturally generated. Cave mist is still released by its event sources (breaking dripstone, cave spider deaths).

## Feeding cloud banks from surface blocks

Rules in `data/<namespace>/atmosphere/block_to_cloud_atmosphere/` periodically sample the top block of a random column in a loaded chunk. The required `cloud_layer` is the namespaced file ID of a `worldgen_cloud_to_atmosphere` preset. The source feeds the same four-block column and vertical layers as worldgen, including its noise gaps, dimension, biome, terrain clearance and air checks. This works in previously generated chunks. A disabled layer suspends its feeders.

For example, the shipped ocean rule is:

```json
{
  "block": "minecraft:water",
  "material": "dynamicatmosphere:vapor",
  "cloud_layer": "dynamicatmosphere:ocean_vapor",
  "fluid_units": "all",
  "min_temperature": 0.65,
  "max_fullness": 0.95,
  "check_interval_ticks": 20,
  "chance_per_check": 0.2
}
```

Each roll picks at most one eligible layer cell overhead. Temperature limits apply at the source, fullness limits at the destination. If there is no eligible cell, insufficient headroom or a failed water update, the exchange transfers nothing. The three water presets use `fluid_units: "all"` and omit `amount`. A full source credits eight vapor units, and shallower water credits its actual stored units. The water disappears only when the entire credit fits. Numeric `fluid_units` and `amount` remain available for fixed transfers. The local surface and flowing-water rules continue to operate independently.

For other surface blocks, use `block`, an optional `state` filter, and the desired `material` and `amount`. Omit `fluid_units` for emission without block consumption. `check_interval_ticks`, `chance_per_check`, `cooldown_ticks` and `enabled` follow the sampled block-source schema.
