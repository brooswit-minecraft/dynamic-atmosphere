"""Follows every unit of water through evaporation, cloud and rain in nine sealed chambers.

An empty flat plains world holds nine stone shafts, each one chunk wide, over a pool of 768 full water
blocks (6144 units). They are open to the sky, as evaporation needs, and end at the top of the world. The
walls are a whole gas cell thick, so no gas gets out. Everything that makes vapor for free (generated
clouds, dark ground, rain, high terrain, still cave water) and the moss rule, which uses vapor up, is off,
so water + vapor + falling drops must stay the same.

Usage: cycle.py <helpers dir> <work dir> <days> name=jar <shafts, up to 9>
"""
import importlib.util
import json
from pathlib import Path
import shutil
import statistics
import sys
import time

helpers, work = Path(sys.argv[1]).resolve(), Path(sys.argv[2]).resolve()
days = int(sys.argv[3])
name, jar = sys.argv[4].split("=", 1)


def load(module, path):
    spec = importlib.util.spec_from_file_location(module, path)
    loaded = importlib.util.module_from_spec(spec)
    sys.path.insert(0, str(path.parent))
    spec.loader.exec_module(loaded)
    return loaded


boot = load("boot", helpers / "scripts/boot-layered-blocks.py")
source = (Path(__file__).parent / "run.py").read_text()
bench = {"__name__": "bench", "__file__": __file__}
old = sys.argv
sys.argv = ["run.py", str(helpers), str(work), str(work), "no", f"{name}={jar}"]
exec(compile(source[:source.index("work.mkdir(parents=True)")], "run.py", "exec"), bench)
sys.argv = old

SIDE, POOL = 3, 768 * 8
shafts = int(sys.argv[5])
work.mkdir(parents=True)
root = work / "server"
bench["prepare"](root, Path(jar).resolve())
with (root / "server.properties").open("a") as f:
    f.write('level-type=minecraft:flat\ngenerate-structures=false\nspawn-monsters=false\nspawn-animals=false\n'
            'generator-settings={"biome":"minecraft:plains","layers":[{"block":"minecraft:air","height":1}],"structure_overrides":[]}\n')
server = bench["Server"](root)  # writes the full config
server.stop()
boot.override_server_config(root, {"vapor": {"maxDarkGroundEmission": 0, "rainCloudEmission": 0,
                                             "highTerrainEmission": 0, "snowIceEmission": 0}})
shutil.rmtree(root / "world")
off = ["atmosphere_to_block/vapor_moss", "block_to_atmosphere/cave_water_vapor"]
off += [f"{family}/{layer}" for family in ("worldgen_cloud_to_atmosphere", "block_to_cloud_atmosphere")
        for layer in ("high_vapor", "ocean_vapor", "vapor_banks")]
shipped = helpers / "forge/src/main/resources/data/dynamicatmosphere/atmosphere"
boot.install_pack(root, {f"data/dynamicatmosphere/atmosphere/{rule}.json":
                         dict(json.loads((shipped / f"{rule}.json").read_text()), enabled=False) for rule in off})
(root / "user_jvm_args.txt").write_text(f"-Xms3G -Xmx3G\n-Ddabench.chambers={SIDE}\n")
server = bench["Server"](root)
for rule in ("doMobSpawning false", "doWeatherCycle false", "spawnChunkRadius 0", "commandModificationBlockLimit 1000000"):
    server.send(f"gamerule {rule}")
edge = (2 * SIDE - 1) * 16 + 31
server.send("weather clear", f"forceload add -32 -32 {edge} {edge}")
time.sleep(20)
corners = [(32 * i, 32 * j) for i in range(SIDE) for j in range(SIDE)][:shafts]
for x, z in corners:
    for x0, z0 in ((x - 4, z - 4),):
        server.send(f"fill {x0} 56 {z0} {x0 + 23} 319 {z0 + 23} minecraft:smooth_stone",
                    f"fill {x} 63 {z} {x + 15} 319 {z + 15} minecraft:air")
for x, z in corners:
    server.send(f"fill {x} 60 {z} {x + 15} 62 {z + 15} minecraft:water")
server.send("time set 0", "say chambers ready")
server.wait(lambda l: "chambers ready" in l, 600)
server.send(f"tick sprint {days * 24000 + 4000}")
rows, first = [], None
started = time.monotonic()
while len(rows) < days * 120:
    line = server.wait(lambda l: "DALEDGER {" in l, 600)
    row = json.loads(line[line.index("DALEDGER ") + 9:])
    if not rows and sum(row["water"]) < POOL * shafts * 0.9:
        continue
    rows.append(row)
print(f"SPRINT {days} days in {time.monotonic() - started:.0f} s", flush=True)
server.send("tick sprint stop", "dynamicatmosphere status")
status = server.wait(lambda l: "dropsFormed" in l, 60)
server.stop()

n = shafts
want = POOL * n
totals = [r["total"] for r in rows]
lines = [f"SUMMARY {name}, {days} days, {n} chambers of {POOL} units",
         f"total: expected {want}, first {totals[0]}, lowest {min(totals)}, highest {max(totals)}, last {totals[-1]}, "
         f"readings {len(rows)}, readings off {sum(t != want for t in totals)}, gas outside the chambers {max(r['stray'] for r in rows)}"]
per = [[r["water"][c] + r["vapor"][c] + r["drops"][c] for r in rows] for c in range(n)]
lines.append(f"per chamber: lowest {[min(p) for p in per]}, highest {[max(p) for p in per]}")
start = rows[0]["tick"]
arrival = []
for level in (1, 100, 1000):
    ticks = [next((r["tick"] - start for r in rows if r["cloud"][c] >= level), None) for c in range(n)]
    arrival.append(f"{level}+ units: " + ", ".join(map(str, ticks)) + (f" (median {statistics.median(ticks)})" if None not in ticks else ""))
lines.append("ticks until vapor is above y 224, per chamber: " + "; ".join(arrival))
lines.append("day | water | vapor | above y 224 | drops now | vapor cells | water low..high")
for d in range(days):
    part = rows[d * 120:(d + 1) * 120]
    m = lambda k: statistics.mean(sum(r[k]) for r in part)
    w = [sum(r["water"]) for r in part]
    lines.append(f"{d + 1} | {m('water'):.0f} | {m('vapor'):.0f} | {m('cloud'):.0f} | {m('drops'):.1f} | {m('cells'):.0f} | {min(w)}..{max(w)}")
lines.append(status[status.index("Dynamic Atmosphere grid") if "Dynamic Atmosphere grid" in status else 0:])
print("\n".join(lines), flush=True)
