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

Essences never take server work away from anything older. Their sources and their spreading each have a limit per tick of their own, next to the limit that all other gases share. In a very busy world essences may lag behind the rates above, and every other gas and source keeps the pace it had without them.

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

Nothing reads the links yet. They are loaded and checked here so that spreading flowers, wool and sheep can all use the same ones.
