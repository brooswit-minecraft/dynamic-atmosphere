"""Measures Dynamic Atmosphere's server tick on settled, already loaded land.

A dedicated server generates one fixed-seed area in the Overworld and the Nether, settles and saves
it. Every jar is then timed on its own fresh copy of that same saved world, in alternating order.

Usage: run.py <helpers dir> <work dir> <out dir> <jfr: yes|no> name=jar [name=jar ...]
"""
import importlib.util
import json
from pathlib import Path
import queue
import shutil
import subprocess
import sys
import time
import urllib.request

helpers, work, out = (Path(p).resolve() for p in sys.argv[1:4])
jfr = sys.argv[4] == "yes"
jars = [(a.split("=", 1)[0], Path(a.split("=", 1)[1]).resolve()) for a in sys.argv[5:]]
spec = importlib.util.spec_from_file_location("smoke", helpers / "scripts/smoke-server.py")
smoke = importlib.util.module_from_spec(spec)
spec.loader.exec_module(smoke)

RADIUS = 10          # 21 x 21 chunks per dimension, as one player at view distance 10
SEED = 4242424242
ROUNDS = 1 if jfr else 3
SETTLE_WINDOWS = 3   # 600-tick windows skipped after a boot
TIMED_WINDOWS = 5


class Server:
    def __init__(self, root):
        self.process, self.lines = smoke.start_server(root)
        self.wait(smoke.is_ready, 600)

    def send(self, *commands):
        self.process.stdin.write("".join(c + "\n" for c in commands))
        self.process.stdin.flush()

    def wait(self, test, seconds):
        deadline = time.monotonic() + seconds
        while True:
            try:
                line = self.lines.get(timeout=max(0.01, deadline - time.monotonic()))
            except queue.Empty:
                raise RuntimeError("Timed out waiting for the server") from None
            if line is None:
                raise RuntimeError("The server stopped by itself")
            if test(line):
                return line

    def window(self, seconds=1200):
        line = self.wait(lambda l: "DABENCH {" in l, seconds)
        return json.loads(line[line.index("DABENCH ") + 8:])

    def stop(self):
        self.send("save-all flush", "stop")
        self.process.wait(timeout=180)


def prepare(root, jar):
    root.mkdir(parents=True)
    installer = root / "installer.jar"
    urllib.request.urlretrieve(
        "https://maven.neoforged.net/releases/net/neoforged/neoforge/21.1.250/neoforge-21.1.250-installer.jar", installer)
    subprocess.run(["java", "-jar", str(installer), "--installServer"], cwd=root, check=True, timeout=300,
                   stdout=subprocess.DEVNULL)
    (root / "eula.txt").write_text("eula=true\n")
    (root / "server.properties").write_text(
        f"server-ip=127.0.0.1\nserver-port=0\nview-distance=10\nsimulation-distance=10\nlevel-seed={SEED}\n"
        "spawn-protection=0\nmax-tick-time=-1\n")
    (root / "mods").mkdir()
    (root / "mods/flowing_fluids.jar").write_bytes(smoke.pinned(smoke.FLOWING_FLUIDS_URL, smoke.FLOWING_FLUIDS_SHA512))
    version, sha512 = smoke.layered_blocks_pin(helpers)
    (root / "mods" / f"layeredslopes-{version}.jar").write_bytes(smoke.pinned(
        f"https://github.com/brooswit-minecraft/layered-blocks/releases/download/v{version}/layeredslopes-{version}.jar",
        sha512))
    use(root, jar)


def use(root, jar, recording=None):
    shutil.copy2(jar, root / "mods/dynamicatmosphere.jar")
    args = "-Xms4G -Xmx4G\n"
    if recording:
        args += f"-XX:StartFlightRecording=settings=profile,dumponexit=true,filename={recording}\n"
    (root / "user_jvm_args.txt").write_text(args)


work.mkdir(parents=True)
out.mkdir(parents=True, exist_ok=True)
base = work / "base"
prepare(base, jars[0][1])
server = Server(base)
server.send("gamerule doWeatherCycle false", "weather clear", "gamerule spawnChunkRadius 0")
edge = RADIUS * 16
for dimension in ("overworld", "the_nether"):
    for x0, x1 in ((-edge, -1), (0, edge)):  # a command may add at most 256 chunks
        server.send(f"execute in minecraft:{dimension} run forceload add {x0} {-edge} {x1} {edge}")
