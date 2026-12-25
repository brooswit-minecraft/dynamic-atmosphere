"""Runs the throwaway EssenceCheck on a real dedicated server. Usage: run.py <repo> <work> <jar>"""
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
# Only the flower rules run, and they roll every time.
source = repo / "forge/src/main/resources/data/dynamicatmosphere/atmosphere"
pack = work / "world/datapacks/check"
for path in sorted(source.glob("*/*.json")):
    if not (path.parent.name.endswith("_to_atmosphere") or path.parent.name in ("block_to_cloud_atmosphere", "atmosphere_to_block")):
        continue
    target = pack / "data/dynamicatmosphere/atmosphere" / path.parent.name / path.name
    target.parent.mkdir(parents=True, exist_ok=True)
    if path.parent.name == "block_to_atmosphere" and path.stem.endswith("_flowers"):
        target.write_text(json.dumps({**json.loads(path.read_text()), "chance_per_check": 1}))
        continue
    target.write_text(json.dumps({"enabled": False}))
(pack / "pack.mcmeta").write_text(json.dumps({"pack": {"pack_format": 48, "description": "throwaway check"}}))
(work / "user_jvm_args.txt").write_text("-Xmx5G -Dessencecheck=flowers\n")
began = time.monotonic()
process = subprocess.Popen(["bash", "run.sh", "nogui"], cwd=work, stdin=subprocess.DEVNULL, stdout=subprocess.PIPE,
                           stderr=subprocess.STDOUT, text=True)
lines = []
for line in process.stdout:
    print(line, end="", flush=True)
    lines.append(line)
process.wait(timeout=120)
result = re.findall(r"ESSENCECHECK RESULT (.*)", "".join(lines))
bad = [l for l in lines if re.search(r"dynamicatmosphere.*(ERROR|Exception|rejected)|Couldn't parse|Failed to load|Couldn't load", l, re.I)]
print(f"SUMMARY result={result} seconds={time.monotonic() - began:.0f} suspicious_lines={len(bad)}")
for l in bad[:10]:
    print("SUSPICIOUS", l.strip())
sys.exit(0 if result == ["PASS"] and not bad else 1)
