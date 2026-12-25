from pathlib import Path
import sys
import unittest

sys.path.insert(0, str(Path(__file__).parent))
import distribution  # noqa: E402
import install_notes  # noqa: E402

ROOT = Path(__file__).parents[1]


def built_toml():
    pin = next(line.split("=", 1)[1].strip() for line in (ROOT / "gradle.properties").read_text().splitlines()
               if line.startswith("layeredslopes_min_version="))
    text = (ROOT / "forge/src/main/resources/META-INF/neoforge.mods.toml").read_text()
    return text.replace("${layeredslopes_min_version}", pin), pin


class InstallNotesTest(unittest.TestCase):
    def test_notes_name_every_required_mod_with_its_official_download(self):
        text, pin = built_toml()
        notes = install_notes.install_notes(text, "9.9.9-alpha.1")
        self.assertIn("`dynamicatmosphere-9.9.9-alpha.1.jar` from the assets below", notes)
        self.assertIn(f"https://github.com/brooswit-minecraft/layered-blocks/releases/tag/v{pin}", notes)
        self.assertIn(f"`layeredslopes-{pin}.jar`", notes)
        self.assertIn("Flowing Fluids 1.0.6 or newer", notes)
        self.assertIn("sha512sum -c dynamicatmosphere-9.9.9-alpha.1.jar.sha512", notes)
        self.assertIn("server and of every client", notes)

    def test_other_sites_get_the_notes_without_these_steps(self):
        notes = "category: patch\n\n- a thing\n" + install_notes.install_notes(built_toml()[0], "1.3.0-alpha.1")
        self.assertEqual(distribution.release_notes({"body": notes}, "1.3.0-alpha.1"), "- a thing")

    def test_unknown_required_mod_fails_instead_of_being_left_out(self):
        text, _ = built_toml()
        text += '\n[[dependencies.dynamicatmosphere]]\nmodId="mystery"\ntype="required"\nversionRange="[1,)"\n'
        with self.assertRaises(SystemExit):
            install_notes.install_notes(text, "1.0.0")

    def test_minimum_needs_an_open_ended_range(self):
        self.assertEqual(install_notes.minimum("[1.0.6,)"), "1.0.6")
        with self.assertRaises(SystemExit):
            install_notes.minimum("[1.0,2.0)")


if __name__ == "__main__":
    unittest.main()
