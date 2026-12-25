# Atmosphere to item

A rule drops a short-lived item on a floor of the cell. The item can be collected like any other, by a player, a mob or a hopper, and is then an ordinary item. If nothing takes it, it vanishes when its time is up. It never becomes a block and is never put into a container at the end.

Files belong in `data/<namespace>/atmosphere/atmosphere_to_item/`. The base mod ships none: its gases settle as layers instead. Do not enable both for one material unless you want both.

* `item` is the item to drop, and `count` how many at once (default 1, at most one stack).
* `cost_on_success` or `cost_capacity_fraction` is required. An item is never free. Nothing is spent when no item was dropped.
* `lifetime_ticks` is how long it lies there (default 100, 1 to 1200). The time stops while its chunk is unloaded and continues after a restart.
* `nearby_limit` (default 8, 1 to 64) is how many such drops may lie within `nearby_radius` blocks of the cell (default 8). With that many around, the rule waits.
* `min_fullness`, `chance_per_check` and `check_interval_ticks` work as in the other cell rules.

A drop needs open air above a block with a sturdy top. These items never merge, with each other or with ordinary drops, so none gains time or hides in a stack. They send no expiry event, so mods that place or store expired items, such as Dynamic Despawn, leave them alone. Neither mod needs the other.

Ask at least as much gas as the item can give back. A slime block gives off 16 layers of 20 units, so this rule costs 320:

```json
{
  "material": "dynamicatmosphere:slime",
  "item": "minecraft:slime_block",
  "min_fullness": 0.6,
  "chance_per_check": 0.05,
  "cost_on_success": 320,
  "lifetime_ticks": 100,
  "check_interval_ticks": 1200
}
```

Switch off `data/dynamicatmosphere/atmosphere/atmosphere_to_block/slime_settles.json` with `{"enabled":false}` in the same pack to have items in place of layers.
