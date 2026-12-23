"""Pure helpers of the disposable Layered Blocks boot check; no server is started."""
import importlib.util
from pathlib import Path
import tempfile
import unittest

_SPEC = importlib.util.spec_from_file_location(
    "boot_layered_blocks", Path(__file__).with_name("boot-layered-blocks.py"))
boot = importlib.util.module_from_spec(_SPEC)
_SPEC.loader.exec_module(boot)


class BootLayeredBlocksTest(unittest.TestCase):
    def test_deposit_cost_matches_the_mod(self):
        self.assertEqual(boot.deposit_cost(614), 153)
        self.assertEqual(boot.deposit_cost(3), 1)

    def test_target_is_overfull_and_one_deposit_ends_it(self):
        for capacity in (8, 64, 512):
            target = boot.overfull_target(capacity)
            self.assertGreater(target, capacity)
            self.assertLessEqual(target - boot.deposit_cost(target), capacity)

    def test_config_overrides_only_touch_their_own_sections(self):
        text = (
            "configVersion = 6\n[runtime]\n\tsimulationIntervalTicks = 200\n\tgameplayIntervalTicks = 800\n"
            "[smoke]\n\tdissipationChance = 0.15625\n"
            "[dust]\n\t#comment\n\tgravelChance = 0.0625\n\tdissipationChance = 0.015625\n"
        )
        with tempfile.TemporaryDirectory() as directory:
            path = Path(directory) / "server.toml"
            path.write_text(text)
            boot.apply_config_overrides(path, boot.CONFIG_OVERRIDES)
            result = path.read_text()
        self.assertIn("[smoke]\n\tdissipationChance = 0.15625\n", result)
        self.assertIn("\tgravelChance = 1.0\n\tdissipationChance = 0.0\n", result)
        self.assertIn("\tsimulationIntervalTicks = 20\n\tgameplayIntervalTicks = 20\n", result)

    def test_both_fixture_jars_are_required(self):
        jars = boot.parse_args(["da.jar", "--dust-fixture", "dust.jar", "--qa-fixture", "qa.jar"])
        self.assertEqual([jar.name for jar in jars], ["da.jar", "dust.jar", "qa.jar"])
        for argv in ([], ["da.jar"], ["da.jar", "fixture.jar"], ["da.jar", "--dust-fixture", "dust.jar"],
                     ["da.jar", "--dust-fixture", "dust.jar", "--qa-fixture"]):
            with self.subTest(argv=argv), self.assertRaises(SystemExit):
                boot.parse_args(argv)

    def test_the_item_measurement_line_is_read(self):
        line = ("[Server thread/INFO]:   minecraft:item #12 [loose]: moved (-1.25, -0.87, 0.00), "
                "1.25 along the QA crosswind, pushed 58 ticks")
        self.assertEqual(boot.ENTITY_MEASURE.search(line).groups(), ("-1.25", "0.00", "58"))

    def test_no_shipped_command_is_listed_as_test_only(self):
        supported = {command for command, _ in boot.SUPPORTED_COMMANDS}
        self.assertFalse(supported & set(boot.TEST_ONLY_COMMANDS))
        self.assertFalse(any("confirm" in command for command in supported))

    def test_missing_config_key_fails_loudly(self):
        with tempfile.TemporaryDirectory() as directory:
            path = Path(directory) / "server.toml"
            path.write_text("[dust]\n\tgravelChance = 0.0625\n")
            with self.assertRaises(RuntimeError):
                boot.apply_config_overrides(path, boot.CONFIG_OVERRIDES)

    def test_full_config_is_edited_globally_and_the_world_override_removed(self):
        with tempfile.TemporaryDirectory() as directory:
            root = Path(directory)
            world = root / "world" / "serverconfig" / "dynamicatmosphere-server.toml"
            world.parent.mkdir(parents=True)
            world.write_text("configVersion = 6\n")
            global_file = root / "config" / "dynamicatmosphere-server.toml"
            global_file.parent.mkdir()
            global_file.write_text("configVersion = 6\n[runtime]\n\tsimulationIntervalTicks = 200\n"
                                   "\tgameplayIntervalTicks = 800\n[dust]\n\tgravelChance = 0.0625\n"
                                   "\tdissipationChance = 0.015625\n")
            boot.override_server_config(root, boot.CONFIG_OVERRIDES)
            self.assertFalse(world.exists())
            self.assertIn("gravelChance = 1.0", global_file.read_text())

    def test_a_full_world_file_is_moved_to_the_global_config(self):
        with tempfile.TemporaryDirectory() as directory:
            root = Path(directory)
            world = root / "world" / "serverconfig" / "dynamicatmosphere-server.toml"
            world.parent.mkdir(parents=True)
            world.write_text("configVersion = 6\n[runtime]\n\tsimulationIntervalTicks = 200\n"
                             "\tgameplayIntervalTicks = 800\n[dust]\n\tgravelChance = 0.0625\n"
                             "\tdissipationChance = 0.015625\n")
            boot.override_server_config(root, boot.CONFIG_OVERRIDES)
            global_file = root / "config" / "dynamicatmosphere-server.toml"
            self.assertFalse(world.exists())
            self.assertTrue(global_file.read_text().startswith("configVersion = 6\n"))
            self.assertIn("gravelChance = 1.0", global_file.read_text())

    def test_version_marker_survives_when_the_full_file_lost_it(self):
        # NeoForge's correction drops configVersion from the full file; without it the mod resets
        # the config to defaults and the overrides never apply.
        with tempfile.TemporaryDirectory() as directory:
            root = Path(directory)
            world = root / "world" / "serverconfig" / "dynamicatmosphere-server.toml"
            world.parent.mkdir(parents=True)
            world.write_text("configVersion = 6\n")
            global_file = root / "config" / "dynamicatmosphere-server.toml"
            global_file.parent.mkdir()
            global_file.write_text("[runtime]\n\tsimulationIntervalTicks = 200\n\tgameplayIntervalTicks = 800\n"
                                   "[dust]\n\tgravelChance = 0.0625\n\tdissipationChance = 0.015625\n")
            boot.override_server_config(root, boot.CONFIG_OVERRIDES)
            self.assertTrue(global_file.read_text().startswith("configVersion = 6\n"))
            self.assertIn("gravelChance = 1.0", global_file.read_text())

    def test_missing_version_marker_everywhere_fails(self):
        with self.assertRaises(RuntimeError):
            boot.with_config_version("[dust]\n\tgravelChance = 1.0\n", ["[dust]\n"])


if __name__ == "__main__":
    unittest.main()
