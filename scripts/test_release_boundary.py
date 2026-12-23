"""Guard the mod-only workflow boundary without any live publication."""
from pathlib import Path
import re
import unittest


class ReleaseBoundaryTest(unittest.TestCase):
    def test_project_mutations_and_downstream_steps_require_integrated_mode(self):
        workflow = (Path(__file__).parents[1] / ".github/workflows/release.yml").read_text()
        steps = re.split(r"^      - ", workflow, flags=re.MULTILINE)[1:]
        guarded = (
            "Sync Modrinth description", "Sync current Modrinth environment and review state",
            "Determine sickos dispatch credential", "Mint sickos dispatch app token",
            "Build dynamic-atmosphere-released payload and dispatch to sickos",
        )
        for name in guarded:
            with self.subTest(step=name):
                step = next(s for s in steps if s.startswith("name: " + name + "\n"))
                condition = next(line for line in step.splitlines() if line.strip().startswith("if:"))
                self.assertIn("env.MOD_ONLY != 'true'", condition)

    def test_automatic_and_default_manual_runs_are_mod_only(self):
        workflow = (Path(__file__).parents[1] / ".github/workflows/release.yml").read_text()
        self.assertRegex(workflow, r"(?s)release_mode:.*?type: choice.*?default: mod-only")
        self.assertIn("github.event_name != 'workflow_dispatch' || inputs.release_mode != 'integrated'", workflow)

    def test_mod_only_keeps_artifact_verification(self):
        workflow = (Path(__file__).parents[1] / ".github/workflows/release.yml").read_text()
        for name in ("Build and test", "Verify production server boots with its required mods",
                     "Publish immutable GitHub release", "Verify Modrinth publish (authenticated read-back)"):
            step = workflow.split("- name: " + name + "\n", 1)[1].split("\n      - ", 1)[0]
            self.assertNotIn("MOD_ONLY", step)

    def test_modrinth_dependencies_come_from_the_published_jar(self):
        workflow = (Path(__file__).parents[1] / ".github/workflows/release.yml").read_text()
        publish = workflow.split("- name: Publish Modrinth version\n", 1)[1].split("\n      - ", 1)[0]
        self.assertIn('scripts/modrinth_dependencies.py "$jar"', publish)
        self.assertNotIn("--dependency s1I3BT95", publish)
        steps = workflow.split("\n      - ")
        names = [step.split("\n", 1)[0] for step in steps]
        self.assertLess(names.index("name: Check required dependencies are on Modrinth"),
                        names.index("name: Build and test"),
                        "the dependency check must stop a release before anything is built or published")

    def test_pull_request_checks_cannot_publish(self):
        ci = (Path(__file__).parents[1] / ".github/workflows/ci.yml").read_text()
        self.assertEqual(re.findall(r"^ *permissions:.*\n((?: +\S.*\n)+)", ci, flags=re.MULTILINE),
                         ["  contents: read\n"])
        for forbidden in ("secrets.", "secrets:", "github.token", "gh release", "rinth"):
            self.assertNotIn(forbidden, ci)


if __name__ == "__main__":
    unittest.main()
