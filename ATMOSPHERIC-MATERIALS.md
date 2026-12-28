# Multiple Atmospheric Materials

This document describes the combined `0.16.1-alpha.1` atmospheric-material
runtime. All nine materials are active, independently stored, independently
rendered, sparse, chunk-persisted server systems. Numeric values are configurable
defaults, not permanent balance guarantees.

## Shared Runtime

All nine materials share a 200-tick simulation cadence and a 300-tick scheduled
producer cadence. Work queues remain bounded, so those values schedule work but
do not guarantee wall-clock completion under backlog. Entity and block event
producers remain event-driven. Producer and effect queries use loaded data only
and never force chunks to load.

| Material | Color | Base cell | LOD tiers | Optical density |
| --- | --- | --- | --- | --- |
| Vapor | Current fog color | 4x4x4 | 1x to V/2, 2x to V, 4x to 2V | 1.2x |
| Smoke | Very dark warm grey, not pure black (0x0D0A08) | 4x4x4 | 1x to V/2, 2x to V, 4x to 2V | 4x |
| Dust | Sandy tan, MINECRAFT-398 (0xD2B48C) | 4x4x4 | Base cells only | 1x |
| Void Gas | Black | 4x4x4 | 1x to V, 2x to 2V | 4x |
| Exhaust | Yellow | 4x4x4 | Base cells only | 1x |
| Slime | Green | 4x4x4 | 1x to V, 2x to 2V | 4x |
| Obsidian Powder | Dark purple cast, PROPOSED (0x1A1025) | 4x4x4 | Base cells only | 0.3x |
| Nether Gas | Sickly green (0x6B8E23) | 4x4x4 | 1x to V, 2x to 2V | 4x |
| Glow Gas | Gold (0xFFC83C) | 4x4x4 | Base cells only | 2x |
| Nether Fog | Very dark red (0x400000) | 4x4x4 | 1x to V/2, 2x to V, 4x to 2V | 1x |

MINECRAFT-21 (transferred from MINECRAFT-20) made every Color/Optical density
value above a client config default (`client.materials.<material>Color` /
`<material>OpticalDensity`) instead of a hard-coded enum literal; see
README.md's "Ten Materials" section for the exact key names and the
Smoke/Obsidian Powder/Vapor value changes. MINECRAFT-398 later changed
Dust's own default the same way (`dustColor` 0x8B4513 -> 0xD2B48C); because
the default lives in config, only fresh installs pick it up automatically —
a config file already generated under the old default has that value
physically written and keeps rendering it until deleted/edited by hand.

All nine materials now share one render distance and one fade: full opacity
out to `client.rendering.fadeStartFraction * maxDistance` (defaults 0.75 and
`2 * V`), fading smoothly to fully transparent at `maxDistance`, nothing
rendered beyond. There is no longer a per-material reach multiplier; the LOD
tiers above describe volume size inside that shared cutoff, not the cutoff
itself. The cull (and the fade) ignore the Y axis — a bounded horizontal
radius, unbounded vertically within the world's build range — so material
directly above or below the camera is neither culled nor coarsened by
distance regardless of height.

Optical density affects rendering only. It never multiplies stored amounts,
capacity, production, damage, or effect thresholds. Material identities never
combine with one another.

All rendered LOD levels retain slice spacing of
`baseCellSize / slicesPerBaseCell`. Aggregated 2x and 4x volumes use enough slices
to span their larger depth at that same spacing; distant volumes are not collapsed
to one slice. Recursive aggregation, material cutoffs, non-overlapping parent and
child coverage, and thickness-integrated density are otherwise unchanged.

Smoke previously used 8-block cells. On load, each legacy cell is split into its
eight aligned 4-block children. Integer remainders are distributed among those
children, preserving the exact total stored Smoke mass, and the chunk is marked
for saving in the new format. No other material or world state is reset.

## Terrain and Transport

Capacity is based on vacant cell volume and scaled to 0..1000. Air and liquid
blocks count as vacant space; a waterlogged host remains occupied. This lets
atmosphere occupy a liquid block's volume without treating a solid host as empty.

