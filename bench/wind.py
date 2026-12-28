"""Checks on a real server that wind leaves submerged things alone. Usage: wind.py <helpers dir> <work dir> name=jar"""
from pathlib import Path
import sys

helpers, work = Path(sys.argv[1]).resolve(), Path(sys.argv[2]).resolve()
name, jar = sys.argv[3].split("=", 1)
source = (Path(__file__).parent / "run.py").read_text()
bench = {"__name__": "bench", "__file__": __file__}
sys.argv = ["run.py", str(helpers), str(work), str(work), "no", f"{name}={jar}"]
exec(compile(source[:source.index("work.mkdir(parents=True)")], "run.py", "exec"), bench)
work.mkdir(parents=True)
root = work / "server"
bench["prepare"](root, Path(jar).resolve())
with (root / "server.properties").open("a") as f:
    f.write('level-type=minecraft:flat\ngenerate-structures=false\nspawn-monsters=false\nspawn-animals=false\n'
            'generator-settings={"biome":"minecraft:plains","layers":[{"block":"minecraft:air","height":1}],"structure_overrides":[]}\n')
(root / "user_jvm_args.txt").write_text("-Xms3G -Xmx3G\n-Ddabench.wind=true\n")
server = bench["Server"](root)
server.send("gamerule doMobSpawning false", "gamerule doWeatherCycle false", "forceload add -16 -16 95 31")
seen = []
server.wait(lambda l: (seen.append(l[l.index("DAWIND"):].rstrip()) if "DAWIND" in l else None) or "DAWIND DONE" in l or "DAWIND FAILED" in l, 300)
server.stop()
print("SUMMARY " + name + "\n" + "\n".join(seen), flush=True)
if seen[-1] != "DAWIND DONE failures 0":
    raise SystemExit("The wind check failed")
