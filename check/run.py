"""Runs the throwaway MossCheck on a real dedicated server.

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
if layered == "pinned":
    version, sha512 = smoke.layered_blocks_pin(repo)
    (work / "mods" / f"layeredslopes-{version}.jar").write_bytes(smoke.pinned(
        f"https://github.com/brooswit-minecraft/layered-blocks/releases/download/v{version}/layeredslopes-{version}.jar", sha512))
else:
    shutil.copy2(layered, work / "mods/layeredslopes.jar")

rules = "forge/src/main/resources/data/dynamicatmosphere/atmosphere/atmosphere_to_block"
override = {}
if plan != "rate-shipped":
    override["cold_water"] = {"enabled": False}
if plan == "matrix":
    override["smoke_ash_layer"] = override["smoke_farmland"] = {"enabled": False}
    for name in ("vapor_moss", "smoke_cracks"):
        rule = json.loads((repo / rules / f"{name}.json").read_text())
        rule.update(chance_per_check=1, check_interval_ticks=20)
        override[name] = rule
pack = work / "world/datapacks/mosscheck"
target = pack / "data/dynamicatmosphere/atmosphere/atmosphere_to_block"
target.mkdir(parents=True)
(pack / "pack.mcmeta").write_text(json.dumps({"pack": {"pack_format": 48, "description": "throwaway check"}}))
for name, rule in override.items():
    (target / f"{name}.json").write_text(json.dumps(rule))


def run(mode):
    (work / "user_jvm_args.txt").write_text(f"-Xmx5G -Dmosscheck={mode}\n")
    began = time.monotonic()
    process = subprocess.Popen(["bash", "run.sh", "nogui"], cwd=work, stdin=subprocess.DEVNULL, stdout=subprocess.PIPE,
                               stderr=subprocess.STDOUT, text=True)
    lines = []
    for line in process.stdout:
        print(line, end="", flush=True)
        lines.append(line)
    process.wait(timeout=120)
    text = "".join(lines)
    result = re.findall(r"MOSSCHECK RESULT (.*)", text)
    bad = [l for l in lines if re.search(r"dynamicatmosphere.*(ERROR|Exception|rejected)|Couldn't parse|Failed to load", l, re.I)]
    print(f"SUMMARY plan={plan} layered={layered} mode={mode} result={result} seconds={time.monotonic() - began:.0f} suspicious_lines={len(bad)}")
    for l in bad[:10]:
        print("SUSPICIOUS", l.strip())
    return result == ["PASS"]


ok = run(plan)
if plan == "matrix":
    ok = run("verify") and ok
sys.exit(0 if ok else 1)
