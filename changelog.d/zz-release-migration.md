bump: major

## Migration

- Update Dynamic Atmosphere on the server and on every client at the same time. This release uses network protocol 20, and a client and server on different protocol versions cannot connect.
- Install Flowing Fluids 1.0.6 or newer for Minecraft 1.21.1 on the server and on every client. Without it, NeoForge refuses to start and names the missing mod.
- Water no longer evaporates or condenses as whole blocks. The bundled datapack rules exchange one liquid level at a time, depending on local Vapor fullness and biome temperature.
- Explosion smoke, smoke ghasts and farmland, Nether Gas effects and netherrack emission, creeper exhaust and zombie death fog now come from the bundled datapack rules. To change them, override those rules with a datapack.
- Smoke no longer changes villager professions.
- Back up your worlds before updating.