server.send("tick sprint 36000")  # sixty windows at full speed; nothing here is timed
settled = 0
for _ in range(60):
    w = server.window()
    print("PREPARE", json.dumps(w), flush=True)
    settled = settled + 1 if w["pending_loads"] == 0 and w["seeding"] <= 2 and w["chunks"] >= 882 else 0
    if settled == 6:
        break
else:
    raise SystemExit("The generated land never settled")
server.send("tick sprint stop")
server.stop()

# How often every rule, source and gas is served, on the same saved land under four loads. Ticks run at
# full speed: the counts are per game tick, so only the timing below needs the real pace.
LOADS = {
    "small_overworld": {"overworld": [(0, 0, 0, 0)]},
    "small_nether": {"the_nether": [(0, 0, 0, 0)]},
    "one_player": {"overworld": [(-edge, -edge, -1, edge), (0, -edge, edge, edge)]},
    "busy": {d: [(-edge, -edge, -1, edge), (0, -edge, edge, edge)] for d in ("overworld", "the_nether")},
}
for load, areas in LOADS.items():
    for name, jar in jars:
        root = work / f"rate-{load}-{name}"
        shutil.copytree(base, root)
        use(root, jar)
        server = Server(root)
        if load != "busy":
            for d in ("overworld", "the_nether"):
                server.send(f"execute in minecraft:{d} run forceload remove all")
            for d, boxes in areas.items():
                for x0, z0, x1, z1 in boxes:
                    server.send(f"execute in minecraft:{d} run forceload add {x0} {z0} {x1} {z1}")
        server.send("tick sprint 60000")
        for i in range(40):  # one Minecraft day; the first half lets flowers and ores give off essence
            w = server.window()
            w.update(jar=name, load=load, window=i)
            if i >= 20:
                print("RATE", json.dumps(w), flush=True)
        server.send("tick sprint stop")
        server.stop()
        shutil.rmtree(root)

jars = [j for j in jars if j[0] in ("main", "spreading", "wool")]
results = []
for round_number in range(ROUNDS):
    order = jars if round_number % 2 == 0 else jars[::-1]
    for name, jar in order:
        root = work / f"run-{round_number}-{name}"
        shutil.copytree(base, root)
        use(root, jar, out / f"{name}.jfr" if jfr else None)
        server = Server(root)
        for i in range(SETTLE_WINDOWS + TIMED_WINDOWS):
            w = server.window()
            w.update(jar=name, round=round_number, window=i, timed=i >= SETTLE_WINDOWS)
            results.append(w)
            print("RESULT", json.dumps(w), flush=True)
        server.stop()
        shutil.rmtree(root)
        (out / "results.json").write_text(json.dumps(results))

lines = []
for name, _ in jars:
    rows = [r for r in results if r["jar"] == name and r["timed"]]
    mean = lambda f: sum(map(f, rows)) / len(rows)
    lines.append(f"### {name} ({len(rows)} windows of 600 ticks, {rows[-1]['chunks']} loaded chunks)")
    for k in ("server", "da"):
        lines.append(f"- {k} tick, us: " + ", ".join(f"{s} {mean(lambda r: r[k][s]):.0f}" for s in ("mean", "p50", "p95", "p99", "max")))
    lines.append(f"- sections checked {mean(lambda r: r['sections_checked']):.0f}, walked {mean(lambda r: r['sections_walked']):.0f} per window")
    for field in ("checks", "waiting"):
        lines.append(f"- {field} per window: " + ", ".join(f"{k} {mean(lambda r: r[field].get(k, 0)):.0f}" for k in sorted({k for r in rows for k in r[field]})))
    lines += ["", "| phase | mean us/tick | worst us | bytes/tick |", "|---|---|---|---|"]
    for p in rows[0]["phases"]:
        lines.append(f"| {p} | {mean(lambda r: r['phases'][p][0]):.1f} | {max(r['phases'][p][1] for r in rows):.0f} | {mean(lambda r: r['phases'][p][2]):.0f} |")
    lines.append("")
(out / "summary.md").write_text("\n".join(lines))
print("\n".join(lines))
