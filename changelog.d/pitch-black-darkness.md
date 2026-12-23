bump: minor

### Added
- Built-in pitch-black darkness: sealed unlit caves and the unlit Nether render black instead of grey, while torches, lanterns, lava and sunlight keep their light and Night Vision still works. Atmosphere vapor, fog and gases render black there too instead of a grey haze. Toggle with `darkness.pitchBlack` in the client config; it turns itself off when DarkAroundMe or another listed darkness mod is loaded. `/dynamicatmosphereclient probe` names any material still visible in the dark and says whether it is self-lit Glow Gas or darkened vapor.
