"""Runs the throwaway WoolCheck on a real dedicated server. Usage: run.py <repo> <work> <jar>"""
import importlib.util
import json
from pathlib import Path
import re
import shutil
import subprocess
import sys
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
    "spawn-protection=0\nmax-tick-time=-1\nspawn-monsters=false\nspawn-animals=true\n")
# Smoke and the heavy gases fade by the server config instead of by their data file.
(work / "config").mkdir()
(work / "config/dynamicatmosphere-server.toml").write_text("[smoke]\n\tdissipationChance = 0.0\n")
(work / "mods").mkdir()
shutil.copy2(jar, work / "mods/dynamicatmosphere.jar")
(work / "mods/flowing_fluids.jar").write_bytes(smoke.pinned(smoke.FLOWING_FLUIDS_URL, smoke.FLOWING_FLUIDS_SHA512))
version, sha512 = smoke.layered_blocks_pin(repo)
(work / "mods" / f"layeredslopes-{version}.jar").write_bytes(smoke.pinned(
    f"https://github.com/brooswit-minecraft/layered-blocks/releases/download/v{version}/layeredslopes-{version}.jar", sha512))
# Only the wool rules run, they roll every time, and nothing fades so units can be counted.
source = repo / "forge/src/main/resources/data/dynamicatmosphere/atmosphere"
pack = work / "world/datapacks/check"
for path in sorted(source.glob("*/*.json")):
    if path.parent.name == "color_graph":
        continue
    rule = json.loads(path.read_text())
    if path.parent.name == "materials":
        rule["dissipation_per_check"] = 0
    elif path.parent.name == "atmosphere_to_wool":
        rule.update(chance_per_check=1, check_interval_ticks=40)
    else:
        rule = {"enabled": False}
    target = pack / "data/dynamicatmosphere/atmosphere" / path.parent.name / path.name
    target.parent.mkdir(parents=True, exist_ok=True)
    target.write_text(json.dumps(rule))
(pack / "pack.mcmeta").write_text(json.dumps({"pack": {"pack_format": 48, "description": "throwaway check"}}))
results, bad = [], []
for boot in (1, 2):  # the same world, stopped and started again
    (work / "user_jvm_args.txt").write_text(f"-Xmx5G -Dwoolcheck={boot}\n")
    process = subprocess.Popen(["bash", "run.sh", "nogui"], cwd=work, stdin=subprocess.DEVNULL, stdout=subprocess.PIPE,
                               stderr=subprocess.STDOUT, text=True)
    lines = []
    for line in process.stdout:
        print(line, end="", flush=True)
        lines.append(line)
    process.wait(timeout=120)
    results += re.findall(r"WOOLCHECK RESULT (.*)", "".join(lines))
    bad += [l for l in lines if re.search(r"dynamicatmosphere.*(ERROR|Exception|rejected)|Couldn't parse|Failed to load|Couldn't load", l, re.I)]
print(f"SUMMARY results={results} suspicious_lines={len(bad)}")
for l in bad[:10]:
    print("SUSPICIOUS", l.strip())
sys.exit(0 if results == ["PASS", "PASS"] and not bad else 1)
