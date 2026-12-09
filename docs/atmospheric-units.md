# Atmospheric units

A shared 4×4×4 cell has 64 block positions. Each open position contributes eight units of capacity for each material. A fully open cell therefore reaches normal pressure at 512 units. A half-open cell reaches it at 256. Material above the local capacity remains available for pressure redistribution.

A full water block contains eight fluid units. Water exchange rules can transfer those units directly to or from vapor. A full water block contributes 1/64 of an open cell.

When updating a custom datapack or an existing server config, multiply absolute atmospheric emissions, costs and transport amounts from the old scale by 0.512 and round integer amounts to the nearest unit. Keep positive integer amounts at least one. Fullness fractions, chances, fluid units and tick intervals keep their existing meanings. Saved atmospheric cell amounts convert automatically when read.
