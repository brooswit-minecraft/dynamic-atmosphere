"""Throwaway: runs the committed bucket check on another Flowing Fluids version, with broken code, and with Create's deployers."""
import importlib.util, json, subprocess, sys, shutil, time, queue, urllib.request, urllib.parse
from pathlib import Path

repo, root, out = (Path(p).resolve() for p in sys.argv[1:4])
fluids, plans = sys.argv[4], sys.argv[5:]
spec = importlib.util.spec_from_file_location("boot", repo / "scripts/boot-layered-blocks.py")
boot = importlib.util.module_from_spec(spec)
spec.loader.exec_module(boot)


def stop_all(server, stop=boot.Server.stop):
    """A failed server's Java outlives its shell for a moment and would write into the next plan's world."""
    import os, signal
    stop(server)
    try:
        while True:
            os.killpg(server.process.pid, signal.SIGKILL)
            time.sleep(0.5)
    except ProcessLookupError: pass


boot.Server.stop = stop_all
MAIN = repo / "forge/src/main/java/io/github/brooswitminecraft/dynamicatmosphere"
BROKEN = {
    "consume-first": ("BucketThrow.java", "player.getGameProfile())) return false;",
        "player.getGameProfile())) { player.setItemInHand(event.getHand(), new ItemStack(Items.BUCKET)); return false; }"),
    "keep-dispenser-bucket": ("BucketThrow.java", "return consumeWithRemainder(source, stack, new ItemStack(Items.BUCKET));", "return stack;"),
    "never-ask": ("BucketThrow.java", "return level.mayInteract(actor, pos) && !NeoForge", "return true || !NeoForge"),
    "old-question": ("BucketThrow.java", "@Override public BlockState getPlacedBlock() { return liquid; }\n        @Override public BlockState getState() { return liquid; }", ""),
    "lose-the-rest": ("FallingCondensation.java", "            settle(placed);\n            return;", "            if (placed > 0) settle(load.units());\n            return;"),
    "forget-amount": ("FallingCondensation.java", 'tag.putInt("Units", load.units());', 'tag.putInt("Units", load.units() > 0 ? 8 : 0);'),
    "forget-owner": ("FallingCondensation.java", 'if (owner != null) {', 'if (false) {'),
    "forget-fraction": ("FogShare.java", 'tag.putInt("Parts", left);', 'tag.putInt("Parts", 0);'),
    "round-down": ("FallingCondensation.java", "if (share != null) share.settle(parts);", ""),
    "settle-early": ("FallingCondensation.java", "        if (back == 0 && owed > 0) {", "        if (back == 0 && owed > 0) {\n            if (share != null) share.settle(parts);"),
    "fly-on": ("FallingCondensation.java", "        if (isThrown() && !level.isPositionEntityTicking(BlockPos.containing(position().add(getDeltaMovement())))) return;\n", ""),
    "no-limit": ("FallingCondensation.java", "liveThrown(level) >= config.bucketThrow().maxPerDimension()", "liveThrown(level) > config.bucketThrow().maxPerDimension()"),
}


def build(name):
    file = old = None
    if name in BROKEN:
        file, a, b = BROKEN[name]
        file = MAIN / file
        old = file.read_text()
        assert old.count(a) == 1, (name, old.count(a))
        file.write_text(old.replace(a, b))
    try:
        subprocess.run(["./gradlew", ":forge:assemble", ":forge:dustFixtureJar", "--no-daemon", "-q"], cwd=repo, check=True)
    finally:
        if old: file.write_text(old)
    jar = next(p for p in (repo / "forge/build/libs").glob("dynamicatmosphere-*.jar") if "sources" not in p.name)
    fixture = next((repo / "forge/build/fixtures").glob("dynamicatmosphere-dust-fixture-*.jar"))
    target = out / name
    target.mkdir(parents=True)
    return shutil.copy2(jar, target / jar.name), shutil.copy2(fixture, target / fixture.name)


CREATE_URL = "https://cdn.modrinth.com/data/LNytGWDc/versions/UjX6dr61/create-1.21.1-6.0.10.jar"  # as the Sickos pack pins it
CREATE_SHA512 = "11cc8fc049d2f67f6548c7abfada6b82a3adb5c7ca410a742de04bbca76e03862c518721b88d806f6e6d768a4d68531fdb903a85859b25d1484d550cc7bafd4b"
results = {}


