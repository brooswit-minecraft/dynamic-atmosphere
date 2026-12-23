category: minor

# 1.3.0-alpha.1

Category: minor

### Changed
- Overfull Dust now deposits exactly one Layered Blocks dirt layer instead of a full gravel block: a new one-layer stack on a supported floor or hanging from a supported ceiling, or one more layer on an existing dirt layer stack that has room. It never writes over other blocks or fluids, never adds to a full stack, and consumes Dust only when the layer is placed. Chance, cost and the `dust.gravelChance` config key are unchanged. Gravel placed by earlier versions stays as it is, and worlds load normally.

### Added
- Layered Blocks 0.7.0 or newer (mod ID `layeredslopes`) is now a required dependency on both server and client. Without it NeoForge refuses to start and names the missing mod.
- Releases are published only as GitHub releases, which continue automatically on each release merge to `main`. Modrinth publishing is turned off and Dynamic Atmosphere is no longer listed there. Each release now attaches the jar's `.sha512` checksum, checks both files back from GitHub, and its notes explain how to install the mod and its two required mods by hand.
