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
                     "Publish immutable GitHub release", "Verify GitHub release assets (read-back)",
                     "Verify Modrinth publish (authenticated read-back)"):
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

    def test_every_modrinth_step_requires_modrinth_publishing_enabled(self):
        workflow = (Path(__file__).parents[1] / ".github/workflows/release.yml").read_text()
        steps = re.split(r"^      - ", workflow, flags=re.MULTILINE)[1:]
        gated = 0
        for step in steps:
            name = step.splitlines()[0]
            # These three only read or report the setting; the last two are checked below.
            if name in ("name: Read Modrinth publishing setting", "name: Record that Modrinth publishing is disabled",
                        "name: Record mod-only publication boundary"):
                continue
            body = "\n".join(line for line in step.splitlines() if not line.strip().startswith("#"))
            if any(word in body for word in ("rinth", "MODRINTH", "modrinth", "sickos", "setup-bun")):
                with self.subTest(step=name):
                    condition = next(line for line in step.splitlines() if line.strip().startswith("if:"))
                    self.assertIn("steps.modrinth_setting.outputs.enabled == 'true'", condition)
                    gated += 1
        self.assertGreaterEqual(gated, 10)

    def test_modrinth_setting_is_read_before_anything_is_built_or_published(self):
        workflow = (Path(__file__).parents[1] / ".github/workflows/release.yml").read_text()
        names = [step.split("\n", 1)[0] for step in workflow.split("\n      - ")]
        setting = names.index("name: Read Modrinth publishing setting")
        self.assertLess(setting, names.index("name: Resolve fragment release or immutable retry"))
        step = workflow.split("- name: Read Modrinth publishing setting\n", 1)[1].split("\n      - ", 1)[0]
        self.assertNotIn("if:", step)
        self.assertIn('scripts/modrinth_publishing.py --mod-only "$MOD_ONLY"', step)

    def test_disabled_modrinth_is_reported_and_never_claimed(self):
        workflow = (Path(__file__).parents[1] / ".github/workflows/release.yml").read_text()
        notice = workflow.split("- name: Record that Modrinth publishing is disabled\n", 1)[1].split("\n      - ", 1)[0]
        self.assertIn("steps.modrinth_setting.outputs.enabled != 'true'", notice)
        self.assertIn("::warning", notice)
        self.assertIn("GITHUB_STEP_SUMMARY", notice)
        boundary = workflow.split("- name: Record mod-only publication boundary\n", 1)[1]
        claim, otherwise = boundary.split("else", 1)
        self.assertIn('if [ "$MODRINTH_ENABLED" = true ]', claim)
        self.assertIn("Modrinth artifacts verified", claim)
        self.assertNotIn("Modrinth artifacts verified", otherwise)
        self.assertIn("nothing was published to Modrinth", otherwise)

    def test_github_release_carries_and_reads_back_a_checksum(self):
        workflow = (Path(__file__).parents[1] / ".github/workflows/release.yml").read_text()
        publish = workflow.split("- name: Publish immutable GitHub release\n", 1)[1].split("\n      - ", 1)[0]
        self.assertIn('gh release create "v$VERSION" "$jar" "$jar.sha512"', publish)
        readback = workflow.split("- name: Verify GitHub release assets (read-back)\n", 1)[1].split("\n      - ", 1)[0]
        self.assertIn('cmp "$dir/$name" "forge/build/libs/$name"', readback)
        self.assertIn('sha512sum -c "$name.sha512"', readback)
        self.assertIn("exit 1", readback)
        names = [step.split("\n", 1)[0] for step in workflow.split("\n      - ")]
        self.assertLess(names.index("name: Add installation steps to release notes"),
                        names.index("name: Publish immutable GitHub release"))
        self.assertLess(names.index("name: Publish immutable GitHub release"),
                        names.index("name: Verify GitHub release assets (read-back)"))

    def test_draft_create_refuses_a_live_create_while_disabled(self):
        workflow = (Path(__file__).parents[1] / ".github/workflows/modrinth-draft-create.yml").read_text()
        live = workflow.split("- name: LIVE project create", 1)[1]
        self.assertLess(live.index("scripts/modrinth_publishing.py --require-enabled"), live.index("bunx"))

    def test_pull_request_checks_cannot_publish(self):
        ci = (Path(__file__).parents[1] / ".github/workflows/ci.yml").read_text()
        self.assertEqual(re.findall(r"^ *permissions:.*\n((?: +\S.*\n)+)", ci, flags=re.MULTILINE),
                         ["  contents: read\n"])
        for forbidden in ("secrets.", "secrets:", "github.token", "gh release", "rinth"):
            self.assertNotIn(forbidden, ci)


if __name__ == "__main__":
    unittest.main()
