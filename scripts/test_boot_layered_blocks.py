"""Pure helpers of the disposable Layered Blocks boot check; no server is started."""
import importlib.util
import json
from pathlib import Path
import re
import tempfile
import unittest
import zipfile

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

    def packed(self, pack):
        shipped = Path(__file__).resolve().parent.parent / "forge/src/main/resources"
        with tempfile.TemporaryDirectory() as directory:
            jar = Path(directory) / "mod.jar"
            with zipfile.ZipFile(jar, "w") as archive:
                for path in shipped.glob("data/*/atmosphere/**/*.json"):
                    archive.write(path, path.relative_to(shipped).as_posix())
            return pack(jar), shipped

    def test_the_weathering_pack_only_quickens_the_shipped_rules(self):
        files, shipped = self.packed(boot.weathering_pack)
        folder = "data/dynamicatmosphere/atmosphere/atmosphere_to_block/"
        pairs = {}
        for rule in boot.WEATHERING_RULES:
            quick = files.pop(f"{folder}{rule}.json")
            original = json.loads((shipped / f"{folder}{rule}.json").read_text())
            pairs[rule] = [pair["replace"] for pair in (original, *original.get("also_convert", []))]
            self.assertEqual({**quick, "chance_per_check": 0.05, "check_interval_ticks": 1200}, original)
        for rule in boot.SNOW_RULES:
            name = f"{folder}{rule}.json"
            self.assertEqual(files.pop(name), {**json.loads((shipped / name).read_text()), "chance_per_check": 1})
        name = f"data/dynamicatmosphere/atmosphere/block_to_atmosphere/{boot.SNOW_SOURCE}.json"
        self.assertEqual(files.pop(name), {**json.loads((shipped / name).read_text()), "chance_per_check": 1})
        self.assertTrue(files)
        self.assertTrue(all(content == {"enabled": False} for content in files.values()))
        self.assertIn(f"{folder}cold_water.json", files)

        def states(blocks):
            layered = sum(block.startswith("dynamicterrain:") for block in blocks)
            return len(blocks) - layered + layered * 32
        old = pairs["vapor_moss"] + pairs["smoke_cracks"]
        dry = pairs["dust_covers_grass"] + pairs["dust_smooths_stone"]
        mud = pairs["dust_mud"]
        self.assertEqual(boot.WEATHERING_CONVERTED, states(old) + states(dry) + states(mud) + 2 + len(mud))
        self.assertEqual(boot.WEATHERING_UNCHANGED, len(old) * 5 + len(dry + mud) * 4 + 2 + 11 + 1 + 18 + 4)

    def test_the_weathering_pack_leaves_on_the_rules_the_flower_and_wool_checks_read(self):
        files, shipped = self.packed(boot.weathering_pack)
        fixtures = shipped.parent.parent / "dustFixture/java"
        rules = {rule for name in ("FlowerFixture", "WoolFixture") for path in fixtures.rglob(f"{name}.java")
                 for rule in re.findall(r'shipped\(level, "([\w/]+)"\)', path.read_text())}
        self.assertEqual(len(rules), 4)
        for rule in rules:
            self.assertNotIn(f"data/dynamicatmosphere/atmosphere/{rule}.json", files)

    def test_the_layers_pack_only_quickens_the_shipped_layer_rules(self):
        files, shipped = self.packed(boot.layers_pack)
        quick = {Path(name).stem: name for name, content in files.items() if content != {"enabled": False}}
        self.assertEqual(set(quick), set(boot.LAYER_RULES))
        for name in quick.values():
            original = json.loads((shipped / name).read_text())
            self.assertEqual(files[name], {**original, "chance_per_check": 1, "check_interval_ticks": 40})
        self.assertTrue(set(boot.GLOW_RULES).isdisjoint(Path(name).stem for name in files))
        self.assertIn("data/dynamicatmosphere/atmosphere/living_entity_to_atmosphere/slime_slime.json", files)

    def test_the_natural_pack_keeps_every_source_of_either_glowing_gas(self):
        files, shipped = self.packed(boot.natural_pack)
        quick = [name for name, content in files.items() if content != {"enabled": False}]
        self.assertEqual([Path(name).stem for name in quick], ["glowstone_emits_layers"])
        for path in shipped.glob("data/*/atmosphere/*/*.json"):
            if path.parent.name.endswith("_to_atmosphere") and "glowstone" in path.read_text():
                self.assertIs(json.loads(path.read_text()).get("takes_layer"), True, path.name)
        off = {Path(name).stem for name in files} - {Path(name).stem for name in quick}
        self.assertTrue(off.isdisjoint({"shroomlights", "nether_glow_growth", "lightning_strike_glow_gas", "glow_settles"}))
        self.assertLessEqual({*boot.GLOW_RULES, "nether_gases"} & {path.stem for path in shipped.glob("data/*/atmosphere/*/*.json")}, off)

    def test_natural_glowstone_must_add_up_exactly(self):
        made = boot.NATURAL_LEAST
        good = (256, 0, made, 640, made, 28, 0)
        boot.require_natural(good, made)
        for state in ((255, *good[1:]), (256, 1, *good[2:]), (256, 0, made, 0, *good[4:]), (*good[:4], made + 37, 28, 0), (*good[:4], made - 1, 28, 0),
                      (*good[:5], 0, 0), (*good[:6], 1)):
            with self.subTest(state=state), self.assertRaises(RuntimeError):
                boot.require_natural(state, made)
        with self.assertRaises(RuntimeError):
            boot.require_natural((256, 0, made - 1, 640, made - 1, 28, 0), made - 1)

    def test_natural_seed_only_overrides_that_world_and_restores_on_failure(self):
        for previous in (None, "", "42"):
            with self.subTest(previous=previous), tempfile.TemporaryDirectory() as directory:
                root = Path(directory)
                path = root / "server.properties"
                before = "level-type=minecraft:flat\nserver-port=0\n"
                if previous is not None:
                    before += f"level-seed={previous}\n"
                path.write_text(before)
                with self.assertRaisesRegex(RuntimeError, "fixture failed"):
                    with boot.natural_world_seed(root):
                        actual = path.read_text()
                        self.assertIn("level-seed=123456789\n", actual)
                        self.assertEqual(actual.count("level-seed="), 1)
                        # Server may rewrite an unrelated property while this world runs.
                        path.write_text(actual.replace("server-port=0", "server-port=1"))
                        raise RuntimeError("fixture failed")
                self.assertEqual(path.read_text(), before.replace("server-port=0", "server-port=1"))
                with boot.natural_world_seed(root):
                    self.assertIn("level-seed=123456789\n", path.read_text())
                self.assertEqual(path.read_text(), before.replace("server-port=0", "server-port=1"))

    def test_the_overfull_pack_switches_off_only_sources_and_dust_rules(self):
        files, shipped = self.packed(boot.overfull_pack)
        self.assertTrue(all(content == {"enabled": False} for content in files.values()))
        self.assertLessEqual(set(boot.DUST_RULES), {Path(name).stem for name in files})
        for name in files:
            self.assertTrue(name.split("/")[-2].endswith("_to_atmosphere")
                            or json.loads((shipped / name).read_text())["material"] == "dynamicatmosphere:dust")

    def test_the_drops_pack_leaves_no_source_or_use_of_gas(self):
        files, shipped = self.packed(boot.drops_pack)
        self.assertTrue(all(content == {"enabled": False} for content in files.values()))
        self.assertIn("data/dynamicatmosphere/atmosphere/atmosphere_to_block/cold_water.json", files)
        self.assertGreater(len({name.split("/")[-2] for name in files}), 2)

    def test_drop_results_must_be_complete(self):
        report = boot.DROPS_REPORT.search("[Server thread/INFO]: Drop step nether-landed: moved=0, loaded=12, problems=0")
        self.assertEqual(report.groups(), ("0", "12", "0"))
        boot.require_drops("hang", (8, 0, 0), 8)
        boot.require_drops("restarted", (0, 12, 0), 0, 12)
        for counts, moved, loaded in (((0, 0, 1), 0, None), ((7, 0, 0), 8, None), ((0, 11, 0), 0, 12)):
            with self.subTest(counts=counts), self.assertRaises(RuntimeError):
                boot.require_drops("step", counts, moved, loaded)

    def test_weathering_results_must_be_complete(self):
        good = (boot.WEATHERING_CONVERTED, boot.WEATHERING_SETTLED, boot.WEATHERING_UNCHANGED,
                boot.WEATHERING_REFUSED, 24, 0)
        boot.require_weathered(good, 10)
        for index, value in enumerate((0, 0, 0, 0, 9, 1)):
            with self.subTest(index=index), self.assertRaises(RuntimeError):
                boot.require_weathered(good[:index] + (value,) + good[index + 1:], 10)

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
            world.write_text("[runtime]\n\tsimulationIntervalTicks = 200\n"
                             "\tgameplayIntervalTicks = 800\n[dust]\n\tgravelChance = 0.0625\n"
                             "\tdissipationChance = 0.015625\n")
            boot.override_server_config(root, boot.CONFIG_OVERRIDES)
            global_file = root / "config" / "dynamicatmosphere-server.toml"
            self.assertFalse(world.exists())
            self.assertIn("gravelChance = 1.0", global_file.read_text())

    def test_a_file_without_a_version_marker_is_written_as_it_is(self):
        # The mod keeps its config version beside the file now, so no marker is added.
        with tempfile.TemporaryDirectory() as directory:
            root = Path(directory)
            global_file = root / "config" / "dynamicatmosphere-server.toml"
            global_file.parent.mkdir()
            global_file.write_text("[runtime]\n\tsimulationIntervalTicks = 200\n\tgameplayIntervalTicks = 800\n"
                                   "[dust]\n\tgravelChance = 0.0625\n\tdissipationChance = 0.015625\n")
            boot.override_server_config(root, boot.CONFIG_OVERRIDES)
            text = global_file.read_text()
            self.assertNotIn("configVersion", text)
            self.assertTrue(text.startswith("[runtime]\n"))
            self.assertIn("gravelChance = 1.0", text)

    def test_config_value_reads_a_section_key(self):
        with tempfile.TemporaryDirectory() as directory:
            path = Path(directory) / "server.toml"
            path.write_text("[runtime]\n\tgameplayIntervalTicks = 20\n[smoke]\n\tdissipationChance = 0.15\n"
                            "[dust]\n\t#comment\n\tdissipationChance = 0.0\n")
            self.assertEqual(boot.config_value(path, "dust", "dissipationChance"), "0.0")
            self.assertEqual(boot.config_value(path, "smoke", "dissipationChance"), "0.15")
            self.assertEqual(boot.config_value(path, "runtime", "gameplayIntervalTicks"), "20")
            self.assertIsNone(boot.config_value(path, "dust", "gravelChance"))

    def test_every_override_is_a_literal_toml_value_config_value_can_compare(self):
        for section, keys in boot.CONFIG_OVERRIDES.items():
            for key, value in keys.items():
                with self.subTest(key=f"{section}.{key}"):
                    self.assertRegex(value, r"^-?[0-9.]+$")


if __name__ == "__main__":
    unittest.main()
