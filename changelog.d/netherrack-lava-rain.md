bump: minor

### Added
- Exposed netherrack (full, or Layered Blocks layered netherrack) in the Nether and in Nether biomes elsewhere (including the Nether Depths overlay) gives off Nether Fog, and ready fog cells rain falling lava onto the floor below, now and then leaving a short-lived flowing lava drop at a capped rate per dimension. Each drop is tracked and cleared after `lavaDropLifetimeTicks` if a fluid mod such as Flowing Fluids keeps it, without touching any other lava. Configure it under `netherFog` (`lavaRain` and related keys).

### Changed
- While lava rain is on (the default), Nether Fog no longer harvests lava source blocks or places lava sources.
