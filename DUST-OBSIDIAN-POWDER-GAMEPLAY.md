# Dust and Obsidian Powder Gameplay Defaults

These are the configurable implementation defaults for the combined
`0.16.1-alpha.1` release. Both materials use the shared 200-tick simulation and
300-tick scheduled-producer cadence. Event producers remain event-driven. All
queries are bounded and loaded-only; neither system scans a dimension or forces a
chunk to load.

## Dust

- Walking emits 1 unit every 10 ticks of actual grounded movement.
- Running emits 3 units every 5 ticks of actual grounded movement.
- Walking or running in water, or on ice, snow, snow blocks, or powder snow,
  emits the same amount as Vapor instead of Dust. Routing is mutually exclusive.
- Jump transitions emit 8 Dust. Ordinary landing transitions emit 6 Dust.
- A landing that deals fall damage emits `16 + ceil(2 * damage)` Dust, capped at
  64, and suppresses the ordinary landing burst for that tick.
- Breaking a block emits 16 Dust; placing one emits 12; a successfully placed
  falling block emits 24 at its landing position.
- Each processed 4x4x4 Dust cell examines at most its 64 blocks. Plain water
  can become mud with chance 0% at 50% fullness, rising linearly to 100% at full
  capacity. Success consumes half the current Dust, rounded up. Failed placement
  or debit restores the water and consumes nothing. Waterlogged hosts are ignored.
- Overfull Dust has a 1/16 chance per processed turn (config key
  `dust.gravelChance`, name unchanged) to deposit exactly one Layered Blocks dirt
  layer. Scanning the cell in its usual order, the first eligible position wins:
  air with support below gets a new floor layer, air with support only above gets
  a new ceiling layer, and an existing dirt layer stack below 16 layers gets one
  more layer with its anchor unchanged. Support follows Layered Blocks' own rule
  (any non-air neighbour), except that fluids and waterlogged blocks never count.
  Other blocks, fluids and full stacks are never written, and nothing spills into
  the next cell. Successful placement consumes 25% of current Dust, rounded down
  with a minimum of one; failure consumes nothing. Gravel placed by earlier
  versions is left alone.
- An independent 1/64 processed-turn roll dissipates up to 40 Dust.

## Obsidian Powder

Obsidian Powder uses 4x4x4 server cells and a client optical density of 40. The density
is visual only and does not alter amounts, capacity, fullness, or gameplay gates.
Dust and Obsidian Powder render only their base-cell LOD, out to the same shared
`maxDistanceMultiplier * V` cutoff every other material now uses (previously
V/4, their own per-material reach), fading out rather than stopping abruptly.
Like all materials, their geometry uses `baseCellSize / slicesPerBaseCell` slice
spacing rather than a distant one-slice shortcut, while retaining
thickness-integrated optical density.

- Endermen, endermites, Ender Dragons, witches, and shulkers emit 1 unit every
  40 ticks. Any entity actively occupying a Nether portal emits 2 every 20 ticks.
- A sampled Nether portal, Ender chest, soul torch or wall torch, soul fire, or soul
  sand emits `obsidianPowder.passiveBlockEmission` (default 1). Plain obsidian emits
  `obsidianPowder.obsidianBlockEmission` (default 1), while Crying Obsidian emits
  `obsidianPowder.cryingObsidianEmission` (default 1000).
- A successfully spawned Ender pearl emits 24 units; its first impact emits 48.
- During a full-moon night, every bounded loaded-chunk producer check makes an
  independent 1/256 roll. Success emits 8,000 units at a sampled surface position.
- Obsidian Powder never gates spawning. Endermen still emit it as described above, but
  their natural/chunk-generation spawns follow the same Overworld-only Vapor
  (fog) rule as every other monster; Nether and End spawns follow vanilla rules.

## Configuration

These producer amounts, chances, intervals, and Dust effects are exposed in the
world's `serverconfig/dynamicatmosphere-server.toml`. The shared simulation and
producer intervals are under `runtime`; material-specific settings are under
`dust` and `obsidianPowder`. Server values are read through reloadable snapshots and
apply after NeoForge reloads the server config.

Obsidian Powder optical density, and the shared max distance/fade settings every
material now uses, are client settings in
`<game-directory>/config/dynamicatmosphere-client.toml`. Client presentation
settings hot-reload. Only client `allocation.cellBudget` requires a game restart.
Cell sizes, persisted formats, and the network protocol are structural and are not
configuration options.
