"""CI-only production-jar boot check with every required mod installed.

Flowing Fluids and Layered Blocks (mod ID ``layeredslopes``) are both required dependencies, so
NeoForge refuses to start without either one; the check boots once with both pinned jars. The
Layered Blocks pin is read from gradle.properties so the release check uses the jar the build used.
"""
import hashlib
import os
from pathlib import Path
import queue
import re
import shutil
import signal
import subprocess
import sys
import tempfile
import threading
import time
import urllib.request


FLOWING_FLUIDS_URL = "https://cdn.modrinth.com/data/s1I3BT95/versions/k37oVEnG/flowing_fluids-1.0.6-1.21-neoforge.jar"
FLOWING_FLUIDS_SHA512 = (
    "c903f5a9d67e860ef641869e54fe6d6a6ee0ae5285e754ac465160e63b15512453d374ead3d288fa9bb67c9050a6d6b8f2db7c1b7bc06e398a9a3969e9409c29"
)


def pinned(url, sha512):
    data = urllib.request.urlopen(url, timeout=120).read()
    if hashlib.sha512(data).hexdigest() != sha512:
        raise RuntimeError(f"{url} does not match its pinned sha512")
    return data


def layered_blocks_pin(repo_root):
    properties = {}
    for line in (repo_root / "gradle.properties").read_text().splitlines():
        if "=" in line and not line.lstrip().startswith("#"):
            key, value = line.split("=", 1)
            properties[key.strip()] = value.strip()
    return properties["layeredslopes_version"], properties["layeredslopes_sha512"]


def boot(root, verify_smoke=False):
    process = subprocess.Popen(
        ["bash", "run.sh", "nogui"], cwd=root, stdin=subprocess.PIPE,
        stdout=subprocess.PIPE, stderr=subprocess.STDOUT, text=True, start_new_session=True,
    )
    lines = queue.Queue()

    def read_output():
        for line in process.stdout:
            print(line, end="", flush=True)
            lines.put(line)
        lines.put(None)

    threading.Thread(target=read_output, daemon=True).start()
    try:
        deadline = time.monotonic() + 180
        while True:
            line = lines.get(timeout=max(0.01, deadline - time.monotonic()))
            if line is None:
                raise RuntimeError("Server exited before reaching ready")
            if 'Done (' in line and 'For help, type "help"' in line:
                break
        if verify_smoke:
            process.stdin.write(
                "forceload add 0 0\n"
                "setblock 0 64 0 minecraft:netherrack\n"
                "setblock 0 65 0 minecraft:fire\n"
            )
            process.stdin.flush()
            deadline = time.monotonic() + 90
            next_query = 0
            while True:
                now = time.monotonic()
                if now >= deadline:
                    raise RuntimeError("Fire did not produce Smoke within 90 seconds")
                if now >= next_query:
                    process.stdin.write("dynamicatmosphere smoke status\n")
                    process.stdin.flush()
                    next_query = now + 2
                try:
                    line = lines.get(timeout=min(2, deadline - now))
                except queue.Empty:
                    continue
                if line is None:
                    raise RuntimeError("Server exited during Smoke production check")
                match = re.search(r"Smoke grid: cells=(\d+), emissions=(\d+)", line)
                if match and int(match.group(1)) > 0 and int(match.group(2)) > 0:
                    print("Verified fire produces server-owned Smoke", flush=True)
                    break
        process.stdin.write("stop\n")
        process.stdin.flush()
        if process.wait(timeout=45) != 0:
            raise RuntimeError("Server did not shut down cleanly")
    finally:
        if process.poll() is None:
            os.killpg(process.pid, signal.SIGTERM)
            try:
                process.wait(timeout=10)
            except subprocess.TimeoutExpired:
                os.killpg(process.pid, signal.SIGKILL)
                process.wait()


if __name__ == "__main__":
    jar = Path(sys.argv[1]).resolve()
    with tempfile.TemporaryDirectory(prefix="atmosphere-ci-") as directory:
        root = Path(directory)
        installer = root / "installer.jar"
        urllib.request.urlretrieve(
            "https://maven.neoforged.net/releases/net/neoforged/neoforge/21.1.250/neoforge-21.1.250-installer.jar",
            installer,
        )
        subprocess.run(["java", "-jar", str(installer), "--installServer"], cwd=root, check=True, timeout=180)
        (root / "eula.txt").write_text("eula=true\n")
        (root / "user_jvm_args.txt").write_text("-Xmx2G\n")
        (root / "server.properties").write_text(
            "server-ip=127.0.0.1\nserver-port=0\nview-distance=2\nsimulation-distance=2\n"
            "level-type=minecraft:flat\ngenerate-structures=false\nspawn-protection=0\n"
        )
        (root / "mods").mkdir(exist_ok=True)
        shutil.copy2(jar, root / "mods" / jar.name)
        (root / "mods" / "flowing_fluids.jar").write_bytes(pinned(FLOWING_FLUIDS_URL, FLOWING_FLUIDS_SHA512))
        version, sha512 = layered_blocks_pin(Path(__file__).resolve().parent.parent)
        (root / "mods" / f"layeredslopes-{version}.jar").write_bytes(pinned(
            f"https://github.com/brooswit-minecraft/layered-blocks/releases/download/v{version}/layeredslopes-{version}.jar",
            sha512,
        ))
        print(f"Booting with Flowing Fluids 1.0.6 and Layered Blocks {version}", flush=True)
        boot(root, verify_smoke="--verify-smoke" in sys.argv)
        print("Production-jar startup check with every required mod passed", flush=True)
