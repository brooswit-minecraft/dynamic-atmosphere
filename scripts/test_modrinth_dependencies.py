"""Modrinth dependency listing follows the mod's own required dependencies."""
import importlib.util
from pathlib import Path
import tempfile
import unittest
import zipfile

_SPEC = importlib.util.spec_from_file_location(
    "modrinth_dependencies", Path(__file__).with_name("modrinth_dependencies.py"))
deps = importlib.util.module_from_spec(_SPEC)
_SPEC.loader.exec_module(deps)

SOURCE_TOML = Path(__file__).parents[1] / "forge/src/main/resources/META-INF/neoforge.mods.toml"


class ModrinthDependenciesTest(unittest.TestCase):
    def test_tracked_mods_toml_requires_flowing_fluids_and_layered_blocks(self):
        self.assertEqual(deps.required_mods(SOURCE_TOML.read_text()), ["flowing_fluids", "layeredslopes"])

    def test_publish_refuses_while_layered_blocks_has_no_modrinth_project(self):
        with self.assertRaises(SystemExit) as failure:
            deps.dependency_args(SOURCE_TOML.read_text(), {})
        self.assertIn("layeredslopes", str(failure.exception))
        self.assertIn("LAYERED_BLOCKS_MODRINTH_PROJECT_ID", str(failure.exception))

    def test_every_required_mod_is_listed_once_its_project_is_known(self):
        args = deps.dependency_args(SOURCE_TOML.read_text(), {"LAYERED_BLOCKS_MODRINTH_PROJECT_ID": "abcd1234"})
        self.assertEqual(args, ["--dependency", "s1I3BT95:required", "--dependency", "abcd1234:required"])

    def test_optional_and_platform_dependencies_are_not_listed(self):
        text = (
            '[[dependencies.dynamicatmosphere]]\nmodId="neoforge"\ntype="required"\n'
            '[[dependencies.dynamicatmosphere]]\nmodId="flowing_fluids"\ntype="required"\n'
            '[[dependencies.dynamicatmosphere]]\nmodId="create"\ntype="optional"\n'
        )
        self.assertEqual(deps.dependency_args(text, {}), ["--dependency", "s1I3BT95:required"])

    def test_reads_the_built_jar(self):
        with tempfile.TemporaryDirectory() as directory:
            jar = Path(directory) / "dynamicatmosphere-1.0.0.jar"
            with zipfile.ZipFile(jar, "w") as archive:
                archive.writestr("META-INF/neoforge.mods.toml", SOURCE_TOML.read_text())
            self.assertEqual(deps.mods_toml(jar), SOURCE_TOML.read_text())


if __name__ == "__main__":
    unittest.main()
