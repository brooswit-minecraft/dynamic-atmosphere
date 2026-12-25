"""Prints where the server thread's samples fall inside Dynamic Atmosphere."""
import collections
import json
import subprocess
import sys

raw = subprocess.run(["jfr", "print", "--json", "--stack-depth", "64", "--events", "jdk.ExecutionSample", sys.argv[1]],
                     capture_output=True, check=True).stdout
events = [e["values"] for e in json.loads(raw)["recording"]["events"]]
server = [e for e in events if (e.get("sampledThread") or {}).get("javaName") == "Server thread" and e.get("stackTrace")]
own = "io/github/brooswitminecraft/dynamicatmosphere/"
name = lambda f: f["method"]["type"]["name"].replace("/", ".").rsplit(".", 1)[-1] + "." + f["method"]["name"]
inclusive, leaf, stacks, total = (collections.Counter() for _ in range(4))
da = 0
for e in server:
    frames = e["stackTrace"]["frames"]
    mine = [f for f in frames if f["method"]["type"]["name"].replace(".", "/").startswith(own)]
    if not mine:
        continue
    da += 1
    for n in {name(f) for f in mine}:
        inclusive[n] += 1
    leaf[name(frames[0])] += 1
    stacks[" < ".join(name(f) for f in frames[:7])] += 1
print(f"{sys.argv[1]}: {len(server)} server-thread samples over the whole boot, {da} inside Dynamic Atmosphere")
for title, counter, n in (("inclusive", inclusive, 45), ("top frame", leaf, 25), ("stacks", stacks, 25)):
    print(f"\n{title}")
    for k, v in counter.most_common(n):
        print(f"{v:6d} {k}")
