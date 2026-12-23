bump: minor

### Added
- Exposed netherrack (full, or Layered Blocks layered netherrack) in the Nether and in Nether biomes elsewhere (including the Nether Depths overlay) gives off Nether Fog, and ready fog cells rain falling lava onto the floor below, now and then condensing into a finite lava deposit (3 flowing levels, never a source) at a capped rate per dimension, only on an enclosed floor with no lava within 5 blocks. Vanilla dries it; with Flowing Fluids it stays as a small puddle. Lava is never removed. Configure it under `netherFog` (`lavaRain` and related keys).

### Changed
- While lava rain is on (the default), Nether Fog no longer harvests lava source blocks or places lava sources.
