"""CI-only isolated boot checks for the required Layered Blocks dependency.

Installs a clean NeoForge 21.1.250 dedicated server with only the built Dynamic Atmosphere jar
and its required mods, then:

1. Boots with Flowing Fluids and Layered Blocks (mod ID ``layeredslopes``) and checks that the
   exact layered-dirt states Dust deposits exist, floor and ceiling anchored.
2. Removes Layered Blocks, boots again, and requires NeoForge to refuse to start with a
   missing-dependency error that names ``layeredslopes``.

Usage: python3 scripts/boot-layered-blocks.py <dynamicatmosphere jar>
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

NEOFORGE_INSTALLER = (
    "https://maven.neoforged.net/releases/net/neoforged/neoforge/21.1.250/neoforge-21.1.250-installer.jar"
)
FLOWING_FLUIDS_URL = (
    "https://cdn.modrinth.com/data/s1I3BT95/versions/k37oVEnG/flowing_fluids-1.0.6-1.21-neoforge.jar"
)
FLOWING_FLUIDS_SHA512 = (
    "c903f5a9d67e860ef641869e54fe6d6a6ee0ae5285e754ac465160e63b15512453d374ead3d288fa9bb67c9050a6d6b8f2db7c1b7bc06e398a9a3969e9409c29"
)
READY = re.compile(r'Done \(.*For help, type "help"')
FORMATTING = re.compile("\u00a7.")
MISSING_LAYERED_BLOCKS = re.compile(
    r"requires.*\blayeredslopes\b|\blayeredslopes\b.*(not installed|missing)|missing.*\blayeredslopes\b",
    re.IGNORECASE,
)
# The states Dust writes. A flat world's surface is grass at Y=-61, so -60 is the floor spot
# and -55 hangs under the block placed at -54.
STATE_CHECKS = [
    ("setblock 0 -60 0 dynamicterrain:layered_dirt[layers=1,anchor=floor]", "Changed the block at 0, -60, 0"),
    ("setblock 0 -60 0 dynamicterrain:layered_dirt[layers=2,anchor=floor]", "Changed the block at 0, -60, 0"),
    ("setblock 0 -54 0 minecraft:stone", "Changed the block at 0, -54, 0"),
    ("setblock 0 -55 0 dynamicterrain:layered_dirt[layers=1,anchor=ceiling]", "Changed the block at 0, -55, 0"),
]


def layered_blocks_pin(repo_root):
    properties = {}
    for line in (repo_root / "gradle.properties").read_text().splitlines():
        if "=" in line and not line.lstrip().startswith("#"):
            key, value = line.split("=", 1)
            properties[key.strip()] = value.strip()
    return properties["layeredslopes_version"], properties["layeredslopes_sha512"]


def download(url, sha512):
    data = urllib.request.urlopen(url, timeout=120).read()
    actual = hashlib.sha512(data).hexdigest()
    if actual != sha512:
        raise RuntimeError(f"sha512 mismatch for {url}: {actual}")
    return data


class Server:
    def __init__(self, root):
        self.process = subprocess.Popen(
            ["bash", "run.sh", "nogui"], cwd=root, stdin=subprocess.PIPE,
            stdout=subprocess.PIPE, stderr=subprocess.STDOUT, text=True, start_new_session=True,
        )
        self.lines = queue.Queue()
        self.log = []
        threading.Thread(target=self._read, daemon=True).start()

    def _read(self):
        for line in self.process.stdout:
            print(line, end="", flush=True)
            clean = FORMATTING.sub("", line)
            self.log.append(clean)
            self.lines.put(clean)
        self.lines.put(None)

    def next_line(self, deadline):
        return self.lines.get(timeout=max(0.01, deadline - time.monotonic()))

    def send(self, command):
        self.process.stdin.write(command + "\n")
        self.process.stdin.flush()

    def stop(self):
        if self.process.poll() is None:
            os.killpg(self.process.pid, signal.SIGTERM)
            try:
                self.process.wait(timeout=10)
            except subprocess.TimeoutExpired:
                os.killpg(self.process.pid, signal.SIGKILL)
                self.process.wait()


def boot_with_layered_blocks(root):
    server = Server(root)
    try:
        deadline = time.monotonic() + 240
        while True:
            line = server.next_line(deadline)
            if line is None:
                raise RuntimeError("Server exited before reaching ready with Layered Blocks installed")
            if READY.search(line):
                break
        server.send("forceload add 0 0")
        for command, expected in STATE_CHECKS:
            server.send(command)
            deadline = time.monotonic() + 30
            while True:
                line = server.next_line(deadline)
                if line is None:
                    raise RuntimeError(f"Server exited while running: {command}")
                if expected in line:
                    print(f"Verified: {command}", flush=True)
                    break
        server.send("stop")
        if server.process.wait(timeout=60) != 0:
            raise RuntimeError("Server did not shut down cleanly")
    except queue.Empty:
        raise RuntimeError("Timed out during the boot with Layered Blocks installed") from None
    finally:
        server.stop()
    print("Booted with Layered Blocks and confirmed the layered-dirt states Dust writes", flush=True)


def boot_without_layered_blocks(root):
    server = Server(root)
    try:
        deadline = time.monotonic() + 240
        while True:
            try:
                line = server.next_line(deadline)
            except queue.Empty:
                break
            if line is None:
                break
            if READY.search(line):
                raise RuntimeError("Server started without its required Layered Blocks dependency")
    finally:
        server.stop()
    matches = [line.strip() for line in server.log if MISSING_LAYERED_BLOCKS.search(line)]
    if not matches:
        raise RuntimeError("Server did not report a missing-dependency error naming layeredslopes")
    print("Refused to start without Layered Blocks. Missing-dependency error:", flush=True)
    for line in matches[:5]:
        print(f"  {line}", flush=True)


def main():
    jar = Path(sys.argv[1]).resolve()
    repo_root = Path(__file__).resolve().parent.parent
    version, sha512 = layered_blocks_pin(repo_root)
    layered_blocks = download(
        f"https://github.com/brooswit-minecraft/layered-blocks/releases/download/v{version}/layeredslopes-{version}.jar",
        sha512,
    )
    flowing_fluids = download(FLOWING_FLUIDS_URL, FLOWING_FLUIDS_SHA512)
    with tempfile.TemporaryDirectory(prefix="atmosphere-layered-") as directory:
        root = Path(directory)
        installer = root / "installer.jar"
        urllib.request.urlretrieve(NEOFORGE_INSTALLER, installer)
        subprocess.run(["java", "-jar", str(installer), "--installServer"], cwd=root, check=True, timeout=300)
        (root / "eula.txt").write_text("eula=true\n")
        (root / "user_jvm_args.txt").write_text("-Xmx2G\n")
        (root / "server.properties").write_text(
            "server-ip=127.0.0.1\nserver-port=0\nview-distance=2\nsimulation-distance=2\n"
            "level-type=minecraft:flat\ngenerate-structures=false\nspawn-protection=0\n"
        )
        mods = root / "mods"
        mods.mkdir(exist_ok=True)
        shutil.copy2(jar, mods / jar.name)
        (mods / "flowing_fluids.jar").write_bytes(flowing_fluids)
        (mods / f"layeredslopes-{version}.jar").write_bytes(layered_blocks)
        print(f"Booting with Flowing Fluids 1.0.6 and Layered Blocks {version}", flush=True)
        boot_with_layered_blocks(root)
        (mods / f"layeredslopes-{version}.jar").unlink()
        print("Booting again without Layered Blocks", flush=True)
        boot_without_layered_blocks(root)
    print("Both Layered Blocks dependency boot checks passed", flush=True)


if __name__ == "__main__":
    main()
