"""Runs the throwaway BucketCheck on a real dedicated server.

Usage: run.py <repo root> <work dir> <dynamic atmosphere jar> <layered blocks version> <plan> <flowing fluids version>
plan: throw (then a restart), cost; the last argument names the broken code this jar holds, or none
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
layered, plan, fluids, broken = sys.argv[4:8]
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
    "spawn-protection=3\nmax-tick-time=-1\ngenerate-structures=false\nspawn-monsters=false\nspawn-animals=false\n")
(work / "mods").mkdir()
shutil.copy2(jar, work / "mods/dynamicatmosphere.jar")
url, sha = (smoke.FLOWING_FLUIDS_URL, smoke.FLOWING_FLUIDS_SHA512) if fluids == "1.0.6" else (
    "https://cdn.modrinth.com/data/s1I3BT95/versions/eacsLDPg/flowing_fluids-1.0.8-1.21-neoforge.jar",
    "0f52b6e0e6e04c9bd6fffd3b049c428e45f022fd70f040f92d5fa5b4427e9b9a7de8bc67bbcb5b708076965401b82561e22815a1bd1afed43b8d3e0549ab5d3d")
(work / "mods/flowing_fluids.jar").write_bytes(smoke.pinned(url, sha))
if layered == "0.7.0":
    version, sha512 = "0.7.0", "57bb9901a9e06410321625acdff573cebe36ad439fcbb30f90e249d579ffdb8bf8bd8ea78e0b6137e2812f1c6c87335483c2a9565b4e39c65e21ce98665147e4"
    (work / "mods" / f"layeredslopes-{version}.jar").write_bytes(smoke.pinned(
        f"https://github.com/brooswit-minecraft/layered-blocks/releases/download/v{version}/layeredslopes-{version}.jar", sha512))
elif layered == "0.10.1":
    (work / "mods/layeredslopes-0.10.1.jar").write_bytes(smoke.pinned(
        "https://github.com/brooswit-minecraft/layered-blocks/releases/download/v0.10.1/layeredslopes-0.10.1.jar",
        "f5a498183dc44390604eddbf664fe5701d06f8895cef8795027615ea5e8fcc64983053d8c34f193377d51a75b2f8e6e1a53787fef4982b619493a126ab04614d"))
else:
    shutil.copy2(layered, work / "mods/layeredslopes.jar")

rules = repo / "forge/src/main/resources/data/dynamicatmosphere/atmosphere"
pack = work / "world/datapacks/bucketcheck"
target = pack / "data/dynamicatmosphere/atmosphere"
for path in sorted(rules.glob("*/*.json")):  # only the check itself makes or moves material
    if path.parent.name == "atmosphere_to_block" and path.stem == "cold_water":
        rule = json.loads(path.read_text())
        rule["check_interval_ticks"] = 2000000000  # loaded, but never due
    elif path.parent.name == "atmosphere_to_block" or "_to_atmosphere" in path.parent.name or "_to_cloud_atmosphere" in path.parent.name:
        rule = {"enabled": False}
    else:
        continue
    (target / path.parent.name).mkdir(parents=True, exist_ok=True)
    (target / path.parent.name / path.name).write_text(json.dumps(rule))
(pack / "pack.mcmeta").write_text(json.dumps({"pack": {"pack_format": 48, "description": "throwaway check"}}))


def run(mode):
    (work / "user_jvm_args.txt").write_text(f"-Xmx5G -Dbucketcheck={mode}\n")
    began = time.monotonic()
    process = subprocess.Popen(["bash", "run.sh", "nogui"], cwd=work, stdin=subprocess.DEVNULL, stdout=subprocess.PIPE,
                               stderr=subprocess.STDOUT, text=True)
    lines = []
    for line in process.stdout:
        print(line, end="", flush=True)
        lines.append(line)
    process.wait(timeout=120)
    text = "".join(lines)
    result = re.findall(r"BUCKETCHECK RESULT (.*)", text)
    bad = [l for l in lines if re.search(r"dynamicatmosphere.*(ERROR|Exception|rejected)|Couldn't parse|Failed to load", l, re.I)]
    print(f"SUMMARY plan={plan} layered={layered} mode={mode} result={result} seconds={time.monotonic() - began:.0f} suspicious_lines={len(bad)}")
    for l in bad[:10]:
        print("SUSPICIOUS", l.strip())
    return result == ["PASS"]


if plan == "cost":  # each run on its own fresh world, on one machine, in alternating order
    ok = True
    for mode in ["cost-pour", "cost-throw", "cost-throw", "cost-pour"]:
        for old in (work / "world").iterdir():
            if old.name != "datapacks":
                shutil.rmtree(old) if old.is_dir() else old.unlink()
        ok = run(mode) and ok
else:
    ok = run(plan)
    ok = run("verify") and ok
if broken != "none":
    print("BROKEN CODE", broken, "was", "MISSED" if ok else "caught")
    ok = not ok
sys.exit(0 if ok else 1)
