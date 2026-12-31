"""CI-only isolated boot checks for the required Layered Blocks dependency.

Installs a clean NeoForge 21.1.250 dedicated server with only the built Dynamic Atmosphere jar
and its required mods, then:

1. Boots with Flowing Fluids and Layered Blocks (mod ID ``layeredslopes``) and checks that the
   exact layered-dirt states Dust deposits exist, floor and ceiling anchored.
   That boot also confirms the shipped jar has none of the test commands, and that its supported
   operator commands still answer.
2. Adds the test-only Dust fixture mod and a test datapack that only makes the shipped vapor_moss,
   smoke_cracks and Dust rules check every two seconds and always succeed (other rules that would use up
   Vapor, Smoke or Dust are off). The real rule pass must then convert every pair, each Layered
   Blocks layer at all 16 heights on the floor and under the ceiling, keep its other properties and
   use up exactly the rule's cost. Dry grass must end as coarse dirt for two costs, and grass, dirt
   and coarse dirt must turn to mud instead where vapor or water makes the place wet. Dust must also
   lay one dirt layer on a firm floor, under a firm ceiling, on each of four walls, and on stacks of one to
   three layers there.
   Cells with no material, too little of it, no open face, an already converted block, a full stack,
   a plant, a partial block or water as the only support, or a block that refuses the change must
   stay as they are, all 64 blocks of them, and keep all their material and vapor.
   Before the restart it also makes tall flowers spread, grow from grass and turn into grass, some of them
   refused or rewritten at once: a plant must change completely for its exact cost, or not at all for none.
   What another block took for good has to stay paid for.
   Restarts and requires the same blocks and amounts again. This runs in a world of its own.
   Then, in another world of its own, the shipped layer rules for Glowstone and Slime, and the fixture's
   for a layered block only it knows, must trade one layer for exactly its gas and back, on floors,
   under ceilings and on walls, which come last. Nothing may move where there is no room, support or gas, or a block refuses the
   change, and pigs that share a cell must pay for Glowing from what the layer gave. Restarts again.
   In a third world the Nether generates its own glowstone under every shipped rule that names glowstone.
   Its layers and all Glow Gas must keep adding up to what was generated, also after a restart.
3. Turns on a test-only server config (deposit chance 1, no Dust dissipation, short simulation
   and gameplay intervals), boots again, makes one sealed
   Dust cell overfull through the public Dust producer boundary, and lets the real simulation
   deposit: exactly one floor dirt layer, Dust debited by exactly the deposit cost, and no gravel.
   A second overfull cell offers only a floor and walls of partial blocks under a roof: no layer, all Dust kept. The
   data-driven Dust rules are off here, so only the older overfull deposit is measured.
4. In one more world, drops condensed water and lava down closed one-block shafts beside the real
   Flowing Fluids, 1 to 8 levels at a time: onto blocks, into every pool of 1 to 8 levels, onto a
   waterlogged slab, where only part or nothing fits, and two at once for one place. What was placed,
   what went back into the air and what is still in a drop must add up exactly. A drop with nowhere to
   go keeps everything, also when the air has room for one unit only, until it gets room. No drop forms
   over the limit or in an unloaded chunk. At the edge of the loaded chunks one waits whole and loads
   nothing. The Nether's lava rain keeps its fog and its turn when no drop can form. Eight more drops
   are in the air when the server stops, and land exactly after the restart.
5. With the same fixture, in a world of its own, lets a real survival player throw Flowing Fluids buckets
   into sealed shafts: every amount from 1 to 8 of water and lava onto nothing and onto 6 levels, in
   creative, from a dispenser, on land that only the player or only someone else may build on, where
   there is no room for liquid, or for gas either until later, out of a wall, with the new drop
   refused, and up to the limit per dimension.
   Each bucket must be emptied once or kept, a listener to block placing must be asked about the real
   liquid and thrower, and every level must land or come back as gas, exactly. More throws are saved
   in the air by a restart and must end the same way, asked for the player who is away by then.
   One flies toward a chunk that does not run: it waits whole before it and loads nothing.
   The fixture is removed again afterwards.
6. Boots with the test-only QA fixture mod, which holds the demo, wind-injection and probe
   commands, and checks that its test crosswind really pushes a dropped item through the mod's own
   wind step. The fixture is removed again afterwards.
7. Restarts twice more with only the shipped jar and requires the edited server settings to
   survive each restart: no config reset, no backup, no per-world override created.
8. Removes Layered Blocks, boots again, and requires NeoForge to refuse to start with a
   missing-dependency error that names ``layeredslopes``.

Usage: python3 scripts/boot-layered-blocks.py <dynamicatmosphere jar> --dust-fixture <fixture jar>
       --qa-fixture <fixture jar>
"""
import contextlib
import hashlib
import json
import os
from pathlib import Path
import queue
import re
import shutil
import signal
import subprocess
import sys
import tempfile
import threading
import time
import urllib.request
import zipfile

NEOFORGE_INSTALLER = (
    "https://maven.neoforged.net/releases/net/neoforged/neoforge/21.1.250/neoforge-21.1.250-installer.jar"
)
FLOWING_FLUIDS_URL = (
    "https://cdn.modrinth.com/data/s1I3BT95/versions/k37oVEnG/flowing_fluids-1.0.6-1.21-neoforge.jar"
)
FLOWING_FLUIDS_SHA512 = (
    "c903f5a9d67e860ef641869e54fe6d6a6ee0ae5285e754ac465160e63b15512453d374ead3d288fa9bb67c9050a6d6b8f2db7c1b7bc06e398a9a3969e9409c29"
)
READY = re.compile(r'Done \(.*For help, type "help"')
FORMATTING = re.compile("\u00a7.")
MISSING_LAYERED_BLOCKS = re.compile(
    r"requires.*\blayeredslopes\b|\blayeredslopes\b.*(not installed|missing)|missing.*\blayeredslopes\b",
    re.IGNORECASE,
)
# The states Dust writes. A flat world's surface is grass at Y=-61, so -60 is the floor spot
# and -55 hangs under the block placed at -54.
STATE_CHECKS = [
    ("setblock 0 -60 0 dynamicterrain:layered_dirt[layers=1,anchor=floor]", "Changed the block at 0, -60, 0"),
    ("setblock 0 -60 0 dynamicterrain:layered_dirt[layers=2,anchor=floor]", "Changed the block at 0, -60, 0"),
    ("setblock 0 -54 0 minecraft:stone", "Changed the block at 0, -54, 0"),
    ("setblock 0 -55 0 dynamicterrain:layered_dirt[layers=1,anchor=ceiling]", "Changed the block at 0, -55, 0"),
]


