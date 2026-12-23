bump: patch

### Fixed

- **Edited server settings no longer reset on every restart.** NeoForge removes keys it doesn't know from a config file when it loads it, and that included the mod's own `configVersion` marker. On the next start the mod found no marker, treated the file as outdated, and replaced it with defaults. The mod now records each config file's version in a small file beside it (`dynamicatmosphere-server.toml.version` and `dynamicatmosphere-client.toml.version`), which NeoForge leaves alone.
- A config file with no version record, such as one an earlier release already reset and you then edited, is now kept exactly as it is on its first start with this release, and its version is recorded.
- Older server settings files (versions 1 to 5) are migrated in place as intended, keeping custom values. Before, NeoForge removed their marker before the migration could read it.
- A genuine version mismatch still backs the old file up and regenerates defaults, but a new backup no longer overwrites an earlier one (`.bak-0`, then `.bak-0-2`, and so on).
- The mod no longer creates a per-world `serverconfig/dynamicatmosphere-server.toml` override in worlds that had none. Such an override, filled with defaults, took precedence over the global config. Overrides that earlier releases already created are left in place: delete one by hand to make that world use the global config again.
