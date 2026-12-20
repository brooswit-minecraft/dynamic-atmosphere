"""Modrinth dependencies for a Dynamic Atmosphere publish, taken from the mod's own mods.toml.

Every required mod dependency (other than NeoForge and Minecraft) must map to a Modrinth project,
or a Modrinth installer would install the version without a jar NeoForge needs to start. A
dependency with no known project fails the check instead of being dropped from the listing.

Usage: python3 scripts/modrinth_dependencies.py <jar or neoforge.mods.toml>
Prints the publish arguments, one per line (--dependency, then <project>:required).
"""
import os
from pathlib import Path
import sys
import tomllib
import zipfile

MOD_ID = "dynamicatmosphere"
PLATFORM = {"neoforge", "minecraft"}
# Fixed Modrinth project IDs, plus the environment variable holding one not yet fixed here.
PROJECTS = {
    "flowing_fluids": "s1I3BT95",
}
PROJECT_VARIABLES = {
    # Layered Blocks is not on Modrinth yet. Once it is, set this repository variable to its
    # Modrinth project ID (or add it to PROJECTS).
    "layeredslopes": "LAYERED_BLOCKS_MODRINTH_PROJECT_ID",
}


def mods_toml(path):
    path = Path(path)
    if path.suffix == ".jar":
        with zipfile.ZipFile(path) as jar:
            return jar.read("META-INF/neoforge.mods.toml").decode()
    return path.read_text()


def required_mods(text):
    entries = tomllib.loads(text).get("dependencies", {}).get(MOD_ID, [])
    return [entry["modId"] for entry in entries
            if entry.get("type", "").lower() == "required" and entry["modId"] not in PLATFORM]


def dependency_args(text, environ):
    args, missing = [], []
    for mod in required_mods(text):
        project = PROJECTS.get(mod) or environ.get(PROJECT_VARIABLES.get(mod, ""), "").strip()
        if not project:
            hint = f" (set {PROJECT_VARIABLES[mod]})" if mod in PROJECT_VARIABLES else ""
            missing.append(mod + hint)
            continue
        args += ["--dependency", f"{project}:required"]
    if missing:
        raise SystemExit(
            "Refusing to publish to Modrinth: required dependencies with no Modrinth project: "
            + ", ".join(missing))
    return args


if __name__ == "__main__":
    print("\n".join(dependency_args(mods_toml(sys.argv[1]), os.environ)))