# One Dust cell (4x4x4, origin 8,-60,8) sealed in bedrock, so no Dust can leave it and pressure
# cannot break its walls. Its floor is the bedrock at Y=-61.
CELL = (8, -60, 8)
SEAL = "fill 4 -64 4 15 -53 15 minecraft:bedrock"
HOLLOW = "fill 8 -60 8 11 -57 11 minecraft:air"
# Another one above it: a floor of portal frames, which are too low to hold a layer, one open block, then
# a full roof. A layer hung there would drop onto the frames at the next block update, so nothing may be
# laid. Every block is unbreakable, because the pressure of an overfull cell breaks weak ones open.
LOW_FLOOR_CELL = (8, -48, 8)
LOW_FLOOR_CELL_FILLS = [
    "fill 4 -52 4 15 -41 15 minecraft:bedrock",
    "fill 7 -46 7 12 -46 12 minecraft:end_portal_frame",
    "fill 8 -46 8 11 -46 11 minecraft:air",
    "fill 8 -47 8 11 -47 11 minecraft:end_portal_frame",
]
CONFIG_OVERRIDES = {
    "runtime": {"simulationIntervalTicks": "20", "gameplayIntervalTicks": "20"},
    "dust": {"gravelChance": "1.0", "dissipationChance": "0.0"},
}
NO_SUCH_COMMAND = r"Unknown or incomplete command|Incorrect argument for command"
# Test tools that must not be in the shipped jar. They live in the two fixture mods.
TEST_ONLY_COMMANDS = [
    f"dynamicatmosphere dust status {CELL[0]} {CELL[1]} {CELL[2]}",
    "dynamicatmosphere demo",
    "dynamicatmosphere wind probe",
    "dynamicatmosphere wind crosswind 1 0",
    "dynamicatmosphere wind entities crosswind 1 0",
    "qafixture demo",
    "dustfixture status 0 0 0",
]
# Supported operator commands of the shipped jar. The last one only prints its warning.
SUPPORTED_COMMANDS = [
    ("dynamicatmosphere status", r"playerWindUpdates="),
    ("dynamicatmosphere smoke status", r"[Ss]moke"),
    ("dynamicatmosphere delete-material-data", r"delete-material-data confirm"),
]
ENTITY_MEASURE = re.compile(
    r"minecraft:item #\d+ \[loose\]: moved \((-?[\d.]+), -?[\d.]+, (-?[\d.]+)\).*pushed (\d+) ticks")
DUST_STATUS = re.compile(r"Dust cell at .*(?:amount=(\d+), capacity=(\d+)|is not loaded)")
FILLED = re.compile(r"Successfully filled (\d+) block|No blocks were filled")

WEATHERING_AREA = "forceload add 60 60 144 144"
DUST_RULES = ("dust_covers_grass", "dust_mud", "dust_smooths_stone", "dust_settles")
WEATHERING_RULES = ("vapor_moss", "smoke_cracks", *DUST_RULES)
SNOW_RULES = ("frost_hollow_snow", "snow_haze_coating", "void_rime",
              "avalanche_accumulation", "ice_crystal_accumulation")
SNOW_SOURCE = "snow_removed_snow_haze"
SNOW_CASES = 21
SNOW_ANSWER = r"Snow (fixture not ready|check: .*|check failed: .*)"
# Neither may thin out by itself while its exact cost is measured.
WEATHERING_CONFIG = {"smoke": {"dissipationChance": "0.0"}, "dust": {"dissipationChance": "0.0"}}
# Vapor and Smoke: 13 vanilla pairs in one state each, and 7 layered pairs at 16 heights with 2 anchors.
# Dust in dry places: 10 vanilla blocks and 3 layered ones. In vapor: 3 and 3. Just short of wet: grass
# and dirt go the dry way. Beside water: all 6 once more.
WEATHERING_CONVERTED = (13 + 7 * 32) + (10 + 3 * 32) + (3 + 3 * 32) + 2 + 6
# One layer on a bare floor and ceiling, on stacks of one to three on both, and on a top slab. Then one on
# each of four walls, and on stacks of one to three on walls.
WEATHERING_SETTLED = 2 + 2 * 3 + 1 + 4 + 3
# For each of the 20 pairs: already converted, no material, too thin, less than one cost, no open face.
# Dust: the last four for each of its 19 pairs, 2 kinds of mud, 11 other blocks it is done with, and
# coarse dirt just short of wet. Then 18 places, and 4 on walls, where no layer may settle or grow.
WEATHERING_UNCHANGED = 20 * 5 + 19 * 4 + 2 + 11 + 1 + 18 + 4
WEATHERING_REFUSED = 3
WEATHERING_REPORT = re.compile(
    r"Weathering check: converted=(\d+), settled=(\d+), unchanged=(\d+), refused=(\d+) after (\d+) attempts, "
    r"problems=(\d+)")
WEATHERING_ANSWER = r"Weathering (check: .*|cells .*|\w+ failed: .*)"

DROPS_AREAS = ("forceload add 60 60 144 144", "forceload add 960 960",
               "execute in minecraft:the_nether run forceload add 0 0 48 48")
# Nothing but the test's own showers, and nothing that spreads or dries up liquid by chance.
DROPS_CONFIG = {"netherFog": {"lavaRain": "false", "maxCondensationChance": "0.0"}}
DROPS_RULES = ("gamerule randomTickSpeed 0", "gamerule doMobSpawning false")
# For water and for lava: 4 loads sent just before the server stops, and 2 with nowhere to go.
DROPS_HANGING, DROPS_WAITING = 2 * 4, 2 * 2
DROPS_ANSWER = r"Drop (step .*|shafts are not ready)"
DROPS_REPORT = re.compile(r"Drop step \S+: moved=(\d+), loaded=(\d+), problems=(\d+)")

# The shafts, and the running chunk beside one that does not run (BucketFixture.EDGE).
BUCKET_AREAS = ("forceload add 60 60 127 127", "forceload add 1280 1280")
# No natural gas in the shafts and none leaving them, the price of lava rain that is on (the drops check
# turned it off), a short wait before a drop with no room gives up, and a limit that the test reaches
# (BucketFixture.LIMIT).
BUCKET_CONFIG = {
    "vapor": {"producerChance": "0.0", "maxCondensationChance": "0.0"},
    "netherFog": {"lavaRain": "true", "lavaRainChance": "0.0"},
    "fallingLiquid": {"timeoutTicks": "40"},
    "bucketThrow": {"maxPerDimension": "64"},
}
# Of 57 shafts, 4 never start a throw, 6 are thrown into right before the restart and 2 stay closed until after
# it. One more drop waits at the edge of the running chunks until then. 14 + 11 levels of water and 5 + 2 of lava
# come back as gas; a level of lava is worth 4/3 Nether Fog.
BUCKET_FIRST = "landed=39, returned=6, kept=12, vapor=14, fog=6, loaded=0, waiting=2, problems=0"
BUCKET_LAST = "landed=43, returned=10, kept=4, vapor=25, fog=9, loaded=9, waiting=0, problems=0"
BUCKET_ANSWER = r"Bucket (check: .*|throws made: .*|shafts are not ready|\w+ failed: .*)"


LAYERS_AREA = "forceload add 144 48 256 256"
# The shipped rules that trade a layer for gas, and gas for a layer or for Glowing.
LAYER_RULES = ("glowstone_emits_layers", "slime_emits_layers", "glow_settles", "slime_settles")
GLOW_RULES = ("glow_outline", "glowstone_gas_outline")
# Nothing else may add or use the gases whose exact amounts are measured. Smoke's chance is also Slime's.
LAYERS_CONFIG = {"runtime": {"gameplayIntervalTicks": "800"}, "smoke": {"dissipationChance": "0.0"},
                 "slime": {"undergroundEmission": "0"}, "slimePrecipitation": {"rainChance": "0.0"}}
