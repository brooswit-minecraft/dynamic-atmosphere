"""Log matching in the production-jar startup check; no Minecraft server is started."""
import importlib.util
from pathlib import Path
import tempfile
import unittest

_SPEC = importlib.util.spec_from_file_location("smoke_server", Path(__file__).with_name("smoke-server.py"))
smoke = importlib.util.module_from_spec(_SPEC)
_SPEC.loader.exec_module(smoke)

# NeoForge 21.1.250 wording, with the mod under test swapped in.
REFUSED = [
    "[main/FATAL] [ne.ne.fm.ModLoader/CORE]: Error during pre-loading phase: "
    "Mod \u00a7edynamicatmosphere\u00a7r requires \u00a76flowing_fluids\u00a7r \u00a7o1.0.6 or above\u00a7r\n",
    "Currently, \u00a76flowing_fluids\u00a7r is\u00a7o not installed\n",
]
READY = '[Server thread/INFO] [minecraft/DedicatedServer]: Done (3.2s)! For help, type "help"\n'


class MissingDependencyTest(unittest.TestCase):
    def test_recognises_the_missing_required_mod(self):
        self.assertIn("requires flowing_fluids 1.0.6 or above",
                      smoke.missing_dependency_error(REFUSED, "flowing_fluids"))

    def test_other_failures_do_not_count(self):
        for log in ([], ["java.lang.OutOfMemoryError\n"], REFUSED[:1], REFUSED[1:],
                    [line.replace("flowing_fluids", "layeredslopes") for line in REFUSED]):
            with self.subTest(log=log):
                self.assertIsNone(smoke.missing_dependency_error(log, "flowing_fluids"))


class RefusedBootTest(unittest.TestCase):
    """Runs the boot check against a stand-in run.sh that prints a canned log."""

    def refuse(self, lines, code):
        with tempfile.TemporaryDirectory() as directory:
            root = Path(directory)
            (root / "log.txt").write_text("".join(lines))
            (root / "run.sh").write_text(f"cat log.txt\nexit {code}\n")
            smoke.boot_refuses_without(root, "flowing_fluids")

    def test_refusal_passes(self):
        self.refuse(REFUSED, 1)

    def test_a_server_that_starts_fails_the_check(self):
        with self.assertRaisesRegex(RuntimeError, "started without its required dependency"):
            self.refuse([READY], 0)

    def test_an_unrelated_crash_fails_the_check(self):
        with self.assertRaisesRegex(RuntimeError, "not with a missing-dependency error"):
            self.refuse(["java.lang.OutOfMemoryError\n"], 1)


if __name__ == "__main__":
    unittest.main()
