"""Throwaway: runs only the weathering and wool part of scripts/boot-layered-blocks.py."""
import importlib.util
from pathlib import Path
import re
import shutil
import subprocess
import sys
import tempfile
import urllib.request

spec = importlib.util.spec_from_file_location("boot", "scripts/boot-layered-blocks.py")
boot = importlib.util.module_from_spec(spec)
spec.loader.exec_module(boot)
repo = Path.cwd()
jar = next(p for p in (repo / "forge/build/libs").glob("dynamicatmosphere-*.jar") if "sources" not in p.name)
fixture = next((repo / "forge/build/fixtures").glob("dynamicatmosphere-dust-fixture-*.jar"))
version, sha512 = boot.layered_blocks_pin(repo)
root = Path(tempfile.mkdtemp())
installer = root / "installer.jar"
urllib.request.urlretrieve(boot.NEOFORGE_INSTALLER, installer)
subprocess.run(["java", "-jar", str(installer), "--installServer"], cwd=root, check=True, timeout=300, stdout=subprocess.DEVNULL)
(root / "eula.txt").write_text("eula=true\n")
(root / "user_jvm_args.txt").write_text("-Xmx2G\n")
(root / "server.properties").write_text("server-ip=127.0.0.1\nserver-port=0\nview-distance=2\nsimulation-distance=2\n"
    "level-type=minecraft:flat\ngenerate-structures=false\nspawn-protection=0\n")
mods = root / "mods"
mods.mkdir()
shutil.copy2(jar, mods / jar.name)
(mods / "flowing_fluids.jar").write_bytes(boot.download(boot.FLOWING_FLUIDS_URL, boot.FLOWING_FLUIDS_SHA512))
(mods / f"layeredslopes-{version}.jar").write_bytes(boot.download(
    f"https://github.com/brooswit-minecraft/layered-blocks/releases/download/v{version}/layeredslopes-{version}.jar", sha512))
boot.boot_with_layered_blocks(root)  # writes the world and the config that the check then changes
shutil.copy2(fixture, mods / fixture.name)
try:
    with boot.own_world(root, boot.weathering_pack(jar)):
        boot.boot_weathers_blocks(root)
except RuntimeError as error:
    print("ANSWER", error, flush=True)
    if sys.argv[1] == "fixed":
        raise
    wanted = ("wool in land that is still loading", "wool swapped while another block replaces it",
              "wool of our color from somebody else", "wool of the old color from somebody else")
    sys.exit(0 if all(w in str(error) for w in wanted) and "15 cases" in str(error) else 1)
sys.exit(0 if sys.argv[1] == "fixed" else 1)