LAYERS_REPORT = re.compile(r"Layer check: right=(\d+) after (\d+) attempts, problems=(\d+)")
LAYERS_ANSWER = r"Layer (check: .*|cells .*)"
# Drops the item cells pay for: 1 + 4 + 3 + 3 + 1 + 1. A player takes one, and a hopper another.
ITEMS_DROPPED = 13
ITEMS_REPORT = re.compile(r"Item check: dropped=(\d+) vanished=(\d+) taken=(\d+) stored=(\d+) loaded=(\d+) problems=(\d+)")
ITEMS_STATE = re.compile(r"Item state: chunks=(\d+) lying=(\d+) unloaded=(\d+) growing=(\d+)")
ITEMS_GROWING = 10  # layer cells that hold enough Exhaust to grow plants while their chunks unload
ITEMS_ANSWER = r"Item (check: .*|cells .*|state: .*)"

# Twelve by twelve chunks of newly generated Nether, and the ones around them that load too.
NATURAL_AREA = "execute in minecraft:the_nether run forceload add 1600 1600 1791 1791"
NATURAL_CHUNKS = 16 * 16  # these, and the two rows around them
NATURAL_LEAST = 200 * 16 * 64  # gas in 200 glowstone blocks
# The fixture needs enough naturally generated glowstone in this exact region.
# Seed 123456789 produced 1322 blocks on the actual parent and candidate jars.
# Random seeds can produce fewer than 200 even when every unit is conserved.
NATURAL_SEED = 123456789
NATURAL_REPORT = re.compile(r"Natural glowstone: chunks=(\d+), waiting=(\d+), generated=(\d+), gas=(\d+), now=(\d+), free=(\d+), beyond=(\d+)")
NATURAL_ANSWER = r"Natural glowstone(: .*| failed: .*)"


def shipped_rules(jar):
    """Every atmosphere rule in the jar as (file name, family, rule name, content)."""
    with zipfile.ZipFile(jar) as archive:
        for name in archive.namelist():
            match = re.fullmatch(r"data/dynamicatmosphere/atmosphere/(\w+)/(\w+)\.json", name)
            if match:
                yield name, *match.groups(), json.loads(archive.read(name))


def weathering_pack(jar):
    """The test datapack: the jar's own six rules made quick, and everything else that uses up their materials off."""
    files = {}
    materials = ("dynamicatmosphere:vapor", "dynamicatmosphere:smoke", "dynamicatmosphere:dust")
    for name, family, rule, content in shipped_rules(jar):
        if family == "atmosphere_to_block" and rule in WEATHERING_RULES:
            files[name] = {**content, "chance_per_check": 1, "check_interval_ticks": 40}
        elif family == "atmosphere_to_block" and rule in SNOW_RULES or family == "block_to_atmosphere" and rule == SNOW_SOURCE:
            # Run the loaded snow rule explicitly in the existing boot fixture. Keep its
            # authored interval, price and conditions; make the chance deterministic.
            files[name] = {**content, "chance_per_check": 1}
        elif family.endswith("_to_atmosphere") or (
                family.startswith("atmosphere_to_") and content.get("material") in materials):
            files[name] = {"enabled": False}
    missing = [rule for rule in (*WEATHERING_RULES, *SNOW_RULES, SNOW_SOURCE)
               if not any(name.endswith(f"/{rule}.json") for name in files)]
    if missing:
        raise RuntimeError(f"The jar has no {missing} rule")
    return files


def overfull_pack(jar):
    """The test datapack that leaves the older overfull deposit as the only way Dust changes blocks, with no natural Dust."""
    return {name: {"enabled": False} for name, family, _, content in shipped_rules(jar)
            if family.endswith("_to_atmosphere")
            or family == "atmosphere_to_block" and content.get("material") == "dynamicatmosphere:dust"}


def layers_pack(jar):
    """The test datapack: the shipped layer rules made quick, Glowing as shipped, and every other rule off."""
    files = {}
    for name, family, rule, content in shipped_rules(jar):
        if rule in LAYER_RULES:
            files[name] = {**content, "chance_per_check": 1, "check_interval_ticks": 40}
        elif rule not in GLOW_RULES and (family.endswith("_to_atmosphere") or family.startswith("atmosphere_to_")):
            files[name] = {"enabled": False}
    missing = [rule for rule in LAYER_RULES if not any(name.endswith(f"/{rule}.json") for name in files)]
    if missing:
        raise RuntimeError(f"The jar has no {missing} rule")
    return files


def natural_pack(jar):
    """The test datapack: every shipped rule for glowstone and for either glowing gas, its paid source made quick, and the rest off.

    Glowing is off too: it uses the gas up, and here every unit has to be found again.
    """
    files = {}
    for name, family, rule, content in shipped_rules(jar):
        if not family.endswith("_to_atmosphere") and not family.startswith("atmosphere_to_"):
            continue
        if "glow" not in json.dumps(content) or family == "atmosphere_to_effect_entity":
            files[name] = {"enabled": False}
        elif content.get("takes_layer"):
            files[name] = {**content, "chance_per_check": 1, "check_interval_ticks": 40}
    return files


def drops_pack(jar):
    """The test datapack without a single source or use of gas, so only the drops can change an amount."""
    return {name: {"enabled": False} for name, family, _, _ in shipped_rules(jar)
            if family.endswith("_to_atmosphere") or family.startswith("atmosphere_to_")}


@contextlib.contextmanager
def own_world(root, files):
    """A world of its own, made with the test datapack in place, so nothing natural gets into the test cells."""
    world, other = root / "world", root / "other-world"
    world.rename(other)
    install_pack(root, files)
    yield
    shutil.rmtree(world)
    other.rename(world)


def set_level_seed(path, value):
    """Change just the level-seed property; None removes it. Return the previous value."""
    lines = path.read_text().splitlines()
    found = [index for index, line in enumerate(lines) if line.startswith("level-seed=")]
    if len(found) > 1:
        raise RuntimeError("Multiple level-seed properties in disposable test server")
    old = lines[found[0]].split("=", 1)[1] if found else None
    if found:
        if value is None:
            lines.pop(found[0])
        else:
            lines[found[0]] = f"level-seed={value}"
    elif value is not None:
        lines.append(f"level-seed={value}")
    path.write_text("\n".join(lines) + "\n")
    return old


@contextlib.contextmanager
def natural_world_seed(root):
    """Use the known qualifying seed for the disposable natural world only, including its restart."""
    path = root / "server.properties"
    previous = set_level_seed(path, NATURAL_SEED)
    try:
        yield
    finally:
        set_level_seed(path, previous)


def install_pack(root, files):
    pack = root / "world" / "datapacks" / "boot-check"
    for name, content in files.items():
        path = pack / name
        path.parent.mkdir(parents=True, exist_ok=True)
        path.write_text(json.dumps(content))
    (pack / "pack.mcmeta").write_text(json.dumps({"pack": {"pack_format": 48, "description": "Test only"}}))