Any fluid amount, including flowing fluid or waterlogging, is a downward-transfer
barrier for its source cell. Bedrock is also a downward barrier. These barriers do
not block sideways or upward transfer. Ordinary equalization, overflow searches,
small-cell consolidation, and fan transport retain material when a destination is
unavailable. Unknown unloaded boundaries never authorize destruction or loss.

Each material's `cohesion_units` (0 to 512, 0 when left out) says how thin it can lie.
On a cell's turn, after it has spread, an amount of that many units or less moves whole
into the fullest of its six neighbors, if that neighbor is fuller, already holds the same
material and has room for all of it. Otherwise it stays. Vapor and other light gases use
0 and spread freely; dust uses 32 and slime 64.

When Create is installed, each rotating Encased Fan found inside a processed
source cell requests movement one cell in its facing direction. The requested
amount is `floor(abs(RPM) * createFanTransportPerRpm)`, capped at the grid's
maximum amount; the default coefficient is 1.0. Transfers run after normal spreading.
Reverse RPM changes neither the
target direction nor the quantity formula. The actual transfer is limited by
remaining source material, destination spare capacity, loaded/readable terrain,
and the same liquid/bedrock edge rules.

Each block holding fluid adds `1 / 64` of upward current to its cell, so a cell full
of water or lava adds 1. It is summed with the cell's stored current into one combined
direction of at most full strength (1). Every gas, entity and tracer in the cell reads
that one direction. The sum is never stored.

For gas, the direction only changes how an outgoing amount is split between neighbors,
so a cell with fluid and no gas moves nothing. With strength `s` and a face's part of the
direction `a`, a face's fair share counts `(1 + a) * (1 - s + s * (1 + a)^3)` times. That is
1 for every face in still air. At full strength it is 16 ahead, 1 to each side and 0 behind.
A side can be offered at most its fair share. The face ahead can be offered up to its free
room. What a face can't take is shared again between the other faces.

Entities whose eyes are under a fluid feel no wind. Floating boats and items, and anyone
wading or swimming with their head out, still do.

## Producers and Effects

### Vapor

Vapor retains rain/cloud, high-terrain, dark-ground, water-removal, snow/ice, and
movement sources. Its scheduled producer gate defaults to 10%, and due simulation
checks retain the 50% skip chance. High fullness can condense into real water.
Eligible crops and saplings can receive normal bonemeal growth for a 10% roll and
40-unit successful-growth cost. Natural surface hostile spawning requires strictly
more than 50% Vapor, while qualifying underground terrain remains exempt.

### Smoke

Fire emits 40, lava 4, lit furnaces and campfires 20, and lit torches 2 per producer
check. Explosions emit 80 plus 10 per successfully destroyed block. Fire and lava
presence transitions emit without duplicating ordinary age, level, or fluid-flow
changes.

Each processed Smoke turn makes independent effect rolls. `0.16.1-alpha.1`
increases all four chances to 10x their earlier defaults, capped at 1:

- Leaf removal: 1.0, removing at most one leaf for 40 Smoke.
- Farmland conversion: 10/128, converting at most one farmland block for 40 Smoke.
- Villager conversion: 10/256, converting one eligible villager to a nitwit for 40 Smoke.
- Dissipation: 10/64, removing up to 40 Smoke.

Effects remain bounded to the processed loaded cell. Failed mutations consume no
material, and villager conversion preserves the existing entity.

### Dust

Walking, running, jumping, landing, fall damage, block breaking/placement, and
falling-block landings produce Dust. Water or snow/ice movement routes the movement
emission to Vapor instead. Processed Dust can turn plain water into mud, deposit
one Layered Blocks dirt layer when overfull, and independently dissipate. Waterlogged hosts are preserved.

### Void Gas

Hostile deaths, sampled Netherrack, and bounded world-bottom checks produce
Void Gas. The medium-density villager effect supplies an eligible existing
villager with breeding food while preserving the entity and vanilla breeding
requirements. High density can attempt one vanilla-checked zombie spawn with a
finite material cost.

### Exhaust

Living mobs, creepers, and non-recursive successful damage produce Exhaust.
Processed high-density cells can damage exposed living entities and consume a
bounded fraction of material. Exhaust also shares Vapor's bounded crop/sapling
growth policy while spending its own material.

### Slime

