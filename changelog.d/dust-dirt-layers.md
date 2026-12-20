bump: minor

### Changed
- Overfull Dust now deposits exactly one Layered Blocks dirt layer instead of a full gravel block: a new one-layer stack on a supported floor or hanging from a supported ceiling, or one more layer on an existing dirt layer stack that has room. It never writes over other blocks or fluids, never adds to a full stack, and consumes Dust only when the layer is placed. Chance, cost and the `dust.gravelChance` config key are unchanged. Gravel placed by earlier versions stays as it is, and worlds load normally.

### Added
- Layered Blocks 0.7.0 or newer (mod ID `layeredslopes`) is now a required dependency on both server and client. Without it NeoForge refuses to start and names the missing mod.
- Operator commands `/dynamicatmosphere dust status <pos>` and `/dynamicatmosphere dust emit <pos> <amount>` read one Dust cell and add Dust to it through the normal Dust producer path, for testing.
- Releases now refuse to publish to Modrinth unless every required mod dependency has a Modrinth project, so a Modrinth install can't leave out a jar NeoForge needs. Layered Blocks needs the `LAYERED_BLOCKS_MODRINTH_PROJECT_ID` repository variable until it is published there.
