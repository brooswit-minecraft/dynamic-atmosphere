"""Runs the throwaway FlowerCheck on a real dedicated server. Usage: run.py <repo> <work> <jar> <mode> [days]"""
import importlib.util
import json
from pathlib import Path
import re
import shutil
import subprocess
import sys
import time
import urllib.request

repo, work, jar = (Path(p).resolve() for p in sys.argv[1:4])
mode = sys.argv[4]
days = sys.argv[5] if len(sys.argv) > 5 else "40"
spec = importlib.util.spec_from_file_location("smoke", repo / "scripts/smoke-server.py")
smoke = importlib.util.module_from_spec(spec)
spec.loader.exec_module(smoke)
work.mkdir(parents=True)
installer = work / "installer.jar"
urllib.request.urlretrieve(
    "https://maven.neoforged.net/releases/net/neoforged/neoforge/21.1.250/neoforge-21.1.250-installer.jar", installer)
subprocess.run(["java", "-jar", str(installer), "--installServer"], cwd=work, check=True, timeout=300, stdout=subprocess.DEVNULL)
(work / "eula.txt").write_text("eula=true\n")
(work / "server.properties").write_text(
    "server-ip=127.0.0.1\nserver-port=0\nlevel-seed=4242424242\nview-distance=4\nsimulation-distance=4\n"
    "spawn-protection=0\nmax-tick-time=-1\nspawn-monsters=false\nspawn-animals=false\n")
(work / "mods").mkdir()
shutil.copy2(jar, work / "mods/dynamicatmosphere.jar")
(work / "mods/flowing_fluids.jar").write_bytes(smoke.pinned(smoke.FLOWING_FLUIDS_URL, smoke.FLOWING_FLUIDS_SHA512))
version, sha512 = smoke.layered_blocks_pin(repo)
(work / "mods" / f"layeredslopes-{version}.jar").write_bytes(smoke.pinned(
    f"https://github.com/brooswit-minecraft/layered-blocks/releases/download/v{version}/layeredslopes-{version}.jar", sha512))
# "rules": only the flower rules and the pollen from broken flowers run, always, and blue essence never fades.
if mode == "rules":
    source = repo / "forge/src/main/resources/data/dynamicatmosphere/atmosphere"
    pack = work / "world/datapacks/check"
    for path in sorted(source.glob("*/*.json")):
        kind = path.parent.name
        rule = json.loads(path.read_text())
        if kind == "color_graph" or kind == "essence_to_flower" or (kind == "materials" and path.stem != "blue_essence"):
            continue
        if kind == "materials":
            rule["dissipation_per_check"] = 0
        elif kind == "block_to_atmosphere" and (path.stem.endswith("_flowers") or rule.get("on") == "removed"):
            rule["chance_per_check"] = 1
            if "source_becomes" in rule:  # driven by hand, so the room stays closed
                rule["check_interval_ticks"] = 100000000
        else:
            rule = {"enabled": False}
        target = pack / "data/dynamicatmosphere/atmosphere" / kind / path.name
        target.parent.mkdir(parents=True, exist_ok=True)
        target.write_text(json.dumps(rule))
    (pack / "pack.mcmeta").write_text(json.dumps({"pack": {"pack_format": 48, "description": "throwaway check"}}))
# "edge": red flowers look 4 blocks around, blue ones 8, and every check is an attempt that grows.
if mode.startswith("edge"):
    source = repo / "forge/src/main/resources/data/dynamicatmosphere/atmosphere"
    pack = work / "world/datapacks/check"
    for color, radius in (("red", 4), ("blue", 8)):
        for kind in ("spread", "grass"):
            name = f"essence_to_flower/{color}_{kind}.json"
            rule = json.loads((source / name).read_text())
            rule.update(chance_per_check=1, grow_chance=1, nearby_radius=radius, max_nearby=100, tries=32, check_interval_ticks=100000000)
            target = pack / "data/dynamicatmosphere/atmosphere" / name
            target.parent.mkdir(parents=True, exist_ok=True)
            target.write_text(json.dumps(rule))
    (pack / "pack.mcmeta").write_text(json.dumps({"pack": {"pack_format": 48, "description": "throwaway check"}}))
(work / "user_jvm_args.txt").write_text(f"-Xmx5G -Dflowercheck={mode} -Dflowercheck.days={days}\n")
began = time.monotonic()
process = subprocess.Popen(["bash", "run.sh", "nogui"], cwd=work, stdin=subprocess.DEVNULL, stdout=subprocess.PIPE,
                           stderr=subprocess.STDOUT, text=True)
lines = []
for line in process.stdout:
    print(line, end="", flush=True)
    lines.append(line)
process.wait(timeout=120)
result = re.findall(r"FLOWERCHECK RESULT (.*)", "".join(lines))
bad = [l for l in lines if re.search(r"dynamicatmosphere.*(ERROR|Exception|rejected)|Couldn't parse|Failed to load|Couldn't load", l, re.I)]
print(f"SUMMARY result={result} seconds={time.monotonic() - began:.0f} suspicious_lines={len(bad)}")
for l in bad[:10]:
    print("SUSPICIOUS", l.strip())
if mode == "edge_old":  # the control: without the fix the look has to finish chunks on the spot
    sys.exit(0 if result and all(k in result[0] for k in ("unfinished waited", "unfinished change waited", "loading read")) and not bad else 1)
sys.exit(0 if result == ["PASS"] and not bad else 1)
