"""Installation steps for a GitHub release, built from the required mods in the jar's mods.toml.

Every required mod (other than NeoForge and Minecraft) must have a known official download here,
so the release notes never leave out a jar NeoForge needs to start. An unknown required mod fails.

Usage: python3 scripts/install_notes.py <jar or neoforge.mods.toml>
"""
import re
import sys
import tomllib

from modrinth_dependencies import mods_toml, required_mods

REPOSITORY = "brooswit-minecraft/dynamic-atmosphere"
DOWNLOADS = {
    "layeredslopes": lambda version: (
        f"**Layered Blocks {version} or newer** (mod ID `layeredslopes`): `layeredslopes-{version}.jar` "
        f"from its official GitHub release, https://github.com/brooswit-minecraft/layered-blocks/releases/tag/v{version}"),
    "flowing_fluids": lambda version: (
        f"**Flowing Fluids {version} or newer** for NeoForge 1.21.1: from its official project page, "
        "https://modrinth.com/mod/s1I3BT95 (the release checks boot with `flowing_fluids-1.0.6-1.21-neoforge.jar`)"),
}


def minimum(version_range):
    match = re.fullmatch(r"\[([^,\]]+),\s*\)", version_range.strip())
    if not match:
        raise SystemExit(f"Expected an open-ended minimum version range, got {version_range!r}")
    return match.group(1)


def install_notes(text, version):
    entries = {entry["modId"]: entry for entry in
               tomllib.loads(text).get("dependencies", {}).get("dynamicatmosphere", [])}
    lines = []
    for mod in required_mods(text):
        if mod not in DOWNLOADS:
            raise SystemExit(f"No official download is known for required mod {mod}; add it to install_notes.py")
        lines.append("- " + DOWNLOADS[mod](minimum(entries[mod]["versionRange"])))
    jar = f"dynamicatmosphere-{version}.jar"
    return "\n".join([
        "",
        "## Installation",
        "",
        "To install by hand from this release's GitHub assets, put these jars in the `mods` folder of the server "
        "and of every client (Minecraft 1.21.1, NeoForge 21.1 or newer). NeoForge refuses to start "
        "without the required mods.",
        "",
        f"- **Dynamic Atmosphere**: `{jar}` from the assets below",
        *lines,
        "",
        f"To check the download, put `{jar}.sha512` from the assets next to the jar and run "
        f"`sha512sum -c {jar}.sha512`. Download only from https://github.com/{REPOSITORY}/releases.",
        "",
    ])


if __name__ == "__main__":
    jar = sys.argv[1]
    version = re.fullmatch(r".*dynamicatmosphere-(.+)\.jar", jar)
    if not version:
        raise SystemExit("Pass the built dynamicatmosphere-<version>.jar")
    print(install_notes(mods_toml(jar), version.group(1)))
