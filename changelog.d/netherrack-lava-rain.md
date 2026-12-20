bump: minor

### Added
- Exposed netherrack in the Nether and in Nether biomes elsewhere (including the Nether Depths overlay) gives off Nether Fog, and ready fog cells rain falling lava onto the floor below, now and then leaving a short-lived flowing lava drop at a capped rate per dimension. Configure it under `netherFog` (`lavaRain` and related keys).

### Changed
- While lava rain is on (the default), Nether Fog no longer harvests lava source blocks or places lava sources, and hot-climate Nether Fog rests 64 blocks above the dimension floor instead of 16, gathering under cavern roofs.
