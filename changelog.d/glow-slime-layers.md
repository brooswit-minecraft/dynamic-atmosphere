bump: minor

### Added
- Glowstone Gas and Slime Block Gas: what glowstone and slime blocks turn into, one layer at a time. Thick gas settles back as layers on floors, ledges and roofs. They look like Glow Gas and Slime and affect creatures the same way. Glow Gas and Slime stay free and natural, and never settle.
- Glow Gas and Glowstone Gas give players and mobs the Glowing effect, for 4 units per creature each time it starts or renews.
- Datapacks: `ongoing` sources accept `takes_layer`, effect rules accept `cost_per_entity`, and materials accept `paid_only`, which refuses every source that gives them for free.

### Changed
- Glowstone pays for its gas with one layer for 64 units, and slime with one for 20, instead of giving it away. Player-built glowstone and slime are included and thin out slowly while the air around them has room. Override `glowstone_emits_layers`, `slime_emits_layers`, `glow_settles`, `slime_settles`, `glow_outline` or `glowstone_gas_outline` with `{"enabled":false}` to turn one off.
- Dust, glowstone and slime layers are placed and removed through Layered Blocks itself. It now needs version 0.12.0 or newer.
- Slime balls that Slime rains down cost at least 36 units, so catching them and building slime blocks cannot make more gas than it used.

### Removed
- The server settings `glowGas.glowstoneEmission` and `slimePrecipitation.snowMinConcentration`, `snowMaxBiomeTemperature`, `snowChance` and `snowMaterialCost`. The datapack rules above replace them, and cold Slime no longer places whole slime blocks.
- Newly generated glowstone no longer comes with free Glow Gas. All gas from glowstone is now paid for in layers.
- Breaking glowstone no longer gives off Glow Gas, since the glowstone itself is what is spent.
