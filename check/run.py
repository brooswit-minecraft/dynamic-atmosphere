"""Runs the throwaway DustCheck on a real dedicated server.

Usage: run.py <repo root> <work dir> <dynamic atmosphere jar> <layered blocks jar | pinned> <plan>
plan: matrix (then a restart), rate, rate-shipped
"""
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
layered, plan = sys.argv[4:6]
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
    "server-ip=127.0.0.1\nserver-port=0\nlevel-type=minecraft\\:flat\nlevel-seed=4242\nview-distance=4\nsimulation-distance=4\n"
    "spawn-protection=0\nmax-tick-time=-1\ngenerate-structures=false\nspawn-monsters=false\nspawn-animals=false\n")
(work / "mods").mkdir()
shutil.copy2(jar, work / "mods/dynamicatmosphere.jar")
(work / "mods/flowing_fluids.jar").write_bytes(smoke.pinned(smoke.FLOWING_FLUIDS_URL, smoke.FLOWING_FLUIDS_SHA512))
if layered == "0.7.0":
    version, sha512 = "0.7.0", "57bb9901a9e06410321625acdff573cebe36ad439fcbb30f90e249d579ffdb8bf8bd8ea78e0b6137e2812f1c6c87335483c2a9565b4e39c65e21ce98665147e4"
    (work / "mods" / f"layeredslopes-{version}.jar").write_bytes(smoke.pinned(
        f"https://github.com/brooswit-minecraft/layered-blocks/releases/download/v{version}/layeredslopes-{version}.jar", sha512))
elif layered == "0.10.0":
    (work / "mods/layeredslopes-0.10.0.jar").write_bytes(smoke.pinned(
        "https://github.com/brooswit-minecraft/layered-blocks/releases/download/v0.10.0/layeredslopes-0.10.0.jar",
        "ceab40005ef71db1876511985b574164a681f6c28d94a22ae61b17f3dee17495097082552f8da002415d4c5506eed6719bd6de68df8d90991cfe0eaea1d6940d"))
else:
    shutil.copy2(layered, work / "mods/layeredslopes.jar")

rules = "forge/src/main/resources/data/dynamicatmosphere/atmosphere/atmosphere_to_block"
override = {"cold_water": {"enabled": False}}
dust = ["dust_covers_grass", "dust_mud", "dust_smooths_stone", "dust_settles"]
off = {"convert": dust[3:], "settle": dust[:3], "rate": []}[plan]
for name in dust:
    if name in off:
        override[name] = {"enabled": False}
    elif plan != "rate":
        rule = json.loads((repo / rules / f"{name}.json").read_text())
        rule.update(chance_per_check=1, check_interval_ticks=20)
        override[name] = rule
pack = work / "world/datapacks/dustcheck"
target = pack / "data/dynamicatmosphere/atmosphere/atmosphere_to_block"
target.mkdir(parents=True)
if True:  # only the test cells hold material, and dust neither thins out nor deposits by the older rule
    source = repo / rules / ".."
    for path in sorted(source.resolve().glob("*/*.json")):
        if "_to_atmosphere" in path.parent.name or "_to_cloud_atmosphere" in path.parent.name:
            off = pack / "data/dynamicatmosphere/atmosphere" / path.parent.name / path.name
            off.parent.mkdir(exist_ok=True)
            off.write_text(json.dumps({"enabled": False}))
    (work / "world/serverconfig").mkdir()
    (work / "world/serverconfig/dynamicatmosphere-server.toml").write_text("[dust]\ndissipationChance = 0.0\ngravelChance = 0.0\n")
(pack / "pack.mcmeta").write_text(json.dumps({"pack": {"pack_format": 48, "description": "throwaway check"}}))
for name, rule in override.items():
    (target / f"{name}.json").write_text(json.dumps(rule))


def run(mode):
    (work / "user_jvm_args.txt").write_text(f"-Xmx5G -Ddustcheck={mode}\n")
    began = time.monotonic()
    process = subprocess.Popen(["bash", "run.sh", "nogui"], cwd=work, stdin=subprocess.DEVNULL, stdout=subprocess.PIPE,
                               stderr=subprocess.STDOUT, text=True)
    lines = []
    for line in process.stdout:
        print(line, end="", flush=True)
        lines.append(line)
    process.wait(timeout=120)
    text = "".join(lines)
    result = re.findall(r"DUSTCHECK RESULT (.*)", text)
    bad = [l for l in lines if re.search(r"dynamicatmosphere.*(ERROR|Exception|rejected)|Couldn't parse|Failed to load", l, re.I)]
    print(f"SUMMARY plan={plan} layered={layered} mode={mode} result={result} seconds={time.monotonic() - began:.0f} suspicious_lines={len(bad)}")
    for l in bad[:10]:
        print("SUSPICIOUS", l.strip())
    return result == ["PASS"]


ok = run(plan)
if plan != "rate":
    ok = run("verify") and ok
sys.exit(0 if ok else 1)