def deposit_cost(amount):
    """Mirrors AtmosphereCondensation.consumedAmount: a quarter of the current Dust, at least 1."""
    return max(1, amount // 4)


def overfull_target(capacity):
    """An amount above capacity that one deposit brings back to capacity or below."""
    target = capacity + max(1, capacity // 5)
    if target - deposit_cost(target) > capacity:
        raise RuntimeError(f"no single-deposit target for capacity {capacity}")
    return target


def apply_config_overrides(path, overrides):
    lines = path.read_text().splitlines()
    section = None
    pending = {name: set(keys) for name, keys in overrides.items()}
    for index, line in enumerate(lines):
        header = re.match(r"\s*\[([^\]]+)\]\s*$", line)
        if header:
            section = header.group(1).strip().split(".")[-1]
            continue
        entry = re.match(r"(\s*)([A-Za-z0-9_]+)\s*=", line)
        if entry and section in overrides and entry.group(2) in overrides[section]:
            lines[index] = f"{entry.group(1)}{entry.group(2)} = {overrides[section][entry.group(2)]}"
            pending[section].discard(entry.group(2))
    missing = [f"{name}.{key}" for name, keys in pending.items() for key in keys]
    if missing:
        raise RuntimeError(f"server config is missing {missing}")
    path.write_text("\n".join(lines) + "\n")


def config_value(path, section, key):
    """The raw value of section.key in a NeoForge TOML config, or None when it is absent."""
    current = None
    for line in path.read_text().splitlines():
        header = re.match(r"\s*\[([^\]]+)\]\s*$", line)
        if header:
            current = header.group(1).strip().split(".")[-1]
            continue
        entry = re.match(r"\s*([A-Za-z0-9_]+)\s*=\s*(.*?)\s*$", line)
        if entry and current == section and entry.group(1) == key:
            return entry.group(2)
    return None


def override_server_config(root, overrides):
    """Applies overrides to the server config NeoForge will load, in the global config/ file.

    A per-world serverconfig/ copy, if any, is removed so NeoForge loads the global file.
    """
    name = "dynamicatmosphere-server.toml"
    candidates = [root / "world" / "serverconfig" / name, root / "config" / name]
    present = [path for path in candidates if path.exists()]
    full = [path for path in present if "gravelChance" in path.read_text()]
    if not full:
        for path in present:
            print(f"--- {path.relative_to(root)}\n{path.read_text()}", flush=True)
        raise RuntimeError("No server config file holds the Dust settings")
    try:
        apply_config_overrides(full[0], overrides)
    except RuntimeError:
        print(f"--- {full[0].relative_to(root)}\n{full[0].read_text()}", flush=True)
        raise
    text = full[0].read_text()
    global_file = candidates[1]
    global_file.parent.mkdir(parents=True, exist_ok=True)
    global_file.write_text(text)
    print(f"Applied test-only config overrides to {global_file.relative_to(root)}", flush=True)
    if candidates[0].exists():
        candidates[0].unlink()
        print(f"Removed the per-world override {candidates[0].relative_to(root)}", flush=True)


def pin(repo_root, mod):
    properties = {}
    for line in (repo_root / "gradle.properties").read_text().splitlines():
        if "=" in line and not line.lstrip().startswith("#"):
            key, value = line.split("=", 1)
            properties[key.strip()] = value.strip()
    return properties[f"{mod}_version"], properties[f"{mod}_sha512"]


def layered_blocks_pin(repo_root):
    return pin(repo_root, "layeredslopes")


def download(url, sha512):
    data = urllib.request.urlopen(url, timeout=120).read()
    actual = hashlib.sha512(data).hexdigest()
    if actual != sha512:
        raise RuntimeError(f"sha512 mismatch for {url}: {actual}")
    return data


class Server:
    def __init__(self, root):
        self.process = subprocess.Popen(
            ["bash", "run.sh", "nogui"], cwd=root, stdin=subprocess.PIPE,
            stdout=subprocess.PIPE, stderr=subprocess.STDOUT, text=True, start_new_session=True,
        )
        self.lines = queue.Queue()
        self.log = []
        threading.Thread(target=self._read, daemon=True).start()

    def _read(self):
        for line in self.process.stdout:
            print(line, end="", flush=True)
            clean = FORMATTING.sub("", line)
            self.log.append(clean)
            self.lines.put(clean)
        self.lines.put(None)

    def next_line(self, deadline):
        return self.lines.get(timeout=max(0.01, deadline - time.monotonic()))

    def send(self, command):
        self.process.stdin.write(command + "\n")
        self.process.stdin.flush()

    def run(self, command, pattern, timeout=30):
        """Sends a console command and returns the first later output line matching pattern."""
        self.send(command)
        deadline = time.monotonic() + timeout
        while True:
            line = self.next_line(deadline)
            if line is None:
                raise RuntimeError(f"Server exited while running: {command}")
            match = re.search(pattern, line)
            if match:
                return match

    def wait_ready(self, what):
        deadline = time.monotonic() + 240
        while True:
            line = self.next_line(deadline)
            if line is None:
                raise RuntimeError(f"Server exited before reaching ready {what}")
            if READY.search(line):
                return

    def shutdown(self):
        self.send("stop")
        if self.process.wait(timeout=60) != 0:
            raise RuntimeError("Server did not shut down cleanly")

    def stop(self):
        if self.process.poll() is None:
            os.killpg(self.process.pid, signal.SIGTERM)
            try:
                self.process.wait(timeout=10)
            except subprocess.TimeoutExpired:
                os.killpg(self.process.pid, signal.SIGKILL)
                self.process.wait()


def boot_with_layered_blocks(root):
    server = Server(root)
    try:
        deadline = time.monotonic() + 240
        while True:
            line = server.next_line(deadline)
            if line is None:
                raise RuntimeError("Server exited before reaching ready with Layered Blocks installed")
            if READY.search(line):
                break
        server.send("forceload add 0 0")
        for command, expected in STATE_CHECKS:
            server.send(command)
            deadline = time.monotonic() + 30
            while True:
                line = server.next_line(deadline)
                if line is None:
                    raise RuntimeError(f"Server exited while running: {command}")
                if expected in line:
                    print(f"Verified: {command}", flush=True)
                    break
        for command in TEST_ONLY_COMMANDS:
            server.run(command, NO_SUCH_COMMAND)
            print(f"Verified: the shipped jar has no '{command}'", flush=True)
        for command, expected in SUPPORTED_COMMANDS:
            server.run(command, expected)
            print(f"Verified: '{command}' still works", flush=True)
        server.send("stop")
        if server.process.wait(timeout=60) != 0:
            raise RuntimeError("Server did not shut down cleanly")
    except queue.Empty:
        raise RuntimeError("Timed out during the boot with Layered Blocks installed") from None
    finally:
        server.stop()
    print("Booted with Layered Blocks and confirmed the layered-dirt states Dust writes", flush=True)


def fixture(server, command, pattern):
    """Runs one fixture command, waiting for the test chunks to be simulated first."""
    deadline = time.monotonic() + 120
    while True:
        answer = server.run(f"dustfixture {command}", pattern).group(0)
        if "failed" in answer:
            raise RuntimeError(answer)
        if "not ready" not in answer:
            return answer
        if time.monotonic() > deadline:
            raise RuntimeError(f"The chunks for '{command}' were not simulated within 120 seconds")
        time.sleep(1)


def weathering(server, action):
    return fixture(server, f"weathering {action}", WEATHERING_ANSWER)


def weathering_counts(server):
    return tuple(int(value) for value in WEATHERING_REPORT.search(weathering(server, "check")).groups())


def require_weathered(counts, least_attempts):
    *cells, attempts, problems = counts
    if problems or cells != [WEATHERING_CONVERTED, WEATHERING_SETTLED, WEATHERING_UNCHANGED, WEATHERING_REFUSED]:
        raise RuntimeError(f"Weathering check failed: {counts}")
    if attempts < least_attempts:
        raise RuntimeError(f"Only {attempts} block changes were refused, expected at least {least_attempts}")


def check_flowers(server):
    """Tall flowers and essence change together, or not at all, also when a block refuses or is rewritten."""
    answer = server.run("flowerfixture", r"Flower check: .*").group(0)
    if answer != "Flower check: 13 cases, no problems":
        raise RuntimeError(answer)
    print(answer, flush=True)


# The wool check also changes a block at the same place of the End, where no land is loaded by itself.
WOOL_IN_THE_END = "execute in minecraft:the_end run forceload {} 100 100"


def check_wool(server, action, cases):
    """Recolored wool and sheep remember their color over the restart, and vapor is paid once per link back."""
    answer = server.run(f"woolfixture {action}", r"Wool check: .*").group(0)
    if answer != f"Wool check: {cases} cases, no problems":
        raise RuntimeError(answer)
    print(f"{answer} ({action})", flush=True)


def check_snow(server):
    answer = fixture(server, "snow", SNOW_ANSWER)
    if answer != f"Snow check: {SNOW_CASES} cases, no problems":
        raise RuntimeError(answer)
    print(answer, flush=True)


def boot_weathers_blocks(root):
    """Real conversions by the shipped rules with Layered Blocks installed, then the same world again."""
    override_server_config(root, WEATHERING_CONFIG)
    for restarted in (False, True):
        server = Server(root)
        try:
            server.wait_ready("for the weathering check")
            if not restarted:
                server.send(WEATHERING_AREA)
                server.send(WOOL_IN_THE_END.format("add"))
                print(weathering(server, "place"), flush=True)
                deadline = time.monotonic() + 90
                while (counts := weathering_counts(server))[-1] and time.monotonic() < deadline:
                    time.sleep(2)
                require_weathered(counts, 0)
            else:
                # The first look after loading: nothing may be lost, converted twice or paid for again.
                require_weathered(weathering_counts(server), 0)
            time.sleep(15)  # about seven more checks of every cell
            counts = weathering_counts(server)
            require_weathered(counts, WEATHERING_REFUSED * 5)
            if not restarted:
                check_flowers(server)
                check_snow(server)
                check_wool(server, "recolor", 15)
                server.send(WOOL_IN_THE_END.format("remove"))
            else:
                check_wool(server, "restore", 5)
            server.shutdown()
        except queue.Empty:
            raise RuntimeError("Timed out during the weathering check") from None
        finally:
            server.stop()
        print(f"Weathering {'after a restart' if restarted else 'conversions'}: {counts[0]} blocks converted and "
              f"{counts[1]} dirt layers laid for exactly their cost, {counts[2]} controls and {counts[3]} refused "
              f"blocks kept all their material ({counts[4]} changes refused)", flush=True)


def boot_trades_layers(root):
    """Layers for gas, and gas for layers or Glowing, by the shipped rules, then the same world again."""
    override_server_config(root, LAYERS_CONFIG)
    placed = 0

    def report(server):
        return tuple(int(value) for value in LAYERS_REPORT.search(fixture(server, "layers check", LAYERS_ANSWER)).groups())

    def require(counts, least_attempts):
        right, attempts, problems = counts
        if problems or right != placed:
            raise RuntimeError(f"Layer check failed: {counts} of {placed}")
        if attempts < least_attempts:
            raise RuntimeError(f"Only {attempts} layer changes were refused, expected at least {least_attempts}")

    for restarted in (False, True):
        server = Server(root)
        try:
            server.wait_ready("for the layer check")
            if not restarted:
                server.send("gamerule doMobSpawning false")
                server.send(LAYERS_AREA)
                placed = int(re.search(r"placed: (\d+)", fixture(server, "layers place", LAYERS_ANSWER)).group(1))
                deadline = time.monotonic() + 150
                while (counts := report(server))[-1] and time.monotonic() < deadline:
                    time.sleep(2)
                require(counts, 0)
            else:
                # The first look after loading: nothing may be lost, traded twice or paid for again.
                require(report(server), 0)
            time.sleep(15)  # about seven more checks of every cell
            counts = report(server)
            require(counts, 5)
            server.shutdown()
        except queue.Empty:
            raise RuntimeError("Timed out during the layer check") from None
        finally:
            server.stop()
        print(f"Layers {'after a restart' if restarted else 'traded'}: all {counts[0]} cells hold exactly the layers and gas "
              f"their rules' prices leave them ({counts[1]} changes refused)", flush=True)


def items(server, step):
    pattern = ITEMS_STATE if step == "state" else ITEMS_REPORT
    return tuple(int(value) for value in pattern.search(fixture(server, f"items {step}", ITEMS_ANSWER)).groups())


def items_until(server, step, done, seconds, what):
    deadline = time.monotonic() + seconds
    while not done(counts := items(server, step)):
        if time.monotonic() > deadline:
            raise RuntimeError(f"{what}: {counts}")
        time.sleep(0.5)
    return counts


def place_items(server):
    server.send("gamerule doMobSpawning false")
    server.send(LAYERS_AREA)
    fixture(server, "items place", ITEMS_ANSWER)


def boot_drops_no_items(root):
    """Without Dynamic Despawn an item would stay, so nothing is dropped and nothing is spent."""
    override_server_config(root, LAYERS_CONFIG)
    server = Server(root)
    try:
        server.wait_ready("without Dynamic Despawn")
        place_items(server)
        time.sleep(15)  # about seven checks of every cell
        counts = items(server, "untouched")
        if any(counts):
            raise RuntimeError(f"Items without Dynamic Despawn: {counts}")
        if not any("need the mod Dynamic Despawn" in line for line in server.log):
            raise RuntimeError("Nothing in the log says why item rules do nothing")
        print("Items without Dynamic Despawn: nothing dropped, no gas spent", flush=True)
        server.shutdown()
    except queue.Empty:
        raise RuntimeError("Timed out during the check without Dynamic Despawn") from None
    finally:
        server.stop()


def boot_drops_items(root):
    """Short-lived items: paid for, never merged or placed, gone at the exact tick, also when unloaded or saved halfway."""
    # Plant growth comes round often, so the gas of the layer cells has its turn while its chunks unload.
    override_server_config(root, {**LAYERS_CONFIG, "runtime": {"gameplayIntervalTicks": "20"}})

    def finished(server, what):
        return items_until(server, "check", lambda counts: not counts[-1], 90, f"Item check failed {what}")

    for restarted in (False, True):
        server = Server(root)
        try:
            server.wait_ready("for the item check")
            if not restarted:
                place_items(server)
                counts = finished(server, "in loaded chunks")
                if counts != (ITEMS_DROPPED, ITEMS_DROPPED - 2, 1, 1, 0, 0):
                    raise RuntimeError(f"Item check failed: {counts}")
                print(f"Items: {counts[0]} drops paid for, {counts[1]} gone at the exact tick, 1 picked up, 1 in a hopper, "
                      "a refused one free, no block placed but the ordinary gold one", flush=True)

                fixture(server, "items place", ITEMS_ANSWER)
                full = items_until(server, "state", lambda counts: counts[1] >= 5 and counts[3] >= ITEMS_GROWING, 30,
                                   "No items to unload, or no gas that can grow plants")
                server.send(LAYERS_AREA.replace("add", "remove"))
                gone = items_until(server, "state", lambda counts: counts[:2] == (0, 0), 60, "The test chunks did not stay unloaded")
                time.sleep(12)  # longer than any of them had left
                if items(server, "state") != gone:
                    raise RuntimeError("Something loaded the test chunks")
                server.send(LAYERS_AREA)
                counts = finished(server, "after unloading")
                if counts[4] != gone[2] or gone[2] < 5:
                    raise RuntimeError(f"{gone[2]} items unloaded, then {counts}")
                print(f"Items after unloading: {counts[4]} came back, and all went at the exact tick; {full[3]} cells with gas "
                      "for plant growth loaded nothing again", flush=True)

                fixture(server, "items place", ITEMS_ANSWER)
                items_until(server, "state", lambda counts: counts[1] >= 5, 30, "No items to stop the server with")
            else:
                counts = finished(server, "after the restart")
                if not counts[4]:
                    raise RuntimeError(f"No items came back after the restart: {counts}")
                print(f"Items after a restart: {counts[4]} came back, and all went at the exact tick", flush=True)
            server.shutdown()
        except queue.Empty:
            raise RuntimeError("Timed out during the item check") from None
        finally:
            server.stop()


def natural_state(server):
    """Chunks, chunks still waiting for their first gas, the paid gas generated, in the air and in all, free gas and chunks beyond."""
    return tuple(int(value) for value in NATURAL_REPORT.search(fixture(server, "glowstone", NATURAL_ANSWER)).groups())


def require_natural(state, made):
    """
    All glowstone and its gas together is still exactly what was generated, however much free Glow Gas there is, and
    giving off gas at the edge of loaded land loaded nothing beyond it.
    """
    chunks, waiting, _, gas, now, free, beyond = state
    if chunks != NATURAL_CHUNKS or waiting or made < NATURAL_LEAST or gas < 64 or free < 1 or now != made or beyond:
        raise RuntimeError(f"Natural glowstone does not add up to {made}: chunks, waiting, generated, gas, now, free, beyond = {state}")


def boot_keeps_natural_glowstone(root):
    """New Nether glowstone gives off only gas it pays for, from its first moment and over a restart."""
    override_server_config(root, LAYERS_CONFIG)
    made = 0
    for restarted in (False, True):
        server = Server(root)
        try:
            server.wait_ready("for the natural glowstone check")
            if not restarted:
                server.send("gamerule doMobSpawning false")
                server.send(NATURAL_AREA)
            deadline = time.monotonic() + 180
            while time.monotonic() < deadline:
                state = natural_state(server)
                if state[0] == NATURAL_CHUNKS and not state[1] and state[3] >= 64 and state[5] and (not restarted or state[4] == made):
                    break
                time.sleep(2)
            made = made or state[2]
            for _ in range(5):
                require_natural(state, made)
                time.sleep(3)
                state = natural_state(server)
            require_natural(state, made)
            server.shutdown()
        except queue.Empty:
            raise RuntimeError("Timed out during the natural glowstone check") from None
        finally:
            server.stop()
        print(f"Natural glowstone{' after a restart' if restarted else ''}: {made // 1024} blocks generated in {state[0]} new "
              f"Nether chunks, {state[3]} of its gas in the air, all paid for in layers, beside {state[5]} free Glow Gas", flush=True)


def drops(server, step, patience=0, moved=0, loaded=None):
    """Runs one step of the drop shafts, looking again for up to patience seconds while drops still fall."""
    deadline = time.monotonic() + patience
    while True:
        counts = tuple(int(value) for value in DROPS_REPORT.search(fixture(server, f"drops {step}", DROPS_ANSWER)).groups())
        if not counts[2] or time.monotonic() > deadline:
            break
        time.sleep(3)
    require_drops(step, counts, moved, loaded)


def require_drops(step, counts, moved, loaded=None):
    if counts[2] or counts[0] != moved or loaded is not None and counts[1] != loaded:
        raise RuntimeError(f"Drop step {step} failed: moved, loaded, problems = {counts}")


def boot_lands_drops(root):
    """Exact amounts of condensed water and lava on their way down, landed, kept or given back, over a restart."""
    override_server_config(root, DROPS_CONFIG)
    for restarted in (False, True):
        server = Server(root)
        try:
            server.wait_ready("for the falling liquid check")
            if not restarted:
                for command in (*DROPS_RULES, *DROPS_AREAS):
                    server.send(command)
                drops(server, "place")
                drops(server, "edge")
                drops(server, "nether")
                drops(server, "landed", patience=90)
                drops(server, "nether-landed", patience=30)
                drops(server, "hang", moved=DROPS_HANGING)
            else:
                drops(server, "restarted", patience=60, loaded=DROPS_HANGING + DROPS_WAITING)
                drops(server, "release", moved=DROPS_WAITING)
                drops(server, "released", patience=60)
            server.shutdown()
        except queue.Empty:
            raise RuntimeError("Timed out during the falling liquid check") from None
        finally:
            server.stop()
    print("Every level and every unit of gas of the falling drops was accounted for: landed, given back, kept by a "
          "drop without room, waiting beside an unloaded chunk, and in the air over a restart", flush=True)


def bucket(server, action):
    """Runs one fixture command, waiting for the shafts' chunks to be simulated first."""
    deadline = time.monotonic() + 120
    while True:
        answer = server.run(f"dustfixture bucket {action}", BUCKET_ANSWER).group(0)
        if "failed" in answer:
            raise RuntimeError(answer)
        if "not ready" not in answer:
            return answer
        if time.monotonic() > deadline:
            raise RuntimeError("The bucket shafts' chunks were not simulated within 120 seconds")
        time.sleep(1)


def require_buckets(server, action, expected):
    """Waits until every throw has ended as expected, then looks once more: nothing may change afterwards."""
    deadline = time.monotonic() + 60
    while expected not in (answer := bucket(server, action)) and time.monotonic() < deadline:
        time.sleep(2)
    if expected in answer:
        time.sleep(5)
        answer = bucket(server, action)
    if expected not in answer:
        raise RuntimeError(f"{answer}, expected {expected}")
    return answer


def boot_throws_buckets(root):
    """Real throws of real buckets with Flowing Fluids installed, some of them in the air during a restart."""
    override_server_config(root, BUCKET_CONFIG)
    for restarted in (False, True):
        server = Server(root)
        try:
            server.wait_ready("for the bucket check")
            if not restarted:
                server.run("gamerule randomTickSpeed 0", r"randomTickSpeed is now set to")  # no evaporation or refill
                server.send("gamerule doMobSpawning false")  # a mob landing in a dark shaft leaves dust there
                for area in BUCKET_AREAS:
                    server.send(area)
                made = bucket(server, "place")
                if not made.endswith("problems=0"):
                    raise RuntimeError(made)
                answer = require_buckets(server, "check", BUCKET_FIRST)
                server.send("dustfixture bucket launch")
            else:
                answer = require_buckets(server, "finish", BUCKET_LAST)
            server.shutdown()
        except queue.Empty:
            raise RuntimeError("Timed out during the bucket check") from None
        finally:
            server.stop()
        if not restarted and not any("throws made: launch, problems=0" in line for line in server.log):
            raise RuntimeError("The last throws before the restart were not made")
        print(f"{'After a restart' if restarted else 'Before a restart'}: {answer}", flush=True)


def dust_status(server, cell=CELL):
    """The cell's amount and capacity, once its chunk is simulated."""
    deadline = time.monotonic() + 60
    while (match := server.run("dustfixture status {} {} {}".format(*cell), DUST_STATUS)).group(1) is None:
        if time.monotonic() > deadline:
            raise RuntimeError(f"The Dust cell at {cell} was not simulated within 60 seconds")
        time.sleep(1)
    return int(match.group(1)), int(match.group(2))


def block_test(server, block):
    x, y, z = CELL
    match = server.run(f"execute if block {x} {y} {z} {block}", r"Test (passed|failed)")
    return match.group(1) == "passed"


def overfill(server, cell):
    """Fills one sealed cell past its capacity through the public producer boundary, which adds exactly that amount."""
    start, capacity = dust_status(server, cell)
    if capacity <= 0:
        raise RuntimeError(f"The sealed Dust cell at {cell} has no capacity ({capacity})")
    target = overfull_target(capacity)
    server.run(f"dustfixture emit {cell[0]} {cell[1]} {cell[2]} {target - start}", r"Dust emitted")
    print(f"Dust before deposition at {cell}: amount={target}, capacity={capacity}", flush=True)
    return target


def boot_deposits_dirt_layer(root):
    """Real deposition: overfull Dust in a sealed cell, processed by the running simulation."""
    override_server_config(root, CONFIG_OVERRIDES)
    server = Server(root)
    x, y, z = CELL
    try:
        server.wait_ready("for the Dust deposition check")
        reset = [line.strip() for line in server.log if "configVersion mismatch" in line]
        if reset:
            raise RuntimeError("The mod reset the test-only server config, so its overrides were not applied: "
                               + reset[0])
        server.send("forceload add 0 0")
        for command in (SEAL, HOLLOW, *LOW_FLOOR_CELL_FILLS):
            if not server.run(command, FILLED).group(1):
                raise RuntimeError(f"Nothing changed for: {command}")
        low_floor = overfill(server, LOW_FLOOR_CELL)
        before = overfill(server, CELL)
        deadline = time.monotonic() + 90
        while not block_test(server, "dynamicterrain:layered_dirt"):
            if time.monotonic() > deadline:
                raise RuntimeError("Overfull Dust did not deposit a dirt layer within 90 seconds")
            time.sleep(1)
        if not block_test(server, "dynamicterrain:layered_dirt[anchor=floor,layers=1]"):
            raise RuntimeError("The deposit is not a single floor-anchored dirt layer")
        after, _ = dust_status(server)
        expected = before - deposit_cost(before)
        print(f"Dust after deposition: amount={after} (expected {expected})", flush=True)
        if after != expected:
            raise RuntimeError(f"Dust was debited to {after}, expected exactly {expected}")
        # Several more gameplay turns: no longer overfull, so nothing further is deposited.
        time.sleep(5)
        if not block_test(server, "dynamicterrain:layered_dirt[anchor=floor,layers=1]"):
            raise RuntimeError("More than one dirt layer was deposited")
        if dust_status(server)[0] != expected:
            raise RuntimeError("Dust changed after the single deposit")
        px, py, pz = LOW_FLOOR_CELL
        hung = server.run(f"fill {px} {py} {pz} {px + 3} {py + 3} {pz + 3} minecraft:air replace dynamicterrain:layered_dirt",
                          FILLED)
        kept = dust_status(server, LOW_FLOOR_CELL)[0]
        if hung.group(1) or kept != low_floor:
            raise RuntimeError(f"Dust laid {hung.group(1) or 0} layer(s) over a floor that holds none and kept {kept} of {low_floor}")
        gravel = server.run(f"fill {x} {y} {z} {x + 3} {y + 3} {z + 3} minecraft:air replace minecraft:gravel", FILLED)
        if gravel.group(1):
            raise RuntimeError(f"Dust placed {gravel.group(1)} gravel block(s)")
        layers = server.run(
            f"fill {x} {y} {z} {x + 3} {y + 3} {z + 3} minecraft:air replace dynamicterrain:layered_dirt", FILLED)
        if layers.group(1) != "1":
            raise RuntimeError(f"Expected exactly one dirt-layer block in the cell, found {layers.group(1)}")
        server.shutdown()
    except queue.Empty:
        raise RuntimeError("Timed out during the Dust deposition check") from None
    finally:
        server.stop()
    print(f"Overfull Dust deposited exactly one floor dirt layer at {x},{y},{z}, debited "
          f"{before - after} Dust ({before} -> {after}), and placed no gravel. An overfull cell with only partial blocks "
          f"under its roof got none and kept its {kept} Dust", flush=True)


def measure_item(server, crosswind):
    """Drops one item in the open, optionally in a test crosswind, and returns its drift and pushed ticks."""
    server.run("kill @e[type=minecraft:item]", r"Killed|No entity was found")
    server.run("qafixture wind entities clear", r"QA entity crosswind")
    if crosswind:
        server.run(f"execute positioned -7.5 -60 -7.5 run qafixture wind entities crosswind {crosswind} 0 16",
                   r"QA entity crosswind on")
    server.run('summon minecraft:item -7.5 -59 -7.5 {Item:{id:"minecraft:stone",count:1},Motion:[0.0,0.0,0.0]}',
               r"Summoned new")
    server.run("execute positioned -7.5 -60 -7.5 run qafixture wind entities measure 60 16", r"Measuring \d+ non-player")
    match = server.run("list", ENTITY_MEASURE)
    return float(match.group(1)), float(match.group(2)), int(match.group(3))


def boot_with_qa_fixture(root):
    """The moved test tools still drive the mod's real wind step from their own jar."""
    server = Server(root)
    try:
        server.wait_ready("with the QA fixture installed")
        server.send("forceload add -16 -16 15 15")
        server.run("dynamicatmosphere demo", NO_SUCH_COMMAND)
        server.run("qafixture demo", r"[Aa] player is required")
        east = measure_item(server, 1)
        print(f"Item in a test crosswind to the east: moved x={east[0]}, z={east[1]}, pushed {east[2]} ticks", flush=True)
        west = measure_item(server, -1)
        print(f"Item in a test crosswind to the west: moved x={west[0]}, z={west[1]}, pushed {west[2]} ticks", flush=True)
        if not (east[0] > 0.1 and east[2] > 0 and west[0] < -0.1 and west[2] > 0):
            raise RuntimeError(f"The test crosswind did not push the item both ways: east {east}, west {west}")
        server.shutdown()
    except queue.Empty:
        raise RuntimeError("Timed out during the QA fixture boot") from None
    finally:
        server.stop()
    print("The QA fixture's crosswind pushed a dropped item through the mod's own wind step", flush=True)


def boot_keeps_edited_settings(root, restarts=2):
    """Edited server settings survive plain restarts: the version guard must not reset them."""
    global_file = root / "config" / "dynamicatmosphere-server.toml"
    world_file = root / "world" / "serverconfig" / "dynamicatmosphere-server.toml"
    expected = {(section, key): value for section, keys in CONFIG_OVERRIDES.items() for key, value in keys.items()}
    for restart in range(1, restarts + 1):
        server = Server(root)
        try:
            server.wait_ready(f"for restart {restart} with edited settings")
            server.shutdown()
        except queue.Empty:
            raise RuntimeError(f"Timed out during restart {restart} with edited settings") from None
        finally:
            server.stop()
        reset = [line.strip() for line in server.log if "configVersion mismatch" in line]
        if reset:
            raise RuntimeError(f"Restart {restart} reset the server config: {reset[0]}")
        for (section, key), value in expected.items():
            actual = config_value(global_file, section, key)
            if actual != value:
                raise RuntimeError(f"After restart {restart}, {section}.{key} is {actual}, expected the edited {value}")
        backups = sorted(path.name for path in global_file.parent.glob("dynamicatmosphere-*.bak-*"))
        if backups:
            raise RuntimeError(f"Restart {restart} created config backups: {backups}")
        if world_file.exists():
            raise RuntimeError(f"Restart {restart} created a per-world override at {world_file.relative_to(root)}")
        print(f"Verified: restart {restart} kept the edited server settings", flush=True)
    print(f"Edited server settings survived {restarts} restarts with no reset, backup or per-world override",
          flush=True)


def boot_without_layered_blocks(root):
    server = Server(root)
    try:
        deadline = time.monotonic() + 240
        while True:
            try:
                line = server.next_line(deadline)
            except queue.Empty:
                break
            if line is None:
                break
            if READY.search(line):
                raise RuntimeError("Server started without its required Layered Blocks dependency")
    finally:
        server.stop()
    matches = [line.strip() for line in server.log if MISSING_LAYERED_BLOCKS.search(line)]
    if not matches:
        raise RuntimeError("Server did not report a missing-dependency error naming layeredslopes")
    print("Refused to start without Layered Blocks. Missing-dependency error:", flush=True)
    for line in matches[:5]:
        print(f"  {line}", flush=True)


def parse_args(argv):
    if len(argv) != 5 or argv[1] != "--dust-fixture" or argv[3] != "--qa-fixture":
        raise SystemExit(__doc__)
    return Path(argv[0]).resolve(), Path(argv[2]).resolve(), Path(argv[4]).resolve()


def main():
    jar, fixture, qa_fixture = parse_args(sys.argv[1:])
    repo_root = Path(__file__).resolve().parent.parent
    version, sha512 = layered_blocks_pin(repo_root)
    layered_blocks = download(
        f"https://github.com/brooswit-minecraft/layered-blocks/releases/download/v{version}/layeredslopes-{version}.jar",
        sha512,
    )
    despawn_version, despawn_sha512 = pin(repo_root, "dynamicdespawn")
    dynamic_despawn = download(
        f"https://github.com/brooswit-minecraft/dynamic-despawn/releases/download/v{despawn_version}/dynamicdespawn-{despawn_version}.jar",
        despawn_sha512,
    )
    flowing_fluids = download(FLOWING_FLUIDS_URL, FLOWING_FLUIDS_SHA512)
    with tempfile.TemporaryDirectory(prefix="atmosphere-layered-") as directory:
        root = Path(directory)
        installer = root / "installer.jar"
        urllib.request.urlretrieve(NEOFORGE_INSTALLER, installer)
        subprocess.run(["java", "-jar", str(installer), "--installServer"], cwd=root, check=True, timeout=300)
        (root / "eula.txt").write_text("eula=true\n")
        (root / "user_jvm_args.txt").write_text("-Xmx2G\n")
        (root / "server.properties").write_text(
            "server-ip=127.0.0.1\nserver-port=0\nview-distance=2\nsimulation-distance=2\n"
            "level-type=minecraft:flat\ngenerate-structures=false\nspawn-protection=0\n"
        )
        mods = root / "mods"
        mods.mkdir(exist_ok=True)
        shutil.copy2(jar, mods / jar.name)
        (mods / "flowing_fluids.jar").write_bytes(flowing_fluids)
        (mods / f"layeredslopes-{version}.jar").write_bytes(layered_blocks)
        print(f"Booting with Flowing Fluids 1.0.6 and Layered Blocks {version}", flush=True)
        boot_with_layered_blocks(root)
        print(f"Booting again with the test-only {fixture.name} to weather and settle real blocks", flush=True)
        shutil.copy2(fixture, mods / fixture.name)
        with own_world(root, weathering_pack(jar)):
            boot_weathers_blocks(root)
        print("Booting again to trade layers for gas and gas for layers", flush=True)
        with own_world(root, layers_pack(jar)):
            boot_trades_layers(root)
            print("Booting again to drop no items without Dynamic Despawn", flush=True)
            boot_drops_no_items(root)
            print(f"Booting again with Dynamic Despawn {despawn_version} to drop items that vanish", flush=True)
            despawn_jar = mods / f"dynamicdespawn-{despawn_version}.jar"
            despawn_jar.write_bytes(dynamic_despawn)
            boot_drops_items(root)
            despawn_jar.unlink()
        print("Booting again to generate natural glowstone", flush=True)
        with natural_world_seed(root), own_world(root, natural_pack(jar)):
            boot_keeps_natural_glowstone(root)
        print("Booting again to run one real Dust deposition", flush=True)
        with own_world(root, overfull_pack(jar)):
            boot_deposits_dirt_layer(root)
        print("Booting again to drop condensed water and lava", flush=True)
        with own_world(root, drops_pack(jar)):
            boot_lands_drops(root)
        print("Booting again to throw real buckets", flush=True)
        with own_world(root, drops_pack(jar)):
            boot_throws_buckets(root)
        (mods / fixture.name).unlink()
        print(f"Booting again with the test-only {qa_fixture.name}", flush=True)
        shutil.copy2(qa_fixture, mods / qa_fixture.name)
        boot_with_qa_fixture(root)
        (mods / qa_fixture.name).unlink()
        print("Restarting with the shipped jar to check edited settings are kept", flush=True)
        boot_keeps_edited_settings(root)
        (mods / f"layeredslopes-{version}.jar").unlink()
        print("Booting again without Layered Blocks", flush=True)
        boot_without_layered_blocks(root)
    print("All Layered Blocks dependency and deposition boot checks passed", flush=True)


if __name__ == "__main__":
    main()
