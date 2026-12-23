from pathlib import Path
import sys
import tempfile
import unittest

sys.path.insert(0, str(Path(__file__).parent))
import modrinth_publishing  # noqa: E402


class ModrinthPublishingSettingTest(unittest.TestCase):
    def run_main(self, text, *argv):
        with tempfile.TemporaryDirectory() as tmp:
            path = Path(tmp) / "distribution.properties"
            path.write_text(text)
            return modrinth_publishing.main(list(argv), path)

    def test_checked_in_setting_disables_modrinth(self):
        self.assertFalse(modrinth_publishing.modrinth_enabled(modrinth_publishing.DEFAULT_FILE.read_text()))

    def test_enabled_and_disabled_are_the_only_values(self):
        self.assertTrue(modrinth_publishing.modrinth_enabled("modrinth_publishing=enabled\n"))
        self.assertFalse(modrinth_publishing.modrinth_enabled("# note\nmodrinth_publishing = disabled\n"))
        for bad in ("", "modrinth_publishing=\n", "modrinth_publishing=true\n", "modrinth_publishing=Enabled\n",
                    "# modrinth_publishing=enabled\n", "modrinth_publishing=enabled\nmodrinth_publishing=disabled\n"):
            with self.subTest(text=bad), self.assertRaises(SystemExit):
                modrinth_publishing.modrinth_enabled(bad)

    def test_mod_only_release_reports_the_setting(self):
        self.assertEqual(self.run_main("modrinth_publishing=disabled\n", "--mod-only", "true"), "enabled=false")
        self.assertEqual(self.run_main("modrinth_publishing=enabled\n", "--mod-only", "true"), "enabled=true")
        self.assertEqual(self.run_main("modrinth_publishing=enabled\n", "--mod-only", "false"), "enabled=true")

    def test_integrated_release_is_refused_while_disabled(self):
        with self.assertRaises(SystemExit) as refused:
            self.run_main("modrinth_publishing=disabled\n", "--mod-only", "false")
        self.assertIn("Integrated release refused", str(refused.exception))

    def test_require_enabled_refuses_while_disabled(self):
        with self.assertRaises(SystemExit):
            self.run_main("modrinth_publishing=disabled\n", "--require-enabled")
        self.assertEqual(self.run_main("modrinth_publishing=enabled\n", "--require-enabled"), "enabled=true")

    def test_unknown_arguments_fail(self):
        for argv in ([], ["--mod-only"], ["--mod-only", "yes"], ["--require-enabled", "x"]):
            with self.subTest(argv=argv), self.assertRaises(SystemExit):
                self.run_main("modrinth_publishing=enabled\n", *argv)


if __name__ == "__main__":
    unittest.main()
