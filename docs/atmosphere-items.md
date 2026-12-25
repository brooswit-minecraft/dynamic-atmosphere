# Atmosphere to item

A rule drops a short-lived item on a floor of the cell. The item can be collected like any other, by a player, a mob or a hopper, and is then an ordinary item. If nothing takes it, it vanishes when its time is up and never becomes a block.

**These rules need the mod Dynamic Despawn, 0.4.0 or newer**, which takes the items away. Without it nothing is dropped, no gas is spent, and the log says so once. The game does not start with an older Dynamic Despawn beside this mod.

Files belong in `data/<namespace>/atmosphere/atmosphere_to_item/`. The base mod ships none: its gases settle as layers instead. Do not enable both for one material unless you want both.

* `material` has to be `paid_only`, like Glowstone Gas and Slime Block Gas. Free gas would make items from nothing, so any other material is refused when the pack loads.
* `item` is the item to drop, and `count` how many at once (default 1, at most one stack). `minecraft:air` is refused, since a drop of it would be nothing.
* `cost_per_item` is required and at least 1. A drop costs `cost_per_item` times `count`, so a bigger stack is never cheaper. `cost_on_success` and `cost_capacity_fraction` are refused here. Nothing is spent when no item was dropped, also when another mod refuses it.
* `lifetime_ticks` is how long it lies there (default 100, 1 to 1200). The time stops while its chunk is unloaded and continues after a restart.
* `nearby_limit` (default 8, 1 to 64) is how many short-lived items may lie within `nearby_radius` blocks of the cell (default 8). With that many around, the rule waits.
* `min_fullness`, `chance_per_check` and `check_interval_ticks` work as in the other cell rules.

A drop needs open air above a block with a sturdy top. These items never merge, with each other or with ordinary drops, so none gains time or hides in a stack. Ordinary drops keep their usual behaviour.

Ask at least as much gas as the item can give back. A slime block gives off 16 layers of 20 units, so one costs 320 here:

```json
{
  "material": "dynamicatmosphere:slime_block_gas",
  "item": "minecraft:slime_block",
  "min_fullness": 0.6,
  "chance_per_check": 0.05,
  "cost_per_item": 320,
  "lifetime_ticks": 100,
  "check_interval_ticks": 1200
}
```

Switch off `data/dynamicatmosphere/atmosphere/atmosphere_to_block/slime_settles.json` with `{"enabled":false}` in the same pack to have items in place of layers.