def create(root, mods, enabled):
    (mods / "create.jar").write_bytes(boot.download(CREATE_URL, CREATE_SHA512))
    config = {**boot.BUCKET_CONFIG, "bucketThrow": {**boot.BUCKET_CONFIG["bucketThrow"], "enabled": str(enabled).lower()}}
    boot.override_server_config(root, config)
    server = boot.Server(root)
    try:
        server.wait_ready("with Create")
        for rule in ("randomTickSpeed 0", "doWeatherCycle false"):
            server.run(f"gamerule {rule}", r"is now set to")
        server.send("forceload add 144 144 191 287")
        end = time.monotonic() + 240
        while True:
            answer = server.run("createcheck", r"Create (started|not ready|result .*)|(unexpected error.*)").group(0)
            if "result" in answer: break
            if "error" in answer or time.monotonic() > end: raise RuntimeError(answer)
            time.sleep(2)
        server.shutdown()
    finally: server.stop()
    lines = [line.split("Create ", 1)[1].strip() for line in server.log if "Create good " in line or "Create BAD " in line or "Create control " in line or "Create result " in line]
    for line in server.log:
        if "Create trace " in line: print("TRACE", "on " if enabled else "off", line.split("Create trace ", 1)[1].strip()[:1500], flush=True)
    for line in lines: print("CREATE", "on " if enabled else "off", line, flush=True)
    results[enabled] = [line for line in lines if not line.startswith(("control", "result"))]
    if "bad=0 drops=0" not in answer or len(results[enabled]) != 12: raise RuntimeError(answer)
    wanted = "thrown=1 poured=0" if enabled else "thrown=0 poured=5"
    if not any(line.startswith("control " + wanted) for line in lines): raise RuntimeError("the control player")
    if len(results) == 2 and results[True] != results[False]: raise RuntimeError("on and off differ")


if fluids == "1.0.8":
    boot.FLOWING_FLUIDS_URL = "https://cdn.modrinth.com/data/s1I3BT95/versions/eacsLDPg/flowing_fluids-1.0.8-1.21-neoforge.jar"
    boot.FLOWING_FLUIDS_SHA512 = "0f52b6e0e6e04c9bd6fffd3b049c428e45f022fd70f040f92d5fa5b4427e9b9a7de8bc67bbcb5b708076965401b82561e22815a1bd1afed43b8d3e0549ab5d3d"
version, sha512 = boot.layered_blocks_pin(repo)
root.mkdir(parents=True)
urllib.request.urlretrieve(boot.NEOFORGE_INSTALLER, root / "installer.jar")
subprocess.run(["java", "-jar", "installer.jar", "--installServer"], cwd=root, check=True, timeout=300, stdout=subprocess.DEVNULL)
(root / "eula.txt").write_text("eula=true\n")
(root / "user_jvm_args.txt").write_text("-Xmx3G\n")
(root / "server.properties").write_text("server-ip=127.0.0.1\nserver-port=0\nview-distance=2\nsimulation-distance=2\n"
    "level-type=minecraft:flat\ngenerate-structures=false\nspawn-protection=0\n")
mods = root / "mods"
mods.mkdir(exist_ok=True)
(mods / "flowing_fluids.jar").write_bytes(boot.download(boot.FLOWING_FLUIDS_URL, boot.FLOWING_FLUIDS_SHA512))
(mods / "layeredslopes.jar").write_bytes(boot.download(
    f"https://github.com/brooswit-minecraft/layered-blocks/releases/download/v{version}/layeredslopes-{version}.jar", sha512))
wrong, first = [], True
for plan in plans:
    print("=== PLAN", plan, flush=True)
    jar, fixture = build(plan)
    shutil.copy2(jar, mods / "atmosphere.jar")
    if first:
        boot.boot_with_layered_blocks(root)
        first = False
    shutil.copy2(fixture, mods / "fixture.jar")
    try:
        with boot.own_world(root, boot.drops_pack(jar)):
            try:
                create(root, mods, plan == "create-on") if plan.startswith("create-") else boot.boot_throws_buckets(root)
                ok = True
            except (RuntimeError, queue.Empty) as failure:
                ok = False
                print("FAILED", plan, repr(failure), flush=True)
    finally:
        (mods / "create.jar").unlink(missing_ok=True)
    if ok == (plan in BROKEN): wrong.append(plan)
    print("SUMMARY", plan, "passed" if ok else "failed", "UNEXPECTED" if ok == (plan in BROKEN) else "as expected", flush=True)
print("SUMMARY unexpected:", wrong)
sys.exit(bool(wrong))
