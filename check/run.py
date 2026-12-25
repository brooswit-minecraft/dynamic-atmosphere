"""Throwaway: runs the committed bucket check on another Flowing Fluids version, with broken code, and with a claims mod."""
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


def claims(root, mods):
    api = "https://api.modrinth.com/v2/project/open-parties-and-claims/version?" + urllib.parse.urlencode(
        {"loaders": '["neoforge"]', "game_versions": '["1.21.1"]'})
    found = json.load(urllib.request.urlopen(api, timeout=60))[0]
    file = next((f for f in found["files"] if f["primary"]), found["files"][0])
    assert file["url"].startswith("https://cdn.modrinth.com/")
    print("CLAIMS MOD", found["version_number"], file["filename"], file["hashes"]["sha512"], found["dependencies"], flush=True)
    (mods / "claims.jar").write_bytes(boot.download(file["url"], file["hashes"]["sha512"]))
    boot.override_server_config(root, boot.BUCKET_CONFIG)
    good = True
    for restarted in (False, True):
        server = boot.Server(root)
        def act(action, wait=120):
            end = time.monotonic() + wait
            while True:
                answer = server.run(f"claimcheck {action}", r"Claims (throws made|not ready|result .*|\w+ failed.*)").group(1)
                if "failed" in answer: raise RuntimeError(answer)
                if answer != "not ready" and ("bad=" not in answer or answer.endswith("bad=0") or time.monotonic() > end): return answer
                if time.monotonic() > end: raise RuntimeError(answer)
                time.sleep(2)
        try:
            server.wait_ready("with the claims mod")
            if not restarted:
                server.run("gamerule randomTickSpeed 0", r"randomTickSpeed is now set to")
                server.send("forceload add 144 160 175 383")
                act("place")
                answer = act("check", 30)
                server.send("claimcheck launch")
            else: answer = act("finish", 30)
            server.shutdown()
        finally: server.stop()
        print("CLAIMS", "after" if restarted else "before", "the restart:", answer, flush=True)
        good = good and answer.endswith("bad=0")
    if not good: raise RuntimeError("claims")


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
                claims(root, mods) if plan == "claims" else boot.boot_throws_buckets(root)
                ok = True
            except (RuntimeError, queue.Empty) as failure:
                ok = False
                print("FAILED", plan, repr(failure), flush=True)
    finally:
        (mods / "claims.jar").unlink(missing_ok=True)
    if ok == (plan in BROKEN): wrong.append(plan)
    print("SUMMARY", plan, "passed" if ok else "failed", "UNEXPECTED" if ok == (plan in BROKEN) else "as expected", flush=True)
print("SUMMARY unexpected:", wrong)
sys.exit(bool(wrong))
