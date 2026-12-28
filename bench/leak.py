"""Throwaway: repeats the weathering check in new worlds, three at a time, and counts failures and LEAK lines."""
import importlib.util, shutil, subprocess, sys, time, urllib.request, queue
from concurrent.futures import ThreadPoolExecutor
from pathlib import Path
src, work, each = Path(sys.argv[1]).resolve(), Path(sys.argv[2]).resolve(), int(sys.argv[3])
spec = importlib.util.spec_from_file_location("boot", src / "scripts/boot-layered-blocks.py")
boot = importlib.util.module_from_spec(spec); spec.loader.exec_module(boot)
libs = src / "forge/build/libs"
jar = next(p for p in sorted(libs.glob("dynamicatmosphere-*.jar")) if "fixture" not in p.name and "sources" not in p.name)
fixture = next(src.rglob("dynamicatmosphere-dust-fixture-*.jar"))
version, sha = boot.layered_blocks_pin(src)
layered = boot.download(f"https://github.com/brooswit-minecraft/layered-blocks/releases/download/v{version}/layeredslopes-{version}.jar", sha)
fluids = boot.download(boot.FLOWING_FLUIDS_URL, boot.FLOWING_FLUIDS_SHA512)
base = work / "w0"; base.mkdir(parents=True)
urllib.request.urlretrieve(boot.NEOFORGE_INSTALLER, base / "installer.jar")
subprocess.run(["java", "-jar", "installer.jar", "--installServer"], cwd=base, check=True, timeout=300, stdout=subprocess.DEVNULL)
(base / "eula.txt").write_text("eula=true\n"); (base / "user_jvm_args.txt").write_text("-Xmx2G\n")
(base / "server.properties").write_text("server-ip=127.0.0.1\nserver-port=0\nview-distance=2\nsimulation-distance=2\nlevel-type=minecraft:flat\ngenerate-structures=false\nspawn-protection=0\n")
mods = base / "mods"; mods.mkdir()
for p in (jar, fixture): shutil.copy2(p, mods / p.name)
(mods / "flowing_fluids.jar").write_bytes(fluids); (mods / "layeredslopes.jar").write_bytes(layered)
roots = [base] + [work / f"w{i}" for i in (1, 2)]
for r in roots[1:]: shutil.copytree(base, r)
# The first boot writes the server config that override_server_config edits.
def first(root):
    s = boot.Server(root)
    try: s.wait_ready("first"); s.shutdown()
    finally: s.stop()
import collections
over = collections.Counter()
def one(root):
    s = boot.Server(root)
    try:
        s.wait_ready("weathering"); s.send(boot.WEATHERING_AREA)
        boot.weathering(s, "place"); end = time.monotonic() + 45
        while (c := boot.weathering_counts(s))[-1] and time.monotonic() < end: time.sleep(2)
        if not c[-1]: time.sleep(6); c = boot.weathering_counts(s)
        leaks = [l.strip() for l in s.log if "LEAK" in l]
        left = [l.strip()[:420] for l in s.log if "Weathering problem" in l][-c[-1]:] if c[-1] else []
        over.update(l.split('OVER ')[1].split(' holds ')[1].strip() for l in s.log if 'OVER ' in l)
        return c, leaks, left
    finally: s.stop()
def many(root):
    out = []
    first(root)
    for _ in range(each):
        try:
            with boot.own_world(root, boot.weathering_pack(jar)):
                boot.override_server_config(root, boot.WEATHERING_CONFIG)
                try: out.append(one(root))
                except Exception as e: out.append((("error", repr(e)[:300], 0), [], []))
        except Exception as e:
            out.append((("error", repr(e)[:300], 0), [], [])); break
    return out
with ThreadPoolExecutor(3) as pool: results = [r for rs in pool.map(many, roots) for r in rs]
print("SUMMARY"); print("runs", len(results), "bad", sum(1 for c, _, _ in results if c[-1]), "errors", sum(1 for c, _, _ in results if c[0] == "error"), "with leak", sum(1 for _, l, _ in results if l))
for k, v in over.most_common(25): print('  OVER', v, k)
for c, leaks, left in results:
    print(c)
    if c[-1] or leaks:
        for l in leaks[:6] + left[:6]: print("   ", l[:200])
