# Flower essences

Every dye color has an essence, `dynamicatmosphere:<color>_essence`. All flowers of one dye color share the same essence.

## Which flower gives off which essence

| Color | Flowers (`#dynamicatmosphere:essence_flowers/<color>`) |
|---|---|
| red | poppy, red tulip, rose bush |
| orange | orange tulip, torchflower |
| yellow | dandelion, sunflower |
| green | **green hellebore** |
| cyan | **turquoise puya**, pitcher plant |
| blue | cornflower |
| purple | **wild violet** |
| magenta | allium, lilac |
| pink | pink tulip, peony, pink petals |
| brown | **chocolate cosmos** |
| lime | **bells of Ireland** |
| light blue | blue orchid |
| white | lily of the valley |
| light gray | azure bluet, oxeye daisy, white tulip |
| gray | none |
| black | wither rose |

Bold flowers are new. Each crafts into its dye, can be potted, composts, feeds bees, and grows in Meadows and Flower Forests in newly generated chunks. Chunks that already exist don't change.

A datapack adds a modded flower by adding it to the tag of its color.

Each flower has a 1.25% chance per 300 ticks to give off 8 units, about once per Minecraft day, and stops once its cell is 5% full of that essence. A tall flower counts once, not once per half (`once_per_plant` in the rule). A flower in a pot gives off nothing. The rules are the 16 `<color>_flowers.json` files in `atmosphere/block_to_atmosphere/`.

Essence fades: on each gameplay turn a cell loses 10% of it (`dissipation_per_check` in the material's file, 0 to 1, default 0). A material without this field keeps its own way of fading, or doesn't fade. Vapor and smoke refuse it, because the server config sets how they fade. The dimension's `globalDissipationMultiplier` applies on top.

Essence holds together like pollen and dust: every essence has `cohesion_units` 32, so 32 units or less move whole into a fuller neighboring cell of the same color.

## Server work

Essences never take server work away from anything older. Their sources, their spreading and the checks that grow flowers or color wool each have a limit per tick of their own, next to the limits that everything else shares. In a very busy world essences may lag behind the rates above, and every other gas and source keeps the pace it had without them.

## How colors are linked

`data/dynamicatmosphere/atmosphere/color_graph/dyes.json` holds the 16 colors and the links between them. A color always moves one link at a time, along a shortest path to the other color.

| Color | Linked to |
|---|---|
| red | orange, magenta, pink |
| orange | red, yellow, brown |
| yellow | orange, green |
| green | yellow, cyan, lime |
| cyan | green, blue |
| blue | cyan, purple, light blue |
| purple | blue, magenta, black |
| magenta | purple, red, pink |
| pink | red, magenta, white |
| brown | orange, black |
| lime | green, white |
| light blue | blue, white |
| white | pink, lime, light blue, light gray |
| light gray | white, gray |
| gray | light gray, black |
| black | gray, brown, purple |

The ring red, orange, yellow, green, cyan, blue, purple, magenta has no shortcut: the other links never make a path between two ring colors shorter than the ring itself.

**Ties.** When more than one link starts a shortest path, the color listed first in `essences` wins: red, orange, yellow, green, cyan, blue, purple, magenta, pink, brown, lime, light blue, white, light gray, gray, black. This decides 42 of the 240 pairs of different colors. For example green toward magenta goes to yellow, because yellow is listed before cyan.

A pack can replace the file. It is refused, and the previous rules stay, when a link names an unlisted color, repeats, links a color to itself or leaves a color unreachable, when two colors share an essence, or when an essence is vapor, smoke or another built-in gas.

## How meadow flowers spread

Only blocks in `#dynamicatmosphere:essence_wildflowers` take part: dandelion, poppy, allium, azure bluet, the four tulips, oxeye daisy, cornflower, lily of the valley, lilac, rose bush, peony and the five new flowers. One planted by a player, in any biome, takes part too. Every other flower only gives off essence. It never spreads, never turns into grass and is never grown by essence, but its essence can still affect the wildflowers around it.

- **Giving off essence:** when a wildflower gives off essence, there is a 50% chance that it becomes short grass, the one-block plant. The essence and the change happen together or not at all. The ground under it stays as it is.
- **Spreading:** essence in a cell picks one wildflower there as the parent. The child's color is one link from the parent's color toward the essence, or the same color when they match. Green near blue essence gives cyan. The child is a random permitted species of that color. The parent never changes.
- **Growing from grass:** essence turns one short grass plant in its cell into a wildflower of the essence's own color.

A child only grows in air, and a flower from grass only replaces that grass plant. Both need ground the flower can live on, light level 8 and fewer than 4 wildflowers within 4 blocks. A two-block flower also needs air above.

Once a parent, a species and a free spot are found, a spread attempt spends 2 units and has an even chance to grow the child or come to nothing. With no parent, species or spot, nothing is spent.

If either half of a tall flower is refused, or another mod rewrites it at once, both blocks are put back and no essence is spent. The same holds when a flower turns into grass: it then stays a flower and gives off nothing that time. Should another mod refuse even that, its block stays and the attempt counts as done: the essence stays spent, or stays given off.

No wildflower is light blue, gray or black, so a step to one of those colors grows nothing and spends nothing. A pack can add one to the wildflower tag and to its color's tag.

### Settings

`atmosphere/essence_to_flower/` holds two rules per color, `<color>_spread.json` and `<color>_grass.json`:

| Field | Spread | Grass | Meaning |
|---|---:|---:|---|
| `check_interval_ticks` | 800 | 800 | Time between checks of one cell |
| `chance_per_check` | 0.5 | 0.25 | Chance that a check makes an attempt |
| `cost_on_success` | 2 | 2 | Units spent by an attempt, at least 1 |
| `grow_chance` | 0.5 | 1 | Chance that a paid attempt grows something |
| `reach` | 3 | | How far from its parent a child grows, 1 to 8 |
| `replace` | | short grass | The one-block grass plant that becomes a flower: short grass, fern or a similar plant of another mod, never another block |
| `tries` | 8 | 8 | Spots looked at, 1 to 32 |
| `nearby_radius`, `max_nearby` | 4, 4 | 4, 4 | No growth where this many wildflowers are this close |
| `min_light` | 8 | 8 | Lowest light level to grow in |

`source_becomes` in a `<color>_flowers.json` rule sets what an emitting block turns into: `block`, a one-block grass plant as above, `chance`, and `only`, the tag of blocks it applies to. It works for any ongoing block source except vapor, smoke and kinetic ones. Such a rule always counts a two-block plant once, so the whole plant changes together.

## Wool and sheep

Essence also recolors wool blocks and sheep along these links: see [wool and sheep](wool-and-sheep.md).