Loaded vanilla slime chunks can produce Slime below Y=40. High-density processed
cells can attempt one vanilla-checked slime spawn after bounded position checks and
a finite material debit.

### Obsidian Powder

Endermen, endermites, the Ender Dragon, witches, shulkers, Nether portals and
occupants, Ender chests, soul torches, soul fire, soul sand, Crying Obsidian, and
Ender pearl use/impact produce Obsidian Powder. Full-moon loaded-chunk checks retain an
independent 1/256 chance of an 8,000-unit burst. Obsidian Powder never gates spawning;
Endermen still emit it, but their spawns follow the same Vapor (fog) rule as
every other Overworld monster — see the Vapor section above.

### Nether Gas

Loaded Netherrack samples produce Nether Gas. Processed cells at or above the
configured mild-fullness fraction apply a Confusion (Nausea) effect to nearby
living entities; cells at or above the configured dangerous-fullness fraction
also apply Poison. Movement and dissipation reuse the same generic heavy-gas
rules as Void Gas, Obsidian Powder and Slime.

### Glow Gas (MINECRAFT-1 B2)

A bounded, palette-gated section scan of each loaded-chunk producer check emits
100 units per glowstone block found; only sections whose palette actually
contains glowstone pay the scan. Visual only — no entity effects, no spawn
gating, no real block light.

## Dimension Configuration and Portal Transfer Sinks

Phase 4 adds two small, generic mechanisms rather than per-scenario logic:

- **Portal Transfer Sink**: a Nether portal block consumes Nether Gas from its
  own cell and re-emits the same amount at a verified destination, resolved
  from portal positions the sink has itself already observed while scanning
  loaded chunks (the vanilla 8:1 Nether/Overworld coordinate scale is only a
  search anchor for that lookup, within a 128-block radius, since vanilla's
  own portal linking can place the real exit at a displaced X/Y/Z). An End
  portal block drains every generic-grid material (Dust, Obsidian Powder,
  Void Gas, Exhaust, Slime, Nether Gas) near it into The End's own verified
  exit-portal position. If no verified destination is known, or its chunk is
  not already loaded, the attempt is skipped and retried on a later producer
  pass — nothing is ever emitted into unrelated terrain, and material is
  never destroyed by a skipped transfer. Smoke and Vapor use a separate
  legacy grid without a public cross-grid consume API and are out of scope
  for this mechanism.
- **Dimension configuration**: a small, dimension-keyed override, intentionally
  not a general per-dimension registry. Today only The End is overridden:
  `honorPreferredAltitude = false` (the shared fill-biased vertical movement
  is skipped entirely in the End) and `globalDissipationMultiplier = 100`
  (the generic material grid's own dissipation chance is scaled up for that
  dimension), making an activated End portal a practical, emergent pollution
  disposal mechanism rather than a special-cased feature.

## Configuration

Server gameplay, shared cadence, work budgets, and Create fan integration are in
`<world>/serverconfig/dynamicatmosphere-server.toml` (the world's `serverconfig`
directory in single-player or on a dedicated server). Client rendering and
allocation settings are in `<game-directory>/config/dynamicatmosphere-client.toml`.

The runtime consumes immutable server and client snapshots. NeoForge load/reload
events replace those snapshots, so exposed server values and client presentation
values hot-reload. Client `allocation.cellBudget` is marked restart-required and
takes effect after restarting the game. Structural cell sizes, persisted format,
and network protocol are deliberately absent from configuration; changing those
requires a compatible mod update, with both client and server updated together.

## Safety Boundaries

All scans, entity queries, spawn attempts, and overflow searches are bounded and
loaded-only. Gameplay effects cannot spend unavailable material. Pressure relief
requires confirmed blocked overflow and a fresh search; unknown boundaries and
exhausted budgets do not authorize terrain destruction. Back up worlds: this alpha
can place or remove blocks, alter villagers, damage entities, spawn mobs, and break
eligible terrain under pressure. Updating to the uniform 4x4x4 cell size discards
saved Dust, Obsidian Powder, Exhaust, Void Gas, and Slime atmosphere; Vapor and Smoke
were already 4x4x4 and keep their data. Downgrading does not undo world mutations.
