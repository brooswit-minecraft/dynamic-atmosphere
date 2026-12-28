# Nexus Mods listing: Dynamic Atmosphere

Text to paste when the account's owner creates the page by hand. Follow
[nexus-release-checklist.md](nexus-release-checklist.md) for the order, the terms, the AI tags and the checks.
This mod has no Nexus page yet. New files can be sent there by a
workflow that is off, see [publishing-setup.md](publishing-setup.md). It never changes the page's text.

`scripts/test_nexus_listing.py` fails if the requirements below stop matching the mod's own metadata.

## Fields

| Field | Value |
| --- | --- |
| Game | Minecraft |
| Name | Dynamic Atmosphere |
| Version | 1.4.0-alpha.1 |
| File | `dynamicatmosphere-1.4.0-alpha.1.jar` from the [GitHub release](https://github.com/brooswit-minecraft/dynamic-atmosphere/releases/tag/v1.4.0-alpha.1), untouched |
| File's SHA-256 | `1008a43e6952fee951a3a7d92baa72b2c31132051cb842707faf5e25fa803180` |
| File type | An alpha: keep "alpha" in the file's name, version and description, and never call it stable |
| Install on | The server and every client |
| License | MIT |
| Source | https://github.com/brooswit-minecraft/dynamic-atmosphere |
| Tags | AI-Generated Content, and AI Media because this text was written with AI. Not AI Assisted |

The version, file and SHA-256 were the newest on December 23, 2026. For a later release, copy them from GitHub.

## Requirements

| Mod | Mod ID | Oldest version | Add it as |
| --- | --- | --- | --- |
| Layered Blocks | `layeredslopes` | 0.13.0 | Nexus requirement: https://www.nexusmods.com/minecraft/mods/1624 |
| Flowing Fluids | `flowing_fluids` | 1.0.6 | Off-site requirement: https://www.curseforge.com/minecraft/mc-mods/flowing-fluids |

Layered Blocks 0.8.0 is on Nexus as mod 1624. Don't upload another mod's jar to this page.

## Summary

```text
ALPHA. Fog, smoke, dust and other gases that spread, pool and change the world around you. It can damage builds, so back up first. Needs Layered Blocks and Flowing Fluids.
```

## Description

Nexus formats descriptions with BBCode.

```bbcode
[b]This is an alpha. It changes terrain and can damage builds as soon as it's installed, and it doesn't respect claims or protected areas. Back up your world first. Removing or downgrading the mod doesn't undo the changes.[/b]

Ten kinds of fog and gas fill the air and are saved with your world. Vapor gathers as fog and clouds, fires give off smoke, footsteps and digging raise dust, and the Nether and the End have their own. They spread, sink, rise and pool in caves, and too much of one in a closed space can break blocks to get out.

[b]What it changes in your world[/b]
[list]
[*]Gas under pressure breaks blocks, which drop as items.
[*]Smoke removes leaves, can turn farmland into dirt and can turn villagers into nitwits, which ends their trades.
[*]Dust turns water into mud and leaves layers of dirt.
[*]Vapor can turn into water, and water can dry up.
[*]Dense gas can hurt players and mobs or make mobs spawn.
[*]Lava and water make magma instead of stone, cobblestone or obsidian, so stone generators stop working.
[*]Places with no light at all are pitch black. Turn that off with pitchBlack = false in dynamicatmosphere-client.toml.
[/list]

[b]Requirements[/b]
[list]
[*]Minecraft 1.21.1 with NeoForge 21.1 or newer
[*][url=https://www.nexusmods.com/minecraft/mods/1624]Layered Blocks[/url] 0.13.0 or newer
[*][url=https://www.curseforge.com/minecraft/mc-mods/flowing-fluids]Flowing Fluids[/url] 1.0.6 or newer, for NeoForge 1.21.1
[/list]
Install all three on the server and on every client, with the same version of Dynamic Atmosphere on both.

[b]Settings[/b]
Amounts, chances and speeds are in dynamicatmosphere-server.toml, and colors and drawing distance in dynamicatmosphere-client.toml. Datapacks can add or change gases and what they do.

[b]Source and license[/b]
MIT licensed. Source code, issues and original releases: [url=https://github.com/brooswit-minecraft/dynamic-atmosphere]GitHub[/url]. The file here is the same jar as on GitHub.

[b]AI use[/b]
Most of this mod's code and this page's text were written with AI coding tools, directed and tested by the author.
```

The account's owner changes the AI sentence if it isn't accurate, and checks every other claim before publishing.
