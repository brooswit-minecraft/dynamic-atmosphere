bump: minor

### Added
- Thick Dust slowly settles as thin dirt layers on dry floors, ledges and roofs, up to a quarter block.
- Thick Dust slowly smooths exposed stone, sandstone and red sandstone, including the slabs, stairs and stone layers that have a smooth version.
- Dust turns dirt, coarse dirt and grass, and their layers, into mud where they touch water or sit in thick vapor.
- Datapacks: `atmosphere_to_block` rules accept `moisture`, `wet_vapor_fullness`, `settle_layers` and `required`.

### Changed
- Dust now buries dry grass in two steps, dirt first and coarse dirt later, instead of going straight to coarse dirt. Grass layers do the same.
- Each change spends 41 Dust, or 32 for a dirt layer, only when it succeeds. Player-built blocks are included; override `dust_settles`, `dust_covers_grass`, `dust_smooths_stone` or `dust_mud` with `{"enabled":false}` to turn one off.

### Fixed
- Overfull Dust no longer pays for dirt layers on plants, partial blocks or under a roof right above them, where the layer could turn over or drop.
