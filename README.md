# Dynamic Atmosphere

Minecraft 1.21.1, NeoForge 21.1.250, Java 21. Mod ID: `dynamicatmosphere`.
MIT licensed.

This documentation describes the combined `0.19.0-alpha.1` release behavior.

## Atmospheric datapacks

Put one JSON file per material or interaction in `data/<namespace>/atmosphere/<directory>/<name>.json`. The file path supplies its namespaced ID. Higher-priority packs can override a single rule by supplying that file at the same path, or disable it with `{"enabled":false}`. Apply changes with `/reload`. Material amounts are saved by ID. Removing a custom definition makes its stored amounts dormant until the same ID returns.

| Directory | Required fields besides the file ID | Operation |
| --- | --- | --- |
| `materials` | `color` as #RRGGBB | Configure optical density, preferred height, propagation interval and fading. `paid_only` refuses every source that gives the material without taking a layer for it |
| `color_graph` | essences, links | Order and link the dye colors ([flower essences](docs/flower-essences.md)) |
| `atmosphere_to_essence` | material, essence | Turn a colored powder into an essence ([ore and powder essences](docs/ore-essences.md)) |
| `block_to_atmosphere` | material, block | Emit on surface sampling, volume sampling, placement or removal |
| `atmosphere_to_block` | material, block | Change a matching block in the cell, defaulting to air |
| `essence_to_flower` | material, action, species, cost_on_success | Spread wildflowers or grow them from grass ([flower essences](docs/flower-essences.md#how-meadow-flowers-spread)) |
| `atmosphere_to_wool` | material, toward | Recolor wool and sheep one color link at a time, or back to their original color ([wool and sheep](docs/wool-and-sheep.md)) |
| `atmosphere_to_spawn_entity` | material, entity | Spawn the named entity inside the cell |
| `atmosphere_to_effect_entity` | material, effect | Apply a potion effect to living entities whose eyes are in the cell |
| `atmosphere_to_item` | material, item, cost_per_item | Drop a short-lived item on a floor of the cell (needs Dynamic Despawn); see [Atmosphere to item](docs/atmosphere-items.md) |
| `living_entity_to_atmosphere` | material, entity | Emit on a living entity tick, movement or sprint |
| `entity_death_to_atmosphere` | material, entity | Emit once on death |
| `world_event_to_atmosphere` | material | Emit at an explosion |

For example, create `data/sickos/atmosphere/materials/spore_haze.json`:

```json
{"color":"#9A795D","optical_density":1.4,"cohesion_units":8,"preferred_height":"dimension_floor","propagation_interval_ticks":100}
```

Create `data/sickos/atmosphere/block_to_atmosphere/mushrooms.json` in the same pack:

```json
{"material":"sickos:spore_haze","block":"minecraft:red_mushroom","on":"sampled","amount":12,"check_interval_ticks":40}
```

`cohesion_units` is a whole number from 0 to 512, and 0 when left out. A cell holding that much or less of the material merges into a fuller neighbor that already holds it, so a high value keeps the material in thick clumps and 0 lets it thin out freely.

`sampled` checks one random surface column per loaded chunk per opportunity. `sampled_volume` checks one random block in the chunk. The event alternatives are `placed` and `removed`. Living entity sources accept `tick`, `moving` and `sprinting`. Event emissions can set `cooldown_ticks` per source and rule. Timed checks accept `check_interval_ticks` and `chance_per_check`. Cell rules also accept `min_fullness`, `cost_on_success`, and `cost_capacity_fraction` (the greater cost applies). Block rules select the old block with `replace`. Potion rules use `duration_ticks` and a zero-based `amplifier`. All intervals are positive whole game ticks. Scheduled work can wait for a processing budget. Natural spawning has an optional per-entity definition. For example, `data/minecraft/atmosphere/natural_spawn/skeleton.json` can contain:

```json
{"base_rate":0.5,"modifiers":[{"material":"dynamicatmosphere:smoke","adjustment":2,"scale_with_fullness":true}]}
```

An eligible skeleton has a 50% chance to spawn in clear air. At half Smoke fullness the rate is 1.5, giving the original plus a 50% chance at a second. At full Smoke it is 2.5. Adjustments add together and can be negative. Optional `above_fullness` is a strict lower threshold. Scaling uses fullness up to 100%. A negative total becomes zero. Optional `max_rate` caps the total. Additional attempts use nearby loaded positions and respect placement checks, collision, and spawn vetoes. Commands, eggs and spawners follow their ordinary behavior. An absent or disabled definition leaves that entity's vanilla attempts alone. The bundled zombie definition preserves the exposed Overworld Vapor/Void Gas rule and can be overridden independently.

See the shipped JSON under `forge/src/main/resources/data/dynamicatmosphere/atmosphere` for one working example of each family. Earlier gameplay adapters, including pressure relief, portal transport, and the evaporation and condensation cycle, retain their existing config.

## Atmospheric Grid Alpha

**BREAKING behavior in 0.6.0-alpha.1: pressure destruction is enabled by default
and can damage terrain and builds. Back up the world before upgrading. There is
no claim/protected-area integration.**

The server maintains seven independent atmospheric grids. In `0.19.0-alpha.1`,
all seven use a shared 200-tick simulation cadence and 300-tick scheduled producer
cadence. Event producers remain event-driven. Vapor uses world-aligned 4x4x4-block
cells; the following overview describes Vapor unless stated otherwise.
Water fog, high-terrain clouds, rain-driven cloud-height emissions, and dark exposed
ground add material to their cells. There is no natural decay: material spreads
by equalizing fullness across the six face-adjacent cells, not diagonally.
Capacity is proportional to vacant volume. Air and liquid blocks count as vacant;
waterlogged hosts remain occupied.
Fullness is material amount divided by capacity: fewer vacant blocks need less
material to fill. Transfer uses positive-capacity neighbors; zero-capacity cells
block it. Any fluid, including flowing fluid or waterlogging, blocks downward
transfer from its source cell, as does bedrock; sideways and upward transfer remain.
Blocks holding fluid also add an upward part to their cell's air current, in step
with how many there are, up to full strength for a full cell. Wind and lift combine
into one direction, at most full strength. Still air shares outgoing gas evenly. The
stronger the direction, the more goes ahead and the less to the sides, and at full
strength nothing goes back. A neighbor that is already dense takes less, and what it
can't take goes to the other open sides. The same direction pushes entities and
players, except those with their eyes under a fluid.
If terrain reduces capacity below the stored amount, excess is pushed farther
outward toward the nearest available capacity through neighboring air-capacity
cells. This search is bounded to the loaded active region. Confirmed blockage
can trigger bounded destructive pressure relief (below). Unknown unloaded
boundaries and exhausted work/search budgets leave work pending, never authorize
pressure destruction, and do not discard material.
Excess that still cannot escape remains blocked and reported, not discarded;
displacement is not unlimited.
In `0.19.0-alpha.1`, all materials use a fixed **200-tick** simulation interval,
or **10 seconds** at 20 TPS. Scheduled producers are independent:
passes are scheduled every **300 ticks** (15 seconds at 20 TPS) across all loaded
chunks, not just player-offset samples. Each chunk has a random **10% default
gate**, with one random X/Z column per pass. A bounded fair queue permits backlog,
so scheduling is not a guarantee every chunk completes within 15 seconds. Checks
never force chunks to load. Actual simulation progress remains work-budgeted.
Every due cell propagates. Gameplay checks are serviced on cell turns with a separate configurable minimum interval (`runtime.gameplayIntervalTicks`, default 800 ticks).
Cache/render/sync intervals are unchanged; no data reset is required.
Live cell visibility follows Minecraft's actual
tracked chunks and the client's effective render distance, loaded chunks, and
frustum, with no fixed atmospheric radius or nearest-cell cutoff. Delta sync stays every 20 ticks, full snapshots
every 200 ticks, and simulation processes at most 128 source cells per tick.
Nearby clients receive a snapshot
and batched changes, and render translucent cells with opacity based on fullness.
This is **not** the full terrain-aware atmospheric simulation. Condensation can
place real water sources (below), but does not generate Minecraft rain or change
world generation. All seven materials and their MVP gameplay systems are enabled
(see below); exact terrain-aware transport and further balance tuning remain future work.

### Rain and manual water removal

Each passed rain check splits 320 units between ground and an airborne position:
an integer ground allocation from 0 through 320, with the remainder at a random
height between ground and the configurable default cloud height of Y=256 (ground itself if already above that height).
The existing rain gate is retained; the total is not doubled.
Manual water removals outside fluid transport emit
`round(10 + 70 * clamp(biome downfall, 0, 1))` material units (10 dry to 80 wet).
Downfall is a biome humidity proxy, not instantaneous rain or weather; climate
comes from the loaded chunk's biome. Humidity is captured at removal and queued
amounts are added without a second producer emission. Ordinary water-level
changes, failed mutations, and chunk unloads do not trigger this source.

Fluid transport during vanilla/Flowing Fluids fluid ticks does not emit removal
material. The fluid-tick scope includes Flowing Fluids 1.0.6's injected movement
and always clears on return or exception. Direct bucket removal and block replacement still emit by humidity. Atmospheric fluid exchanges account for their own material.

### Temperature-dependent resting heights

A material's `preferred_height` supplies its base, so dimension floors, cloudlines and existing configured heights still work. Each material file can add a `temperature_heights` array. The simulation samples the biome at the cell center, applies the same day/night temperature model used for water exchange, then adds the matching band's `offset_blocks` to the base. The result stays inside the dimension's build range. The material can override `daily_temperature_variation` (default 0.25). Omitting the array keeps a fixed resting height.

Vapor's shipped bands are:

```json
"temperature_heights": [
  { "below_temperature": 0.5, "offset_blocks": -128 },
  { "below_temperature": 0.8, "offset_blocks": 0 },
  { "offset_blocks": 32 }
]
```

Upper bounds are exclusive. Put bands in increasing temperature order with nondecreasing heights, and leave the last band open. Each cell drifts on its ordinary propagation turns. Its density still affects how much material sinks.

### Preferred resting heights and fill-biased vertical movement

Every atmosphere cell (Vapor, Smoke, and all named material grids) moves a small
fraction of its own amount vertically on each selected simulation turn, after fan
transport has run and before equalization. This is a direct transfer, not a bias
on equalization: it conserves material, and any portion that can't be delivered —
no room at the destination, or the downward barrier below (see below) — simply
stays in the source cell rather than being forced through or discarded.

Each material has its own **preferred resting height ("home")**, rather than all
sharing one global cloudline:

| Material | Home |
| --- | --- |
| Dust, Void Gas, Obsidian Powder (Ender Gas), Exhaust | the dimension's own bottom (its minimum build height) |
| Slime | `slime.preferredHeight` (absolute, default 64, clamped to the dimension's build range) |
| Smoke | `smoke.preferredHeight` (absolute, default 144, clamped to the dimension's build range) |
| Vapor | the dimension's cloudline: `vapor.rainCloudHeight` in the Overworld, `vapor.netherCloudlineHeight` in the Nether, or `vapor.endCloudlineBlocksBelowTop` blocks below the End's build-height ceiling |

A thin cell (low fill fraction) drifts toward its home; a dense cell sinks,
continuously in fill. Let `h = sign(home - y)` (zero inside a `verticalMovement.deadBand`
dead band around home) and `f = clamp(amount / capacity, 0, 1)`. The probability of
moving toward the cloudline direction is
`p_up = clamp01(0.5 + verticalMovement.w * ((1 - f) * h - f))`, and `p_down = 1 - p_up`.
With the defaults (`w = 0.40`), a thin cell below home moves up with 90% probability
and a dense cell anywhere moves up with only 10% probability; a cell within the dead
band of home splits evenly when thin. Each turn moves
`verticalMovement.driftFraction` (default 10%) of the cell's amount, split `p_up`/`p_down`
as a deterministic expected value — any fractional remainder from rounding simply
stays put, it is never randomly assigned or carried over.

Existing downward barriers still apply to the down leg only: material cannot drift
down out of a cell containing fluid or bedrock, though drifting into a cell that
already contains liquid is allowed. There is no equivalent restriction on the up leg.

A known consequence: Void Gas and Slime spawn mobs where the gas actually is, so
their mob spawns follow these new heights — both now settle toward the dimension
floor rather than toward the old shared cloudline.

This change does not delete accumulated atmosphere or reset worlds; existing
material and simulation backlog remain. It replaces the simpler global-cloudline
gate this mod shipped previously (every material sharing Vapor's `rainCloudHeight`
as a single bias on the existing equalization step) with the mechanism above,
per the epic's own B1 specification.

Exposed non-fluid ground also emits according to effective light: zero at light
15, rising to 40 units per pass at light 0. This uses the day/night-adjusted sky
light combined with local block lighting. Full daylight stops this source, but
does not clear existing fog: material continues to spread without natural decay.
Water/rain/cloud sources remain independent.

The air-count rule is coarse, not an exact airtight-wall simulation. It does
not inspect every shared-face opening, and rendered cells are not clipped to
individual terrain blocks. Ordinary equalization conserves transferred material.
Sparse atmospheric amounts are saved with each Minecraft chunk, without a
global 1,024-cell cap or range-based deletion. Changes mark their owning chunks
dirty for saving; unloading releases the in-memory simulation mirror, and loading
restores amounts with capacity recomputed from terrain. Amounts survive normal
save/unload/reload and server restarts. Work and network budgets limit processing,
not the total number of stored cells. Each cell stores at most 1,000,000 material
units; capacity remains 0..1000.

Install this version on **both server and client**, or in a single-player NeoForge
instance. Earlier particle-only releases did not require a client installation;
the new grid renderer and sync protocol do. **Protocol 12 requires updating both
sides together; earlier-protocol clients cannot connect.** Large snapshots use
512-cell packets and a completion marker. Snapshot scope and chunk freshness
distinguish current observations from retained visual history. There is no
512-cell draw cap; GPU batches bound buffer size.
No world reset is needed. Both atmospheric amounts and broken terrain are saved.

After bounded spreading, a selected due cell with at most 10 units can move its
entire amount into an existing, loaded cell on one of the four horizontal faces or directly below (never above), with strictly more
material and enough free capacity for the whole amount. Equal amounts never merge.
Prefer the largest eligible destination with deterministic ties; no new cell,
chunk load, or pressure overflow is created. The empty source is removed and both
changes are persisted and synchronized. Solitary or blocked cells retain material.

Sampled snow/ice surfaces also emit **40 vapor units without consuming the
block**. ICE-tagged blocks, SNOW, SNOW_BLOCK, and POWDER_SNOW qualify. This uses
a `WORLD_SURFACE` lookup and the existing 15-second / 10% loaded-chunk gate,
with no additional column scan or forced chunk load. A capacity scan may still occur.

## Water and Vapor exchange

Install Flowing Fluids 1.0.6 or newer for Minecraft 1.21.1 on both sides. The shipped datapack rules exchange one liquid level (one eighth of a full water block) for one Vapor unit. Each rule evaluates temperature at the water or placement position and Vapor fullness in its 4×4×4 cell.

| Rule | Temperature | Vapor fullness | Result |
| --- | --- | --- | --- |
| `atmosphere_to_block/cold_water` | Cooler increases probability | Denser increases probability | Spend one Vapor to top up partial water, or send one level down as a falling drop |
| `block_to_atmosphere/warm_water` | At least 0.65 | At most 0.40 | Remove one level from sampled surface water and credit one Vapor, including in a previously empty cell |

Cave fog is this same Vapor. `block_to_atmosphere/cave_water_vapor` adds 48 Vapor to a cave cell under 25% fullness when a sampled underground position is water, without draining it, and new chunks seed it from cave water (see [Cave visibility](docs/worldgen-atmosphere.md#cave-visibility)). Dry caves stay clear, and Vapor at least eight blocks under the surface never starts local rain or lightning.

The bundled evaporation rule now samples one surface column per loaded chunk every **2 ticks** (previous default 300). The bundled condensation rule checks each Vapor cell every **10 ticks** (previous default 800). Each successful exchange still moves one water level. These are scheduled opportunities; the shared per-tick work budget, available water, temperature and Vapor fullness determine what actually changes.

Ordinary ocean biomes have a 0.50 base; their daytime peak of 0.75 permits evaporation. The baseline is the local biome's climate temperature in Minecraft units. `daily_temperature_variation` defaults to 0.25. At noon (tick 6000) it adds 0.25, at midnight (18000) it subtracts 0.25, and at dawn and dusk the offset is zero. Fixed-time dimensions use their fixed clock. Set the variation to zero for biome temperature alone.

In either rule family, `fluid_units` selects an exact transfer of 1–8 liquid levels of the named liquid block. Set `min_temperature`, `max_temperature`, `min_fullness`, `max_fullness` and `check_interval_ticks` independently. Omitted tick intervals inherit the server gameplay or producer interval. The bundled vapor rule instead uses a continuous condensation probability based on fullness, local temperature, height above sea level, and biome downfall. Its weights live in the `condensation_chance` object in `cold_water.json`. Waterlogged hosts are preserved. Water condensation skips ultrawarm dimensions.

### Falling drops

Condensed liquid does not appear as blocks in midair. Unless it tops up liquid already in the cell or forms right on something that holds it, it falls as one small drop with ordinary falling-block gravity and collision, and becomes liquid only where it lands. A drop carries an exact number of levels and the material paid for them. It can't be swum in, pushed, picked up or blown by wind, and it is saved with its chunk.

A drop places its levels through Flowing Fluids' own amount setter, into the block it came to rest in, then the one above, then the open blocks beside it. It only ever enters air or the same liquid with room. Levels that don't fit stay in the drop, which tries again once a second. After `fallingLiquid.timeoutTicks` (200), or when it falls out of the world, the unplaced share of the material goes back into the air. What the air there has no room for stays with the drop, which keeps trying; nothing it was paid is ever lost. A drop never loads a chunk: at the edge of the loaded ones it waits, whole, until the chunk beside it is there too. Drops of the same liquid, material and rule that form together merge while one can hold all 8 levels. Each dimension holds at most `fallingLiquid.maxPerDimension` (512) drops; at that limit nothing condenses and nothing is spent. Set `fallingLiquid.enabled` to `false` to place condensed liquid in the air at once, as before. `/dynamicatmosphere status` counts drops formed, merged, landed and returned.

### Thrown buckets

Using a filled water or lava bucket throws exactly what it holds, 1 to 8 levels, the way the player faces. It travels as the same small drop, with ordinary gravity and collision, and stops at the first block or liquid it meets. The drop is made first. Only when it really exists does the bucket become an empty one, once; in creative it stays as it is. A throw with no free space, in a protected place, over `bucketThrow.maxPerDimension` or refused by another mod changes nothing.

These uses stay as they were:

- Sneaking pours at once. So does a player whose head is in liquid.
- A full water bucket aimed at a block that can be waterlogged waterlogs it.
- Filling an empty bucket, cauldrons, fish and milk buckets, machines that act as a player, and water in ultrawarm dimensions.

Dispensers throw when the block in front is open and dry. Otherwise they fill it as before.

A thrown drop lands like a condensed one, but never merges and asks spawn protection and every mod that listens to block placing about every block, as the player who threw it. The question names the liquid that would be there, before it is. Where it can't land it waits and tries again once a second:

- **No room, or not allowed:** after `fallingLiquid.timeoutTicks` it becomes gas, 1 Vapor for a level of water. Lava becomes the Nether Fog that would rain the same amount. A leftover fraction of a fog unit is saved for the dimension and paid with the next lava that returns there, so none is lost. What the air has no room for stays in the drop, which keeps trying.
- **Out of the world:** the same, at the lowest block.
- **Next chunk not running:** it stops at the edge and goes on later. It never loads a chunk.

Server config `bucketThrow`: `enabled` (true), `dispensers` (true), `speed` (0.75 blocks per tick), `maxPerDimension` (256). This needs Flowing Fluids switched on for the liquid; without it buckets pour as usual.

## Ten Materials

`0.19.0-alpha.1` enabled all seven independent materials, each with chunk-persisted
server amounts and separate client state. These are active MVP systems, not
placeholders for future runtime support. Numeric defaults are initial tuning,
not a claim of balance or measured performance. `0.20.0-alpha.1` moved every
material onto the same `4x4x4`-block cell; Dust, Obsidian Powder, Exhaust, Void Gas,
and Slime previously used their own smaller or larger cell sizes. `0.20.0-alpha.1`
also renamed Void Gas's id, config keys, and identifiers (see CHANGELOG); its
emission sources, thresholds, and costs did not change.

| Material | Base cell edge | Scheduled simulation interval | Color | Optical density |
| --- | --- | --- | --- | --- |
| Vapor | 4 blocks | 200 ticks | Minecraft fog/horizon (`vaporColor` defined for config parity, unused by the renderer) | 1.2x |
| Smoke | 4 blocks | 200 ticks | Very dark warm grey, deliberately not pure black (`smokeColor`, default `0x0D0A08`) | 4x |
| Dust | 4 blocks | 200 ticks | Sandy tan, MINECRAFT-398 (`dustColor`, default `0xD2B48C`) | 1x |
| Obsidian Powder | 4 blocks | 200 ticks | Dark purple cast, PROPOSED pending in-game visual acceptance (`obsidianPowderColor`, default `0x1A1025`) | 0.3x |
| Void Gas | 4 blocks | 200 ticks | Black (`voidGasColor`, default `0x000000`) | 4x |
| Exhaust | 4 blocks | 200 ticks | Yellow (`exhaustColor`, default `0xFFFF00`) | 1x |
| Slime | 4 blocks | 200 ticks | Green (`slimeColor`, default `0x00FF00`) | 4x |
| Nether Gas | 4 blocks | 200 ticks | Sickly green (`netherGasColor`, default `0x6B8E23`) | 4x |
| Glow Gas | 4 blocks | 200 ticks | Warm gold (`glowGasColor`, default `0xFFC83C`) | 2x |
| Nether Fog | 4 blocks | 200 ticks | Very dark red (`netherFogColor`, default `0x400000`) | 1x |

Glow Gas (MINECRAFT-1 B2) carries no real block light and is
rendered unlit, purely atmospheric haze colored to suggest glowstone's glow.

`0.22.0-alpha.1` (MINECRAFT-21, transferred from MINECRAFT-20) made every
material's colour above a client config value (`client.materials.<material>Color`,
packed `0xRRGGBB`), where a hard-coded `AtmosphereRenderMaterial` enum literal
used to be the only way to change one — retuning a colour previously required
a full mod release. The renderer reads the live client config value, never the
enum literal, for every material except Vapor, which always uses the current
fog colour regardless of `vaporColor`. Smoke's optical density moved from `2x`
to `4x` and its colour from `0x1F160F` to `0x0D0A08` — deliberately NOT pure
black, so it stays visually distinct from Void Gas, the other material at `4x`
density. Obsidian Powder's optical density moved from `40x` to `0.3x` and its
colour from `0x800080` to a PROPOSED `0x1A1025`, pending in-game visual
confirmation against Smoke and Void Gas at representative densities. Vapor's
optical density moved from `1x` to `1.2x`; its colour is unchanged (and, per
above, not actually read). Dust, Exhaust, Slime, Nether Gas, Glow Gas, and Nether Fog are
unchanged in both colour and optical density.

MINECRAFT-398 later changed Dust's default colour from `0x8B4513` (saddle
brown) to `0xD2B48C` (tan), a sandier hue, by request; optical density is
unchanged. As with every client-config-backed default, this only affects a
config file not yet generated (or regenerated): a file already written under
the old default has `dustColor = 0x8B4513` physically present, which is
indistinguishable from a deliberate override at the file level, so existing
installs keep the old colour until that line is edited or the file is
deleted. A `configVersion` bump (see ConfigVersionGuard) was deliberately not
used to force the new default, since that resets the ENTIRE client config
file, not just `dustColor` — an unacceptable cost to unrelated settings a
player may have tuned on purpose.

Nether Fog (MINECRAFT-1 B3) harvests and condenses lava, ultraWarm dimensions
only: a bounded, palette-gated random check consumes one lava source block per
pass into fog equal to one full block's capacity share, and at high fullness a
cell places one lava source back into a random air block in itself, at exactly
the same cost. Both directions share one constant, so the cycle neither drains
nor floods lava over any number of round trips. No explosions either way: both
are direct block-state writes, the same technique the existing magma-regrowth
feature uses. The existing Smoke "lava disappeared" emission is deliberately
not fired for a Nether Fog harvest. Known physics: gas cannot move down out of
a cell containing fluid, so Nether Fog pools on the surface of a Nether lava
sea rather than reaching the bedrock beneath it -- accepted, not a bug.

Nether Fog lava rain (`netherFog.lavaRain`, on by default) replaces that cycle.
While it is on, no lava block is ever harvested into fog and fog never places a
lava source. Instead, exposed netherrack (full, or Layered Blocks'
`dynamicterrain:layered_netherrack` that Layered Block Generation puts in its
place, matched by exact id) in an ultraWarm dimension or in any
Nether biome (so the Nether Depths overlay counts, and an Overworld build of
netherrack does not) gives off fog through a few random checks per chunk, up to
`netherrackMaxFullness` in the receiving cell. A fog cell at least
`lavaRainMinFullness` full picks one column and falls through air from its
bottom layer. Outside an ultraWarm dimension, every block of that column from
the start down to the landing must be in a Nether biome, so a fog cell that
straddles the Nether Depths border never rains or leaves lava on its
non-Nether side or in a non-Nether pocket below.
Only a sturdy, non-fluid floor 2 to `lavaRainMaxFall` blocks down catches it;
walls, ledges and fluid stop it. Each shower spends `lavaRainCost` fog and shows
falling lava particles to nearby players. With `lavaDepositChance`, and at most
`maxLavaDepositsPerMinute` per dimension, a shower also condenses into a finite
lava deposit of 3 levels (never a source). It comes down as one falling drop
(see [Falling drops](#falling-drops)) carrying the fog the shower paid, and is
written into the air on that floor when it lands. The rules below are checked
when the drop starts and again where it lands; if they no longer hold, nothing
is placed and the fog goes back into the air. A shower whose deposit can't form
(the dimension is at its limit of drops, say) spends no fog and keeps its turn. A deposit goes only where the floor is walled or floored
for 4 blocks around and no lava of any origin is within 5 blocks; anything not
known to be safe means no deposit. Vanilla dries a deposit on its next fluid
tick. Flowing Fluids keeps it as a small finite puddle that persists and follows
its normal fluid rules; the mod never removes it or any other lava, and a puddle
nearby stops further deposits there. Set `lavaDepositChance` or
`maxLavaDepositsPerMinute` to 0 to keep the rain visual only. No other block is
ever replaced. Turning `lavaRain` off
restores the previous cycle, whose lava sources now fall the same way. Nether Fog's resting height is unchanged.

Ender Gas (Obsidian Powder) gains a third, End-only production path
(MINECRAFT-1 B4): near the dimension's build-height ceiling, a 10%-by-default
chunk gate (`obsidianPowder.endGateChance`) mirrors Vapor's own producer
pattern before emitting `obsidianPowder.endEmission` (default 200) per loaded
End chunk per pass. At high fullness, a dense Ender Gas cell in the End
occasionally condenses into **End Sand** -- the mod's first registered block
and item (`dynamicatmosphere:end_sand`, ID frozen: renaming it later is
breaking for sickos). End Sand rises one block every
`endSand.riseIntervalTicks` (default 20) ticks; when something blocks the
block above, it simply stops rising and resumes the moment that's no longer
true, and is deleted outright rather than placed if a rise would cross the
dimension's build-height ceiling. It's mineable and drops itself. Player-placed
End Sand rises exactly the same way as condensed End Sand -- both go through
the same placement hook. The block's current texture is a flat placeholder
purple; real block art is a follow-up.

Intervals are scheduled game ticks, subject to bounded work queues, not guaranteed
wall-clock completion. Scheduled producer passes share a 300-tick cadence. All
materials have a configurable 75% due-check skip; Vapor retains condensation.
Material amounts do not combine across identities. `0.20.0-alpha.1`'s move to a
uniform cell size bumped the Dust/Obsidian Powder/Exhaust/Void Gas/Slime storage
version; a chunk whose stored tag still has the old version or cell size loads
as empty for that material and accumulates new material normally, with the
stale tag replaced on the next save (`0.20.1-alpha.1`; from `0.20.0-alpha.1`
until then, those chunks came back permanently without the material instead).
Genuinely invalid or corrupt data — a missing `cells` array, a malformed tag,
a decode failure — is handled differently: the original tag is retained and
that chunk is skipped rather than silently truncated.
Only Vapor uses the persistent
client visual disk cache; the other eight keep independent session-only visual caches.
Legacy 8-block Smoke cells are split into aligned 4-block children on load. Integer
remainders are distributed among children so total stored Smoke mass is preserved,
and migrated chunks are saved in the new format.

### Producers and Effects

- **Smoke:** fire emits 40 units and lava 4, lit furnaces and campfires 20, and lit
  torches 2 per producer check. Explosions add an 80-unit burst plus 10 for each
  successfully destroyed block. Fire/lava presence transitions also emit; ordinary
  fire-age/fluid-level changes and scoped fluid transport do not duplicate them.
  Per processed Smoke turn, independent rolls can remove one leaf (100%), turn
  farmland into dirt (10/128), or change an eligible villager to a nitwit (10/256).
  Each successful effect costs 40 units. The profession change invalidates trades;
  farmland conversion can affect crops. An independent 10/64 roll dissipates up to
  40 Smoke. These chances are 10x their earlier defaults and capped at 100%.
- **Dust:** movement, running, jumping, landing, fall damage, block breaking,
  placement, and falling-block landing produce Dust. Initial amounts include
  walking 1, running 3, jumping 8, landing 6, breaking 16, and placement 12.
  A processed cell can turn plain water into mud: chance rises linearly from zero
  at 50% fullness to 100% at full capacity, costing half the current amount rounded
  up on success. Waterlogged hosts are not replaced. Above capacity, a 1/16 roll
  deposits one Layered Blocks dirt layer (`dynamicterrain:layered_dirt`): a new
  one-layer stack on a full dry floor face or, over open air, under a full dry ceiling
  face or else on a full dry wall, or one more layer on an existing dirt layer stack that
  still has such a face and has room. It never rests on plants or partial blocks. It never writes over other
  blocks or fluids, never adds to a full stack, and consumes 25% of current Dust,
  rounded down with a minimum of 1 unit, only on successful placement. The config
  key keeps its old name, `dust.gravelChance`. Gravel placed by earlier versions
  stays as it is. Requires Layered Blocks 0.13.0 or newer (mod ID `layeredslopes`)
  on both sides.
  Dust that stays thick also weathers its surroundings slowly: thin dirt layers settle
  on floors, roofs and walls, dry grass turns to dirt and then coarse dirt, exposed stone and
  sandstone turn smooth, and dirt at wet or vapor-rich sites turns to mud. See
  [Dust weathering](docs/atmosphere-to-block.md#dust-weathering).
  Independently, a 1/64 processed-turn roll dissipates up to 40 Dust units.
- **Obsidian Powder:** Endermen, endermites, the Ender Dragon, witches, shulkers, ender
  chests, portals/portal occupants, soul torches/fire/sand, Crying Obsidian, and ender-pearl use and
  impact are sources. Pearl use adds 24 and impact 48. Random full-moon bursts
  have been removed; only source-driven emissions remain.
  Obsidian Powder never gates spawning. Only natural and chunk-generation `minecraft:zombie` spawns on exposed Overworld terrain require Vapor or Void Gas above half fullness. Other monsters retain their ordinary eligibility.
- **Void Gas:** hostile mob deaths add 320, sampled netherrack adds 16, and a
  world-bottom producer unconditionally adds 64 every producer check. At 10% through 25% fullness,
  eligible villagers can receive three bread for vanilla breeding readiness,
  costing 5% of the current amount rounded up; this does not force a birth.
  Void Gas is a hazard, not a spawner (MINECRAFT-17/ATMO-22): the consumption-driven
  zombie spawn that used to fire above 75% fullness is removed, along with the
  now-dead `voidGas.spawnChanceDenominator`/`voidGas.spawnAttempts` keys, and no
  damage path was added in its place. Instead, a Void Gas cell strictly more than
  half full makes its position eligible for the Vapor surface-spawn rule above, the
  same way a more-than-half-full Vapor cell is — zombies there spawn under vanilla
  control instead of being denied. This eligibility is Overworld-only, like the
  Vapor rule itself (Brooswit's explicit product decision on MINECRAFT-17); there is
  no configurable or broader-dimension option.
- **Exhaust:** passive living-mob emissions use a 1/128 chance, or 1/16 for
  creepers, adding 1 unit. Damage emits four units per damage point, rounded up
  and capped at 64; Exhaust's own damage does not recursively emit.
  Eye-position exposure on processed checks deals 1 damage point at 50% fullness,
  rising to 4 at 100%, consuming 25% through 50% of the current amount when damage
  succeeds. Vapor and Exhaust can also grow eligible crops/saplings through
  normal bonemeal behavior: a 10% roll and 40-unit cost on successful growth.
- **Slime:** vanilla-seeded slime chunks unconditionally produce 64 units
  below Y=40 on every producer check. MINECRAFT-18 removed the old
  consumption-driven spawn (it used to fire above 75% fullness on every
  processed cell). A Slime spawn is now an independent 1/32 roll each time a
  cell actually loses material to `heavyGas` dissipation (below); the
  spawned slime's size (vanilla small/medium/big = 1/2/4) is picked by that
  cell's amount/capacity density at the moment of dissipation, against
  configurable `mediumDensityThreshold`/`bigDensityThreshold` (default
  0.25/0.75). No material is consumed by the spawn itself — the dissipation
  loss is the only cost.
- **Void Gas, Obsidian Powder and Slime dissipation:** like Smoke, each dissipates
  gradually via an independent processed-turn roll, reusing Smoke's own
  `dissipationAmount` (up to 40 units) as the cap. The chance is Smoke's own
  `dissipationChance` divided by `heavyGas.dissipationFactor` (default 12), so
  by default these three fade at a twelfth of Smoke's rate. The factor is
  configurable and shared by all three; a factor of 1 means "as fast as
  Smoke." With production gates now firing on every check and emissions ×8,
  Void Gas and Slime cells in loaded caves saturate far faster than they
  dissipate (roughly 330:1 at the default factor) — this is intended: full
  cells billow upward and are a stable, load-bearing signal, not a runaway to
  be capped or damped.
- **Nether Gas:** loaded Netherrack samples are its only source (default 16
  units per sampled block), mirroring Void Gas's own netherrack-emission
  mechanism but as an independent material. A processed cell at or above
  `netherGas.mildFullness` (default 10%) applies Confusion (displayed in-game
  as Nausea) to living entities exposed to it; at or above
  `netherGas.dangerousFullness` (default 50%) it also applies Poison. Movement
  and dissipation reuse the shared `heavyGas` rules above, alongside Void Gas,
  Obsidian Powder and Slime.
- **Glow Gas (MINECRAFT-1 B2):** drifts from shroomlights, sea lanterns, glow squid and
  lightning. Players and mobs inside it get the Glowing effect for 4 units each. It
  gives no real block light, gates no spawns and never becomes a block.
- **Glowstone Gas and Slime Block Gas:** glowstone slowly turns into Glowstone Gas, one
  Layered Blocks layer for 64 units, and thick gas settles back as glowstone layers at
  the same price. Slime blocks do the same with Slime Block Gas, for 20 units. They look
  like Glow Gas and Slime and affect creatures the same way, but nothing gives them for
  free, so no layer comes from nothing. The rates are datapack rules; see
  [Glowstone and Slime](docs/block-sources.md#glowstone-and-slime).

Producer hooks and effect scans are bounded and loaded-only; not every block or
entity is sampled each tick. Effects requiring material cannot spend unavailable
amounts. Spawn costs are charged after finding an eligible position, before the
spawn call; an attempted spawn is not a guarantee an entity appears.
The coarse transport model and these numerical defaults remain open to tuning.

**These mechanics can damage builds, remove leaves, change farmland and villager
trades, place gravel/mud/water, damage living entities, and spawn mobs. Back up
worlds. Updating does not clear existing material or undo previous world changes.**

### Lava and Water: Magma Instead of Obsidian, Cobblestone, or Stone

Lava touching water no longer makes obsidian, cobblestone or stone — it makes
magma, and the water is consumed too. This replaces all three vanilla lava+water
contact cases: water reaching a lava source or flowing lava (the water neighbor
is cleared and the lava's own position becomes magma), and lava spreading down
into water (only the water's position becomes magma; the lava source above
survives untouched, its own downward spread simply blocked, same as vanilla).

Automated stone/cobble/obsidian generation stops working, because the water
source is now consumed rather than persisting. These conversions emit smoke.
That is deliberate — it marks a conversion from a distance — not a bug. Only
the first two cases emit it; lava spreading into water removes no lava fluid,
so it stays silent.

Obsidian isn't removed from the game by this change — it has moved sideways.
See "Lava, Ice, and Obsidian" below: lava against packed ice or blue ice now
pays out obsidian there, in place of the obsidian water+lava used to make.

## Distance-Based Rendering

Vapor and Smoke use three levels of detail (LOD), with no rendering beyond 2V.
Let `V` be Minecraft's client view distance expressed in blocks and `d` the
render distance from the viewer:

| Distance band | Vapor volume | Smoke volume |
| --- | --- | --- |
| `d <= V/2` | 4x4x4 blocks | 4x4x4 blocks |
| `V/2 < d <= V` | 8x8x8 blocks | 8x8x8 blocks |
| `V < d <= 2V` | 16x16x16 blocks | 16x16x16 blocks |
| `d > 2V` | Not rendered | Not rendered |

Void Gas and Slime use base cells through V and 2x cells through 2V. All seven
materials now share the same max render distance: `client.rendering.maxDistanceMultiplier`
(default 2.0) multiplies the player's effective render distance to get one
`maxDistance` used by every material — the seven per-material `*ReachMultiplier`
keys from `0.20.x` (Vapor/Smoke/Void Gas/Slime at 2.0, Dust/Exhaust/Obsidian Powder at
0.25) are gone. Dust, Exhaust, and Obsidian Powder therefore now render out to the same
`2 * V` distance as the other materials, 8x farther than their old `V/4` cutoff;
they still use base cells only (no coarser LOD tier), so this is a real increase
in worst-case rendered cell count at range for those three, not just a visual
change.

Instead of a hard cutoff, visibility now fades: full opacity out to
`fadeStartFraction * maxDistance` (default 0.75, so `1.5 * V` at the default
`maxDistanceMultiplier`), falling smoothly and continuously to fully transparent
at `maxDistance`, with nothing rendered beyond. The fade is computed by a small
pure function (`AtmosphereVolumeGeometry.fadeMultiplier`) applied to slice alpha.

Both the fade and the cull are **horizontal-only**: distance ignores the Y axis
entirely (`sqrt(dx^2 + dz^2)` from the camera to the nearest point of a cell's
horizontal footprint), so the cull is a cylinder — bounded horizontal radius,
unbounded vertically within the world's build range — rather than the old sphere
that included Y. A cell directly above or below the camera, arbitrarily far
vertically, is neither culled nor coarsened by height, matching this material's
gameplay intent of gas billowing upward "as far as it can." LOD tier
detail-level thresholds (which distance band gets 4/8/16-block volumes) use this
same horizontal metric now too, for one consistent distance concept throughout
selection instead of two. This cylindrical-cull interpretation of "unaffected
vertical visibility" was inferred by epic ATMO-22's research from the stated
goal and has not been separately confirmed.

These cutoffs include cached fallback geometry and preserve stored cache data.
What changed from `0.20.0-alpha.1`'s uniform cell size is unaffected here: Void
Gas and Slime's LOD tiers are still 4 then 8 blocks, down from 8 then 16 (Void
Gas) and 16 then 32 (Slime); Dust, Exhaust, and Obsidian Powder's base tier is still 4
blocks, up from 2.

Each coarser volume recursively averages eight children, counting empty volumes
in that average rather than averaging only occupied children. Coverage does not
overlap: a coarse parent is not drawn over its finer children. The coarser bands
reduce the number of independently selected volumes at distance; actual performance
requires user verification, and no measured FPS improvement is claimed here.

Every rendered LOD uses camera-facing slices spaced at
`baseCellSize / slicesPerBaseCell`, including aggregated distant volumes. A 2x or
4x volume therefore receives proportionally more slices across its larger depth;
there is no distant one-slice optimization. Aggregation, the hard cutoff at max
distance (now preceded by a fade rather than reached abruptly), non-overlapping
parent selection, and thickness-integrated optical density remain unchanged,
preserving visual detail and total density through the far bands.

Optional performance optimizers can temporarily lease client slice detail with
`acquireOptimizerSlicesV1`, `optimizerSlicesValueV1`, `setOptimizerSlicesV1`,
and `releaseOptimizerSlicesV1`. The existing 1–64 slice range is retained; fewer
slices trade spatial detail for less geometry, not less simulated material.
Distance and slice overrides are independent, never write configuration, and
are revoked by manual configuration reload or disconnect. A zero token is
unavailable; a value of -1 indicates a revoked slice lease. No FPS improvement
is guaranteed until measured on the player’s system.

Optional optimizers may also lease the world-illumination scheduling budget via
`WorldIlluminationConfig.acquireOptimizerLightingWorkV1`,
`optimizerLightingWorkValueV1`, `setOptimizerLightingWorkV1`, and
`releaseOptimizerLightingWorkV1`. Range 1–32 (default 16); token 0 means
unavailable and value -1 means revoked. This is a transient work-per-frame
budget, not a reduction in eventual light quality. The accumulated discovery,
light fields and pending meshes are preserved when only this budget changes.
Manual config changes/reload, unloading and disconnect revoke the lease.
`WorldIlluminationClient.optimizerLightingWorkPendingV1` reports the last
completed frame's queue state (-1 unavailable, 0 drained, 1 pending). Do not
accept a lower budget merely because FPS rises while work is accumulating;
require fresh settled samples and reject any sustained backlog. No FPS gain is
claimed by this API alone.

Bands use aligned parent decisions, so boundary-crossing volumes can remain finer.
Selection is cached in 16-block camera regions and queries only nearby cached
roots, with at most 4,096 selection work units per client tick. Rotation does not
rebuild it. While a new view is being refined, aligned 16-block Vapor or 32-block
Smoke volumes provide temporary coverage; Vapor's unloaded near chunks use 16-block
fallbacks. Fallbacks never overlap their detailed descendants, and boundary
geometry is clipped at the shared max distance (cylindrically: horizontal only).
A shorter `maxDistanceMultiplier` does not delete cached data.

Vapor near, far, and fallback volumes use Minecraft's current
fog/horizon color, sampled once per render frame. There is no local light-based
grayscale, distance color blend, or client terrain-light sampling cache.
The other six materials use the colors in the table above. Vapor-only frames retain
the constant-color unsorted path; mixed-material slices are merged back-to-front
through shared bounded GPU batches. Mixed colors are not order-independent.
Void Gas and Slime multiply optical density by four and Smoke by two before
thickness-integrated alpha; Obsidian Powder uses 40x. This changes rendering only, not
material amounts, capacity, or simulation fullness.

### Sun/Moon Viewing-Angle Tint (MINECRAFT-399)

Every material's rendered color (including Vapor's fog-derived color) blends
toward the live sun color (`client.rendering.sunTintColor`, default `0xFFCB82`) the more
directly the camera looks at a visible sun, and toward the live moon color
(`client.rendering.moonTintColor`, default `0xA9C4E8`) the more directly it looks at a
visible moon — a smoothstep of the angle between the camera's look direction and
the body's direction, zero past 90 degrees off and rising to a configurable cap
(`client.rendering.celestialTintMaxStrength`, default `0.35`, range `0`-`1`) looking
straight at it. The result is a bounded convex combination of the material's own
color and the sun/moon color, never an override, so a material cannot lose its
identity at any angle; `celestialTintMaxStrength = 0` disables the effect outright.

Sun and moon directions are derived from `Level#getSunAngle` using the same
rotation vanilla's own `LevelRenderer#renderSky` applies to the sun/moon quads
(moon is diametrically opposite the sun, as vanilla draws it). A body contributes
nothing — not merely a dim tint — when any of the following hold, matching
vanilla's own sun/moon visibility rather than assuming time of day alone means
visible:

- The current dimension's `DimensionSpecialEffects.SkyType` is not `NORMAL`
  (the Nether and the End render no sun/moon quads at all).
- The body's direction is below the local horizon (negative world Y), smoothed
  by a small band either side of the horizon (`horizonWeight`, ~3.4 degrees)
  rather than a bare sign check, so crossing the horizon fades the tint out
  instead of popping it off instantly.
- Rain is falling: scaled by `1 - getRainLevel`, the same fade vanilla applies to
  the sun/moon quads themselves, so the tint fades out in step with the sun/moon
  fading into cloud, with no separate thunder/clear-sky case.
- Terrain/building occlusion is checked PER BODY, toward that body's own
  direction from the camera — not a single shared "can the camera see the sky
  overhead" check, which conflates the two: a wall or hill between the camera
  and a low sun hides it even with open sky directly overhead, and a gap in an
  overhang can reveal a body the camera's own overhead column does not have
  clear sky above. A small jittered bundle of 5 rays (1 centre + 4 ring, ~4.6
  degree radius) is cast toward the body; each ray is walked with a 3D grid
  (Amanatides-Woo) traversal that visits every voxel it passes through, up to a
  96-block bound, rather than fixed-distance point samples — a point-sampled
  ray can step clean over a wall only one block thick if the sample points
  happen to land on either side of it, which a cell-by-cell traversal cannot
  do. A ray that leaves the loaded world (`Level#isLoaded`, never forcing a
  chunk to load) or exits the world's build height before hitting a fully
  light-opaque block (`BlockState#getLightBlock >= 15`) is treated as unblocked
  for the rest of its length — a real body is effectively at infinity, so
  nothing past the bounded probe distance can be checked either way. The
  96-block bound is a performance/precision trade-off for an everyday build's
  walls and roofs, not a guarantee against arbitrarily large structures.
  Because the bundle only has 5 rays, the RAW fraction this produces each
  frame can only take a handful of discrete values (fifths); that raw sample
  is then smoothed over time (`CelestialTint#smoothTowards`, persisted
  per-body across frames, moving at most `0.08` per frame toward the latest
  raw sample — about a dozen frames, under a quarter second at 60 FPS, to
  fully cross) so the rendered tint fades gradually as the camera crosses a
  cover edge rather than jumping straight to the next discrete sample.

No in-game visual confirmation was performed for this feature (no live client in
this environment); the angular weighting, horizon smoothing, jittered-ray-bundle
construction, cross-frame visibility smoothing, and color-blend math are covered
by unit tests (`CelestialTintTest`) exercising toward/oblique/away angles,
independent sun/moon weighting, visibility-zero collapse, horizon-band
smoothness, bounded/no-overshoot step-wise smoothing, and the bounded-output
guarantee, but the actual Minecraft-side wiring (sun angle, sky type, rain,
block occlusion queries) has not been visually verified in a running client.

With the default four slices per base cell, 4-block Vapor and Smoke cells use
1-block slice spacing at every LOD. Alpha remains integrated over each slice's
thickness, preserving total optical density. Zero-density volumes exit before
geometry allocation.
Actual performance and in-game appearance remain for user verification.

LOD changes rendering only. Vapor simulation uses 4x4x4-block cells and
200-tick checks (10 seconds at 20 TPS), with unchanged condensation chance and
consumption per check. Cache/render/sync intervals and persistent data are
unchanged. Each material stops at its own cutoff, with cached visuals only from
previously seen areas; LOD does not load distant chunks. No world reset is needed.

## Dynamic and world illumination

Held luminous items (main or off hand for players and mobs) and dropped items now illuminate nearby blocks and entities, including moving/falling items. A stack gives the same light as a single item. Torch blocks extinguish while the source position is submerged in water; the normal underwater behavior of other luminous block items is not changed. The same transient field contributes to atmosphere volumes and camera fog, independently of terrain mode.

The field is computed through six neighboring cells using real block opacity and vanilla face occlusion: solid walls block it, paths around open doorways attenuate naturally. No invisible light blocks, server light-engine replacement, saved light maps or chunk loads. Ordinary natural monster spawn placement predicates that use vanilla's `Monster.isDarkEnoughToSpawn` see the extra block light, preserving dimension-specific light thresholds and random tests. Spawners and other spawn reasons, special spawn predicates, crop growth, snow melting and ice melting retain their normal behavior.

Server-config `illumination` options (`dynamicatmosphere-server.toml`):

- `enabled`, `heldItems`, `droppedItems`, `emissiveBlockItems`, and `naturalMonsterSpawning` (all default true).
- `itemLightLevels`: comma-separated `namespace:item=0..15` overrides, including modded item IDs; `=0` disables that source. Defaults explicitly list ordinary/soul/redstone torches. Other luminous block items use their default block-state emission if `emissiveBlockItems` is enabled. Malformed entries are ignored.
- Client `illumination.rendering` (default true) controls moving terrain/entity light independently of server spawn protection and fog. `lightUpdateIntervalTicks` (default 2, 1–20), `maxSourceDistance` (64 blocks), `activeSourceLimit` (64), `distanceBasedUpdateThrottle` (default true), and `stationaryCache` (default true) can be tuned independently. With stationary caching off, selected fields are refreshed in rotation, subject to the same work cap.
- `propagation`: `OBSTRUCTION_AWARE` (default), `DISTANCE` (faster client-only approximation deliberately ignoring solid obstructions), or `DETAILED` (additional partial-face attenuation from 4×4 silhouette samples; Layered Blocks uses its nominal layer height rather than precision collision ramps). Server gameplay always uses the same opacity-aware propagation regardless of that setting.
- `interpolation`: `OFF` snaps moving source updates; `SMOOTH` blends RGB and scalar fields over the configured update interval at tick rate; `PER_FRAME` also blends entity and fog sampling at frame rate. Wet, discarded or obstruction-invalidated fields are not blended into the new geometry. Terrain remesh work remains paced.
- `flicker`: `OFF` (default), `SUBTLE` mild or `REALISTIC` stronger irregular client-only flame intensity changes. Both moving and placed flame sources modulate cached light, not geometry or server spawning. Static flicker participates in Enhanced/Replacement terrain and their independent fog contribution; pure Vanilla retains native placed-block behavior. Non-flame emitters such as sea lanterns remain steady.
- `dynamicFogIllumination`: `OFF`, `BASIC` (uniform camera-level contribution), `PER_VOLUME` (default, each volume centre), or `PER_SAMPLE` (centre plus the octant samples of coarse volumes). The same modes are available independently as `placedBlockFogIllumination` and `skyFogIllumination`. OFF disables the respective custom light contribution (native pitch-black darkness rules remain). Camera fog samples the camera itself. `fogColorAbsorption` multiplies material pigments by incident light colors; disabling it blends the scattered light hue instead. `itemLightColors` maps individual luminous item IDs to RGB tints.

The separate client config `dynamicatmosphere-world-light-client.toml` controls world modes: VANILLA keeps native placed-block and skylight rendering (optional dynamic light still works, with moving-source hue only when dynamic colors are enabled and native light does not dominate); ENHANCED preserves native brightness while adding per-source RGB hue when the quad has complete custom coverage; REPLACEMENT uses custom RGB brightness and geometric sky propagation when sufficiently discovered, with native lighting fallback on pending/uncovered sections in either custom mode and Enhanced fallback during Night Vision, Conduit Power or forced-bright dimensions. Block, dynamic and sky color toggles preserve neutral brightness. Static source processing defaults to 256 nearest emitters, radius 8 sections and 16 section updates/frame, with bounded work and vanilla fallback. Sky colors and emitter palette overrides are separately configurable. The vanilla-model terrain path blends colors across quad corners; legacy entity lighting uses scalar dynamic brightness. Fog remains independent of selected world mode.

Performance design: the server spatially indexes sources and solves nearby fields on demand; a stationary field is cached until it moves, changes strength, or its neighboring opacity/chunks change. At most two solves per level tick, with a 4 ms cumulative work limit before starting another (one indivisible solve can take longer). A deferred cache uses vanilla light for a server query until a later tick; dense crowds are bounded to the nearest 16 candidates. The client selects the configured nearest sources (64 within 64 blocks by default), publishes an immutable sparse block-light snapshot to chunk-build workers, and dirties only changed sections, normally twelve nearest sections per tick. Excess queued flags are handed to vanilla's bounded mesh scheduler. It uses regular block-quantized mesh lighting and existing smooth vertex/fog shading rather than a per-frame GPU light volume; moving source fields are solved as they cross block boundaries and can blend between successive cached fields, while the actual terrain remesh is necessarily asynchronous. Smooth/Per-frame modes do not imply a GPU light-volume or every terrain mesh being rebuilt every frame. Detailed propagation and flicker add bounded CPU work; static flicker is composed across a round-robin queue of affected sections. Alternate terrain renderers/shader packs that bypass vanilla/NeoForge light coordinates and distant LOD meshes are not guaranteed to pick up this light. The existing atmosphere simulation watchdog and persistent material data are untouched.

## Pitch-Black Darkness

Places with block light 0 and no skylight render black instead of the vanilla grey floor, so a
pack does not need a separate darkness mod. Sealed unlit caves and unlit parts of the Nether
(including Nether Depths) are the main cases. Torches, lanterns, lava, glowstone and sunlight keep
their light, every block-light step stays brighter than the one below it, and open-sky days and
nights keep their vanilla look. Night Vision, and Conduit Power underwater, still brighten
everything exactly as in vanilla. The End's always-bright lightmap is left alone.

How it works: vanilla computes its 16x16 lightmap as usual, and just before the texture is
uploaded the zero-light floor (the block 0 / sky 0 pixel, lifted by dimension ambient light and the
brightness slider) is subtracted and the rest re-stretched. The floor is removed fully with no
skylight and fades out as skylight rises. The lightmap is not replaced. Atmosphere volumes use the
same curve on the light sampled at the volume (centre, plus octant centres for coarse volumes,
re-sampled every 8 ticks), so vapor, cave fog and coloured gases render black in pitch darkness
instead of painting a grey or coloured haze over it, while volumes near a torch, lava or open sky
keep their colour; opacity is unchanged. Glow Gas and Glowstone Gas stay self-lit. Vanilla fog is left alone by
default. Everything is client-side: server lighting, mob spawning and world data are unchanged, and no
world scan is added.

Client config, `config/dynamicatmosphere-client.toml`, section `[darkness]` (changes apply within a
tick, no restart):

| Key | Default | Effect |
| --- | --- | --- |
| `pitchBlack` | `true` | Set `false` to return to the vanilla lightmap and volume colours. |
| `darkenFog` | `false` | Opt-in. Fade the whole fog/clear colour toward black while the camera stands in pitch darkness, so unrendered gaps and distant fog do not glow grey. It follows the camera's light, not what is being looked at, so a lit landmark inside the fog range (a distant lava lake seen from an unlit Nether ledge) can fade into black. |
| `yieldToMods` | `darkaroundme,dark,darkness,true_darkness,truedarkness` | If any listed mod id is loaded, built-in darkness stays off and the log says which mod caused it, so two lightmap edits never stack. Remove an id to force built-in darkness on. |

DarkAroundMe is not required and is not loaded by Dynamic Atmosphere.

A volume that still shows in a dark scene is either Glow Gas or Glowstone Gas, which are self-lit and stay visible
on purpose, or another material with a little light at its cell: skylight leaking in (sky 1 or 2)
keeps a faint share of the colour, just as it does for the blocks there. QA can tell the two apart
with the probe in the [test-only QA fixture](#test-only-qa-fixture).

## Persistent Visual Cache

The 0.7.0-alpha.1 feature release retains previously seen atmospheric visuals
across client sessions. Cached Vapor fog renders up to **twice the client view
distance**, only in previously seen areas. Older farther-away cache data is retained,
not displayed past the current cutoff. It can be stale: this is an
approximate visual cache, not simulation, current terrain knowledge, or a way to
load distant chunks. Fresh server observations supersede cached visuals for
their snapshot/chunk scope; cached visuals never add material to the server.

A stable world UUID stored in server SavedData scopes protocol-8 snapshots and
chunk freshness. Client files live under
`gameDirectory/dynamicatmosphere-cache`, keyed by hashed server/world/dimension/
layout identity. Worlds are separate; a newly reset world receives a fresh UUID
instead of reusing the old world's visuals. This update does not require a reset.

Changed chunks are written atomically every 10 seconds and on disconnect.
The disk cache is bounded to **64 MiB and 8,192 files**, and restoring cached
visuals into RAM is limited to **200,000 cells**. These are client visual-cache
limits, not limits on authoritative chunk-persisted simulation. Disconnect and
dimension changes clear live session state without discarding persisted visual
history belonging to another scope.

Operators can run `/dynamicatmosphere status` and `/dynamicatmosphere smoke status` to inspect
runtime counters.
`/dynamicatmosphere delete-material-data` is a temporary permission-level-2
administrative/console command. It only prints a warning until the operator runs
the literal `/dynamicatmosphere delete-material-data confirm`; confirmation
permanently deletes Vapor, Smoke, and every additional material currently held in
the mod's loaded runtime chunks and clears their in-memory schedules, sync state,
and capacity caches. Its result lists affected cells by dimension and material and
reports unreadable loaded payloads it skipped.

It intentionally does **not** scan or delete unloaded chunk attachments. NeoForge
only exposes an attachment through an already-loaded `ChunkAccess`; the supported
API does not enumerate unloaded persisted chunks. The command therefore never
force-loads chunks and never edits raw region files, because either approach could
alter unrelated data or overwrite corrupt/unknown attachment payloads.

Follow-up proposal — owner: the Dynamic Atmosphere persistence maintainers. Before
offering a whole-world purge, add a NeoForge-supported offline migration API that
enumerates serialized chunk attachment compounds without creating `LevelChunk`s,
validates each of the three Dynamic Atmosphere payloads, and atomically rewrites
only a validated Dynamic Atmosphere attachment key. Its contract must leave every
other chunk tag/attachment byte-for-byte intact, skip and report malformed or
unknown payloads, never generate/load a chunk, and be covered by disposable
region fixtures. Until that API exists, a complete offline purge is unsupported;
this temporary command must remain loaded-state-only.

## Destructive Pressure

Pressure relief remains enabled by default for all materials. Only confirmed
blocked overflow can authorize it, with a fresh overflow search before destruction.
Each authorized attempt chooses a scope: neighbor probability equals the source
cell's air-block fraction, and source-cell probability equals its occupied fraction.
This chooses where to search, not a separate probability of breaking a block.
The source scope selects its weakest eligible block; the neighbor scope excludes
the source and selects the weakest block in the nearest reachable face-neighbor
layer. Hardness ties use deterministic coordinates. A scope without a candidate
does not fall back to the other scope. Unknown boundaries or exhausted search
budgets cannot authorize destruction. Bedrock in a source cell blocks downward
transfer, not side/up transfer. Successful breaks use vanilla item drops and add
**1 material unit** at the broken cell before another overflow-relief check.
Negative-hardness and intrinsically unbreakable blocks are exempt; there is no
claim/protected-area support. Pressure shares a limit of four attempts per sampling
interval. Work is
bounded per pass, not an unlimited search
or guarantee of immediate relief. Closed unbreakable surroundings leave excess
blocked and reported rather than deleting it.

Back up existing worlds before upgrading. Downgrading the mod does not restore
broken blocks; restore the backup to roll back terrain damage. This alpha's
pressure implementation still requires build and server/client verification.

## Lava, Ice, and Obsidian

`0.21.0-alpha.1` adds an ice ladder that lava degrades one rung at a time via
NeoForge's `FluidInteractionRegistry`, each rung paying out a different
lava-side result:

| Neighbor block | Neighbor becomes | Lava becomes |
| --- | --- | --- |
| Ice | Water | Magma block |
| Packed ice | Ice | Obsidian |
| Blue ice | Packed ice | Obsidian |

Blue ice and packed ice both route to obsidian, not just water — lava does
not simply melt them. Only ice's own rung produces water; there is no
config option to change that.

`FluidInteractionRegistry`'s adjacency check never looks straight down: it
walks `LiquidBlock.POSSIBLE_FLOW_DIRECTIONS` (down, south, north, east, west)
and tests `pos.relative(direction.getOpposite())`, so the neighbors actually
probed are up, north, south, east, and west. **Ice directly below a lava
source never triggers any of these three rules** — only ice beside or above
the lava does.

**Known, accepted exception:** blue ice directly above soul soil still makes
basalt, not obsidian — NeoForge registers its own lava + soul-soil-below +
blue-ice-adjacent → basalt interaction ahead of this mod's, and that is left
unfixed. This only affects the standard basalt-generator layout (blue ice
resting on soul soil); blue ice beside lava with no soul soil below still
converts to packed ice and obsidian as tabled above.

All three rules remove the lava fluid at its own position (converting it to
magma or obsidian), which is exactly the transition Smoke already emits for
via the existing lava-removal mixin hook; no mixin changes were needed.

## Fans and Configuration

Fans affect cells up to 4x4x4, which now covers every material: Vapor, Smoke,
Dust, Exhaust, Obsidian Powder, Void Gas, Slime, Nether Gas, Glow Gas, and Nether Fog. Void Gas and Slime previously used
larger cells and were unaffected; they are fan-transportable as of `0.20.0-alpha.1`.

When Create is installed, a rotating Encased Fan performs intake followed by output
on a separate five-second pass. Positive RPM draws evenly from the five neighbors
other than the facing neighbor, then pushes toward that facing neighbor. Negative
RPM draws from the facing neighbor, then distributes evenly to the other five.
The fan can start with an empty cell. Each stage has one shared RPM-sized budget,
not a full budget per neighbor; shortages redistribute to other eligible neighbors.
Output can also use material already in the fan cell, and blocked output retains intake there.
Requested movement is `floor(abs(RPM) * createFanTransportPerRpm)`, defaulting to
1.0 units per RPM. Fans never roll the ordinary simulation's 75% skip.
`integrations.createFanIntervalTicks` defaults to 100 ticks, and
`integrations.maxFanChunksPerTick` defaults to 32 to spread scanning work.
Destinations with any empty space may
be overfilled, leaving normal pressure simulation to spread material or break
blocks. Source material, the numeric storage ceiling, loaded/readable terrain,
and liquid/bedrock downward barriers still bound transfer. At 256 RPM, a fan
requests up to 256 units of intake and 256 units of output per pass per supported
material. Integer remainders rotate between neighbors to avoid fixed-axis bias.

Portal-containing loaded sections are palette-filtered, then scanned for each
portal block. `obsidianPowder.portalBlockEmission` controls the total emitted on its
two faces per producer pass (default 100, zero disables). Other passive Obsidian Powder
sources retain their random sampling. `obsidianPowder.passiveBlockEmission` remains the
general passive source; plain obsidian has its own `obsidianPowder.obsidianBlockEmission`
(default 1), and crying obsidian has its own `obsidianPowder.cryingObsidianEmission`
(default 1000).

`runtime.simulationSkipChance` applies to all ten materials (default 0.75,
zero processes every due cell, one skips every due cell). It replaces the old
Vapor-only `vapor.skipChance` setting; producer cadence is independent.

Server gameplay, cadence, work-budget, and fan settings live in
`config/dynamicatmosphere-server.toml` on the current dedicated server; older
installations may use `<world>/serverconfig/dynamicatmosphere-server.toml`. Client rendering,
max distance/fade, optical density, and allocation settings live in
`config/dynamicatmosphere-client.toml` under the game directory. Runtime code
reads immutable configuration snapshots; NeoForge config reloads replace those
snapshots, so exposed server settings and client presentation settings apply
without restarting. The client `allocation.cellBudget` setting is the exception
and requires a game restart. Structural cell sizes, storage formats, and network
protocol are intentionally not configurable and change only with a matching mod
update on both sides.

## Portal Transfer Sinks and Dimension Configuration

A Transfer Sink consumes atmospheric material locally but does not destroy
it: it re-emits the same amount at a linked destination. This is the whole of
cross-dimension atmosphere; there is no separate "portal pollution" feature,
and no scenario-specific Java logic backs it.

- **Verified destinations only:** the sink remembers every portal block
  position its own loaded-chunk scan has observed, per dimension, replacing
  each chunk's remembered positions whenever that chunk is rescanned (so a
  destroyed portal falls out of the cache next time its chunk is visited). A
  transfer only ever proceeds against a position this cache already
  contains — never a freshly computed or guessed one. The vanilla 8:1
  Nether/Overworld coordinate scale is only a search anchor: vanilla's own
  portal linking can place the real exit at a displaced X/Y/Z, so a Nether
  transfer looks for the nearest already-observed portal within
  `PortalTransferSink.NETHER_LINK_SEARCH_RADIUS` (128 blocks) of the scaled
  anchor in the destination dimension, not the raw anchor itself. If nothing
  verified is nearby, the transfer is declined for that pass rather than
  emitting into unrelated terrain.
- **Nether portals:** a Nether Gas cell at a Nether portal block transfers up
  to `portalTransferSink.throughputPerPortalBlock` units (default 64) per
  producer pass to the nearest verified portal position on the other side
  (see above). A poorly ventilated Nether portal room becoming hazardous is
  emergent: it falls out of Nether Gas's own Netherrack source, this
  transfer, and ordinary destination-side emission — nothing scenario-specific
  was added for it.
- **End portals:** every generic-grid material (Dust, Obsidian Powder, Void
  Gas, Exhaust, Slime, Nether Gas) near an End portal block transfers into The
  End's own verified exit-portal position at the same throughput — The End's
  portal is not coordinate-linked to the source at all, unlike the Nether, so
  any already-observed End portal position is used — where the dimension
  configuration below makes it dissipate almost immediately. This makes an
  activated End portal a practical pollution-disposal mechanism, the same way
  routing factory smoke into one is: an emergent use of normal atmospheric
  rules, not an industrial feature in its own right.
- **Never forces a load:** besides never resolving a destination it hasn't
  already observed, emitting into that destination also only succeeds
  against an already-loaded, already-tracked chunk. If either check fails
  this pass, the transfer is skipped entirely — the source material is left
  in place (nothing is consumed until the matching emit succeeds) and retried
  on a later pass. A portal links two independently simulated regions; this
  sink intentionally never forces either one to stay active just because the
  other is.
- **Out of scope for this mechanism:** Smoke and Vapor use a separate legacy
  grid without a public cross-grid consume API; transferring them through
  portals is left to a follow-up.

Dimension configuration stays deliberately small — material-specific
behavior belongs in material definitions, not here. Today only The End has
an override, under `dimensions.theEnd` in `dynamicatmosphere-server.toml`:
`honorPreferredAltitude` (default `false`) skips the shared fill-biased
vertical movement entirely in that dimension, and
`globalDissipationMultiplier` (default `100`) scales up the generic
material grid's own dissipation chance there. Together these turn The End
into the "atmospheric annihilator" the design calls for, without the End
needing an oxygen system or any dimension-specific gameplay code.

## Config Versioning

Each config file has a format version that the mod records in a small file
next to it: `dynamicatmosphere-server.toml.version` and
`dynamicatmosphere-client.toml.version`, each holding just a number. The
version is not kept inside the TOML, because NeoForge removes any key outside
the mod's config spec when it loads the file. Editing the settings never
affects the version file, and a restart never resets edited settings.

Before NeoForge reads a file, the mod checks it:

- A file with no version record (including one whose old in-file
  `configVersion` key NeoForge already removed) is kept exactly as it is, and
  the current version is recorded.
- A file at the current version is left alone.
- An older server file that has an in-place migration (versions 1 to 5) is
  migrated: custom values are kept, and only old default values move to the
  new defaults.
- Any other version (a genuine format change, or a file from a newer
  release) is renamed to `<name>.toml.bak-<oldVersion>`, for example
  `dynamicatmosphere-server.toml.bak-0`, and a warning names the backup.
  NeoForge then writes fresh defaults. An existing backup is never
  overwritten: later ones get `-2`, `-3` and so on. **This resets that file's
  configuration**; re-apply any customization by hand from the backup.

The global `config/` copies are checked at mod load. A dedicated server's
per-world `<world>/serverconfig/dynamicatmosphere-server.toml` override, if one
exists, is checked on every server start; the mod never creates a per-world
override itself.

## Lava and Magma

Removing a magma block, by any actor or mechanism (player, explosion, piston,
mob, or an automated machine), independently rolls a chance to leave a lava
source (`Blocks.LAVA` at level 0, never flowing) at the removed position.
`magma.breakLavaChance` controls the odds (default `0.1`, range `0.0`-`1.0`)
and, like the rest of server config, is read fresh on each roll: a config
reload takes effect without a restart. Placing magma, or a magma block
replaced by another magma block, never rolls; only a tracked magma position
genuinely becoming non-magma does. The lava is written at the end of the tick and
only into a vacated (air or fluid) position: a block that took the removed
magma's place that same tick, such as a piston head or a placed container, is
left untouched and no lava appears.

## Optional aggregate observability

When [Sickos Observability](https://github.com/brooswit-minecraft/sickos-observability) is installed and its observer is enabled, Dynamic Atmosphere contributes four fixed metrics through its optional primitive API. It declares the schema once, samples every 20 accepted simulation ticks, and does not record while frozen, absent or disabled. The observer owns all export and configuration; Dynamic Atmosphere has no required dependency, SDK key, network client or additional world scan.

- `dynamicatmosphere.sources.processed`: sources processed in the sampled simulation tick (histogram, sources).
- `dynamicatmosphere.work.remaining`: sampled remaining-work flag (0 or 1).
- `dynamicatmosphere.pending.imports`: queued chunk imports at sample time.
- `dynamicatmosphere.material.moved`: cumulative moved-unit delta between enabled samples; rebased on initial enable, counter reset or world change.

These are aggregate samples, not per-cell or per-player observations. The source histogram is a sampled per-tick value, not the total of all 20 ticks. Neither mod is required by the other.

## Development

Set `JAVA_HOME` to a JDK 21 installation, then run:

```sh
./gradlew build --no-daemon
```

The jar is `forge/build/libs/dynamicatmosphere-<version>.jar`.
`version.txt` is the default version; CI passes the same value as `-Pmod_version`.

- `engine/` is a pure Java library. Its tests and `verifyNoMinecraft` task enforce
  that Minecraft and NeoForge are absent from its classpath.
- `forge/` contains the Minecraft adapter and packages the engine's compiled
  classes directly into the shipped jar. Runtime material grids use the Forge
  adapter; the additive pure-Java definition foundation remains separate.

### Test-only QA fixture

Test tools are not in the released mod. `./gradlew build` puts them in separate companion mods under
`forge/build/fixtures`, and CI keeps those jars as build artifacts only; no release includes them.
Each one works only with the Dynamic Atmosphere build of the same version.

`dynamicatmosphere-qa-fixture` adds, for operators (permission level 2):

- `/qafixture demo` adds a full cell of Vapor around the player.
- `/qafixture wind probe`, `wind crosswind <x> <z> [radius]`, `wind clear` and `wind measure <ticks>`
  read, replace and measure the current that pushes players.
- `/qafixture wind entities crosswind <x> <z> [radius]`, `clear` and `measure <ticks> [radius]` do the
  same for items, projectiles, mobs and other entities.

On the client, `/qafixtureclient probe [radius]` (radius in 4-block cells, default 1, up to 4) lists
each atmosphere material held around your eyes, whether it is self-lit, the light at that cell and
how much of its colour is kept. A test crosswind starts and stops in one step at the edge of its
radius; a simulated current is blended across cells.

## Installing from GitHub releases

Dynamic Atmosphere is published as GitHub releases at
https://github.com/brooswit-minecraft/dynamic-atmosphere/releases, the canonical
source. It is not listed on Modrinth. Install it by hand on the server and on every client
(Minecraft 1.21.1, NeoForge 21.1 or newer); NeoForge refuses to start if either
required mod is missing.

1. From the release's assets, download `dynamicatmosphere-<version>.jar` and
   `dynamicatmosphere-<version>.jar.sha512`. In that folder, run
   `sha512sum -c dynamicatmosphere-<version>.jar.sha512`; it must print `OK`.
2. Download Layered Blocks (mod ID `layeredslopes`) from its official GitHub
   release, at the version the release notes name (0.13.0 or newer today):
   https://github.com/brooswit-minecraft/layered-blocks/releases
3. Download Flowing Fluids 1.0.6 or newer for NeoForge 1.21.1 from its official
   project page: https://modrinth.com/mod/s1I3BT95
4. Put the three jars in the `mods` folder of the server and of each client.

Each release's notes repeat these steps with the exact versions, taken from the
released jar. Use only jars from these official pages; back up worlds first.

### CurseForge and Nexus Mods

GitHub releases are the original; other sites only get the same jar. A workflow for each site can send a new
release there by itself. Both are off (`curseforge_publishing` and `nexus_publishing` in
`distribution.properties`) until the steps in [docs/publishing-setup.md](docs/publishing-setup.md) are done. More:
[CurseForge](docs/curseforge-publishing.md), [Nexus Mods by hand](docs/nexus-release-checklist.md),
[Nexus page text](docs/nexus-listing.md).
This mod has no page on either site yet.

## Automated Releases

**Automatic GitHub releases continue without Modrinth.** Every merge to `main`
that adds a changelog fragment still releases automatically: GitHub releases are
the canonical distribution. Modrinth is retired for this project: its Modrinth
listings were deleted on Dec 23, 2026, and `distribution.properties` sets
`modrinth_publishing=disabled` (Modrinth's rules do not allow publicly listing
primarily AI-generated projects). While it is disabled, a release builds,
tests and boot-checks the jar exactly as before, creates the GitHub release with
the jar and its `.sha512` checksum, reads both back from GitHub, and skips every
Modrinth step and the Sickos dispatch. The run summary and a warning say that
nothing went to Modrinth. An integrated release (which updates the modpack from
the Modrinth read-back) is refused before anything is built, and the draft-create
workflow refuses its live create. The setting must be exactly `enabled` or
`disabled`; anything else stops the release. Turning Modrinth back on is a
reviewed change to that line, and would also need a new listing, since the
project ID below no longer exists; the strict Modrinth dependency check and
read-back below then apply again. The rest of this section describes the
enabled path, kept for that case.

Change `version.txt` and `CHANGELOG.md` with a release-worthy change. Merging to
`main` automatically builds and tests, creates a GitHub release with the jar,
syncs the Modrinth description, and publishes the native NeoForge version there.
GitHub is the primary artifact source. Workflow dispatch retries the checked-in
version; it is a **live publish**, not a dry run. Existing artifacts are never
overwritten. An existing Modrinth version is reused only if its hash and metadata
match; a mismatch fails rather than replacing a release.

The version section in `CHANGELOG.md` being released must declare exactly one
`Category: patch|minor|breaking` marker; the release fails before anything is
built or published if it is missing, invalid, or duplicated, and a `breaking`
category additionally requires a non-empty `## Migration` subsection. After an
authenticated Modrinth read-back confirms the published version, CI notifies
the Sickos modpack with a `repository_dispatch`. The full cross-repo contract
(payload keys, credential paths, idempotency, manual re-send recovery) is in
[`docs/release-dispatch-contract.md`](docs/release-dispatch-contract.md).

Repository configuration for the enabled path (not needed while Modrinth is
disabled):

- Secret `MODRINTH_TOKEN` with project/version write permission.
- Variable `MODRINTH_PROJECT_ID`: was `PZV7RorC`, whose listing was deleted.
- `modrinth/body.md`: formatted listing description.
- `modrinth/short-description.txt`: listing summary.
- `modrinth/project.json`: this release's Modrinth environment and submission policy.
  CI applies the environment only to the version in `version.txt`, preserving
  older releases' compatibility metadata.
- Optional secret `SICKOS_DISPATCH_TOKEN`, or optional secret
  `SICKOS_DISPATCH_APP_PRIVATE_KEY` + variable `SICKOS_DISPATCH_APP_ID`, for
  the sickos dispatch above. Neither is required: with no credential
  configured, the dispatch is skipped with a warning and the release still
  ships. See `docs/release-dispatch-contract.md`.

Pre-release versions use the alpha channel. While this project is 0.x, use a
minor bump for added capability or incompatible changes, a patch for compatible
fixes, and increment the prerelease suffix for revisions to an unreleased alpha.
Never reuse a published version. Documentation-only changes need no release.

Modrinth moderation is separate from artifact publication. CI submits a draft
after publication when `submit_for_review` is enabled; moderator approval is
still external. Changes under `modrinth/` also trigger the idempotent sync/release
workflow without changing the artifact version. The existing draft-create
workflow is only for initial provisioning; do not create a second project.

## Runtime Verification

Local server/client testing is intentionally skipped for this release at the
user's request. CI verifies the build; hosted checks verify startup and status
after release. User-run server/client checks cover visuals, pressure, and
save/reload behavior. Neither a build nor a healthy server proves client visuals
or cache correctness; those checks remain pending user verification.

After adding the published Modrinth version to Sickos, use Sickos' normal version
bump and CI release/deploy path. Verify the hosted jar hash, restarted server, and
runtime command; retain the existing world.

## World generation atmosphere

Place a JSON file in `data/<namespace>/atmosphere/worldgen_block_to_atmosphere/`. During initialization of a newly generated chunk, each rule gets one roll per matching block. A successful roll adds material to the atmospheric cell at the chosen position and preserves the source block. The scan resumes after unloads. Ordinary `block_to_atmosphere` rules handle ongoing gameplay independently.

```json
{
  "blocks": ["minecraft:sand", "minecraft:red_sand"],
  "material": "dynamicatmosphere:dust",
  "chance_per_check": 0.12,
  "amount": 16,
  "placement": "above_air"
}
```

Use `block` for a single block ID or `blocks` for a list. Set `material` to a registered atmospheric material. The default chance is 1 and the default amount is 1. The default placement, `above_air`, requires air directly overhead. `adjacent_air` chooses a random air face within the chunk, and `at_block` emits into the source block's atmospheric cell. Optional `dimension`, `min_y`, and `max_y` restrict the source location (both height bounds inclusive). To disable a bundled preset, override its file in a higher-priority pack with `{"enabled": false}`.

The optional `biome` field accepts a biome tag such as `"#minecraft:is_ocean"`. Use it to give the same block different atmosphere in different regions. [Bundled worldgen rules](forge/src/main/resources/data/dynamicatmosphere/atmosphere/worldgen_block_to_atmosphere) · [Material catalog](docs/worldgen-atmosphere.md)

[Block-to-atmosphere rules, triggers, and gameplay presets](docs/block-sources.md)

[Atmosphere-to-block deposition, weathering, and growth rules](docs/atmosphere-to-block.md)

[Atmosphere-triggered encounters and habitat rules](docs/atmosphere-spawns.md)

[Atmospheric exposure and potion-effect presets](docs/atmosphere-effects.md)

### Experimental fog rendering modes

The Mods list → Dynamic Atmosphere → Config → Fog and dynamic lighting → Rendering panel exposes `fogRenderMode`. **SLICES** is the default, original camera-facing renderer. **RAY_MARCH** is an experimental world-aligned density atlas with cell-boundary ray integration and terrain depth clipping, preserving the material palette/lighting and approximate optical density. At coarse grid resolutions the field is averaged over larger cells. Ray integration has a bounded maximum traversal count, so very low settings may truncate distant fog. Fabulous graphics or unavailable shader/scene depth fall back to slices; shader packs and other renderers require separate compatibility testing. The experimental mode does not change atmospheric simulation.

Slice count, ray grid resolution, ray traversal cap, and existing fog distance are client presentation controls. The optimizer may try supported options using temporary leases; a confirmed trial commits the actual config setting via the provider API, so disabling optimization does not undo accepted improvements. Failed or interrupted trials revert to the last accepted settings. Ray quality experimentation is opt-in until performance has been evaluated.
