bump: major

### BREAKING
- Client and server require network protocol 15 for material IDs and datapack palettes.
- Add reloadable named atmospheric materials and seven interaction rule directories. Bundled JSON rules now control explosion smoke, smoke ghasts and farmland, Nether Gas effects and netherrack emission, creeper exhaust and zombie death fog.
- Smoke no longer changes villager professions. Client cache save cadence is configurable in ticks.
- Natural spawn rates can be defined per entity. Atmospheric modifiers support suppression and additional spawn attempts. The existing zombie surface gate is provided in data.
