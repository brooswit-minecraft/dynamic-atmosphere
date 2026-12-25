bump: minor

### Added
- Thick Glow Gas settles as glowstone layers and thick Slime as slime layers, on floors, ledges and roofs.
- Slime blocks and layers give off Slime, and now pay for it with one layer each time.
- Glow Gas gives players and mobs the Glowing effect, for 4 units per creature each time it starts or renews.
- Datapacks: `ongoing` sources accept `takes_layer`, and effect rules accept `cost_per_entity`.

### Changed
- Glowstone pays for its Glow Gas with one layer for 64 units, instead of giving it away. Player-built glowstone and slime are included and thin out slowly while the air around them has room. Override `glowstone_emits_layers`, `slime_emits_layers`, `glow_settles`, `slime_settles` or `glow_outline` with `{"enabled":false}` to turn one off.
- Dust, Glow Gas and Slime layers are placed and removed through Layered Blocks itself. It now needs version 0.12.0 or newer.
- Slime balls that Slime rains down cost at least 36 units, so catching them and building slime blocks cannot make more Slime than it used.

### Removed
- The server settings `glowGas.glowstoneEmission` and `slimePrecipitation.snowMinConcentration`, `snowMaxBiomeTemperature`, `snowChance` and `snowMaterialCost`. The datapack rules above replace them, and cold Slime no longer places whole slime blocks.
- Newly generated glowstone no longer comes with free Glow Gas. All Glow Gas from glowstone is now paid for in layers.
- Breaking glowstone no longer gives off Glow Gas, since the glowstone itself is what is spent.
