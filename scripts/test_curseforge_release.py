import hashlib
import io
import json
import sys
import tempfile
import unittest
import zipfile
from pathlib import Path
from unittest import mock
from urllib.error import HTTPError, URLError

sys.path.insert(0, str(Path(__file__).parent))
import curseforge_release as cr  # noqa: E402
import install_notes  # noqa: E402

ROOT = Path(__file__).resolve().parents[1]
OFF = "curseforge_publishing=disabled\ncurseforge_project_id=\ncurseforge_project_slug=\n"
ON = "curseforge_publishing=enabled\ncurseforge_project_id=1234\ncurseforge_project_slug=some-mod\n"
VERSIONS = [{"id": n, "gameVersionTypeID": 1, "name": name, "slug": name}
            for n, name in enumerate(cr.GAME_VERSION_NAMES)]


REQUIRED = """[[dependencies.dynamicatmosphere]]
modId="flowing_fluids"
type="required"
versionRange="[1.0.6,)"
[[dependencies.dynamicatmosphere]]
modId="layeredslopes"
type="required"
versionRange="[0.7.0,)"
"""
# Both required mods verified. 999 stands in for the Layered Blocks project, which doesn't exist yet.
PROJECTS = {**cr.CURSEFORGE_PROJECTS, "layeredslopes": ("layered-blocks", 999)}
NOTES = ("category: minor\n\n# 1.3.0-alpha.1\n\n### Fixed\n- a thing\n\n## Installation\n\n"
         "To install by hand from this release's GitHub assets, ...\n")


def make_jar(version="1.3.0-alpha.1", mod="dynamicatmosphere", minecraft="[1.21.1]", extra=REQUIRED):
    toml = f'''[[mods]]
modId="{mod}"
version="{version}"
[[dependencies.{mod}]]
modId="neoforge"
type="required"
versionRange="[21.1.0,)"
[[dependencies.{mod}]]
modId="minecraft"
type="required"
versionRange="{minecraft}"
{extra}'''
    out = io.BytesIO()
    with zipfile.ZipFile(out, "w") as archive:
        archive.writestr("META-INF/neoforge.mods.toml", toml)
    return out.getvalue()


def make_release(jar, version="1.3.0-alpha.1", **overrides):
    value = {"tag_name": f"v{version}", "draft": False, "prerelease": True, "body": NOTES,
             "assets": [{"name": f"dynamicatmosphere-{version}.jar",
                         "digest": "sha256:" + hashlib.sha256(jar).hexdigest()}]}
    value.update(overrides)
    return value


class Response(io.BytesIO):
    def __init__(self, body, status=200):
        super().__init__(body)
        self.status = status


class FakeCurseForge:
    def __init__(self, answer=b'{"id": 20402}', status=200, versions=VERSIONS):
        self.answer, self.status, self.versions, self.requests = answer, status, versions, []

    def __call__(self, request, timeout=None):
        self.requests.append(request)
        if request.get_method() == "GET":
            return Response(json.dumps(self.versions).encode())
        if isinstance(self.answer, Exception):
            raise self.answer
        return Response(self.answer, self.status)

    @property
    def uploads(self):
        return [r for r in self.requests if r.get_method() == "POST"]


class Base(unittest.TestCase):
    def setUp(self):
        folder = tempfile.TemporaryDirectory()
        self.addCleanup(folder.cleanup)
        self.dir = Path(folder.name)
        self.jar = make_jar()

    def write(self, release=None, jar=None, version="1.3.0-alpha.1", settings=OFF):
        jar = self.jar if jar is None else jar
        (self.dir / f"dynamicatmosphere-{version}.jar").write_bytes(jar)
        (self.dir / "release.json").write_text(json.dumps(release or make_release(jar, version)))
        (self.dir / "settings").write_text(settings)

    def run_main(self, command, fetch, **environ):
        environ = {"VERSION": "1.3.0-alpha.1", **environ}
        with mock.patch("sys.stdout", new_callable=io.StringIO) as out:
            cr.main([command, str(self.dir / "release.json"), str(self.dir)], environ, self.dir / "settings", fetch)
        return out.getvalue()

    def approved(self, **extra):
        return {"APPROVED_SHA256": hashlib.sha256(self.jar).hexdigest(), "CURSEFORGE_TOKEN": "t", **extra}

    def assertStops(self, words, call, *args, **kwargs):
        with self.assertRaises(SystemExit) as stopped:
            call(*args, **kwargs)
        self.assertIn(words, str(stopped.exception.code))


class SettingsTest(Base):
    def test_checked_in_settings_are_off_with_no_project(self):
        settings = cr.read_settings((ROOT / "distribution.properties").read_text())
        self.assertEqual(settings, {"enabled": False, "project": "", "slug": ""})

    def test_enabled_needs_both_project_values(self):
        self.assertEqual(cr.read_settings(ON), {"enabled": True, "project": "1234", "slug": "some-mod"})
        self.assertStops("without both", cr.read_settings, ON.replace("1234", ""))
        self.assertStops("without both", cr.read_settings, ON.replace("some-mod", ""))

    def test_unclear_settings_stop(self):
        for text in ("", OFF + "curseforge_publishing=enabled\n", OFF.replace("disabled", "true"),
                     ON.replace("1234", "0"), ON.replace("1234", "12/../9"), ON.replace("some-mod", "Some Mod")):
            with self.subTest(text=text), self.assertRaises(SystemExit):
                cr.read_settings(text)


class ReleaseTypeTest(Base):
    def test_kept_from_github(self):
        self.assertEqual(cr.release_type(False, "0.8.0"), "release")
        self.assertEqual(cr.release_type(True, "0.8.0"), "beta")
        self.assertEqual(cr.release_type(True, "0.8.0-beta.1"), "beta")
        self.assertEqual(cr.release_type(True, "1.3.0-alpha.1"), "alpha")

    def test_prerelease_version_marked_as_full_release_stops(self):
        self.assertStops("prerelease version", cr.release_type, False, "1.3.0-alpha.1")


class CheckReleaseTest(Base):
    def test_exact_asset_passes(self):
        self.write()
        self.assertEqual(cr.check_release(make_release(self.jar), "1.3.0-alpha.1", self.dir), self.jar)

    def test_other_bytes_stop(self):
        self.write(jar=self.jar + b"x")
        self.assertStops("not the file GitHub published", cr.check_release, make_release(self.jar), "1.3.0-alpha.1", self.dir)

    def test_missing_digest_draft_wrong_tag_and_missing_jar_stop(self):
        self.write()
        no_digest = make_release(self.jar, assets=[{"name": "dynamicatmosphere-1.3.0-alpha.1.jar"}])
        for release in (no_digest, make_release(self.jar, draft=True), make_release(self.jar, tag_name="v0.7.0"),
                        make_release(self.jar, assets=[]), make_release(self.jar, prerelease=None)):
            with self.subTest(release=release), self.assertRaises(SystemExit):
                cr.check_release(release, "1.3.0-alpha.1", self.dir)

    def test_published_sha512_file_must_match(self):
        self.write()
        release = make_release(self.jar)
        release["assets"].append({"name": "dynamicatmosphere-1.3.0-alpha.1.jar.sha512"})
        checksum = self.dir / "dynamicatmosphere-1.3.0-alpha.1.jar.sha512"
        checksum.write_text(hashlib.sha512(self.jar).hexdigest() + "  dynamicatmosphere-1.3.0-alpha.1.jar\n")
        cr.check_release(release, "1.3.0-alpha.1", self.dir)
        checksum.write_text("0" * 128 + "  dynamicatmosphere-1.3.0-alpha.1.jar\n")
        self.assertStops(".sha512", cr.check_release, release, "1.3.0-alpha.1", self.dir)


class CheckJarTest(Base):
    def test_names_both_required_mods(self):
        found = cr.check_jar(self.jar, "1.3.0-alpha.1")
        self.assertEqual([(d["modId"], d["type"]) for d in found],
                         [("flowing_fluids", "required"), ("layeredslopes", "required")])

    def test_wrong_identity_or_minecraft_stops(self):
        for jar in (make_jar(version="0.7.0"), make_jar(mod="other"), make_jar(minecraft="[1.21,1.22)"), b"no zip"):
            with self.subTest(), self.assertRaises(SystemExit):
                cr.check_jar(jar, "1.3.0-alpha.1")

    def test_relations_come_from_the_jar(self):
        extra = ('[[dependencies.dynamicatmosphere]]\nmodId="base"\ntype="required"\n'
                 '[[dependencies.dynamicatmosphere]]\nmodId="nice"\ntype="optional"\n')
        found = cr.check_jar(make_jar(extra=extra), "1.3.0-alpha.1")
        base = {"slug": "base-mod", "projectID": 7, "type": "requiredDependency"}
        nice = {"slug": "nice-mod", "projectID": 8, "type": "optionalDependency"}
        self.assertEqual(cr.relations(found, {"base": ("base-mod", 7), "nice": ("nice-mod", 8)}), ([base, nice], []))
        self.assertEqual(cr.relations(found, {"base": ("base-mod", 7)}), ([base], ["nice"]))
        self.assertStops("dependency type", cr.relations, [{"modId": "x", "type": "discouraged"}], {"x": ("x", 1)})


class ShippedMetadataTest(unittest.TestCase):
    def test_layered_blocks_still_blocks_a_send(self):
        text = (ROOT / "forge/src/main/resources/META-INF/neoforge.mods.toml").read_text()
        out = io.BytesIO()
        with zipfile.ZipFile(out, "w") as archive:
            archive.writestr("META-INF/neoforge.mods.toml", text.replace("${mod_version}", "1.3.0-alpha.1"))
        self.assertEqual(cr.relations(cr.check_jar(out.getvalue(), "1.3.0-alpha.1")), (
            [{"slug": "flowing-fluids", "projectID": 1108809, "type": "requiredDependency"}], ["layeredslopes"]))


class ChangelogTest(unittest.TestCase):
    def test_leaves_out_the_github_only_parts(self):
        self.assertEqual(cr.changelog_text(NOTES), "# 1.3.0-alpha.1\n\n### Fixed\n- a thing")
        self.assertEqual(cr.changelog_text(NOTES.replace("\n", "\r\n")), "# 1.3.0-alpha.1\n\n### Fixed\n- a thing")
        self.assertEqual(cr.changelog_text("### Fixed\n- a thing"), "### Fixed\n- a thing")

    def test_cuts_what_install_notes_adds(self):
        toml = (ROOT / "forge/src/main/resources/META-INF/neoforge.mods.toml").read_text()
        toml = toml.replace("${layeredslopes_version}", "0.7.0")
        notes = "category: patch\n\n- a thing\n" + install_notes.install_notes(toml, "1.3.0-alpha.1")
        self.assertEqual(cr.changelog_text(notes), "- a thing")


class PlanTest(Base):
    def test_never_contacts_curseforge(self):
        for settings in (OFF, ON):
            self.write(settings=settings)
            site = FakeCurseForge()
            self.assertIn("checked, not sent", self.run_main("plan", site))
            self.assertEqual(site.requests, [])

    def test_sendable_only_when_enabled_and_every_mod_is_verified(self):
        output = self.dir / "output"
        for settings, projects, expected in ((OFF, PROJECTS, "false"), (ON, cr.CURSEFORGE_PROJECTS, "false"),
                                             (ON, PROJECTS, "true")):
            self.write(settings=settings)
            output.write_text("")
            with self.subTest(expected=expected, settings=settings), mock.patch.object(cr, "CURSEFORGE_PROJECTS", projects):
                text = self.run_main("plan", FakeCurseForge(), GITHUB_OUTPUT=str(output))
                self.assertIn(f"sendable={expected}\n", output.read_text())
                self.assertEqual("no verified CurseForge project for layeredslopes" in text, projects is not PROJECTS)

    def test_empty_notes_stop(self):
        self.write(make_release(self.jar, body=" "))
        self.assertStops("no notes", self.run_main, "plan", FakeCurseForge())


class SendTest(Base):
    def setUp(self):
        super().setUp()
        patch = mock.patch.object(cr, "CURSEFORGE_PROJECTS", PROJECTS)
        patch.start()
        self.addCleanup(patch.stop)

    def test_a_required_mod_without_a_project_sends_nothing(self):
        self.write(settings=ON)
        site = FakeCurseForge()
        with mock.patch.object(cr, "CURSEFORGE_PROJECTS", {"flowing_fluids": ("flowing-fluids", 1108809)}):
            self.assertStops("names layeredslopes", self.run_main, "send", site, **self.approved())
        self.assertEqual(site.requests, [])

    def test_off_wrong_hash_or_no_token_sends_nothing(self):
        site = FakeCurseForge()
        self.write(settings=OFF)
        self.assertStops("disabled", self.run_main, "send", site, **self.approved())
        self.write(settings=ON)
        self.assertStops("before approval", self.run_main, "send", site, **self.approved(APPROVED_SHA256="0"))
        self.assertStops("CURSEFORGE_TOKEN", self.run_main, "send", site, **self.approved(CURSEFORGE_TOKEN=""))
        self.assertEqual(site.requests, [])

    def test_unknown_game_version_sends_nothing(self):
        self.write(settings=ON)
        site = FakeCurseForge(versions=VERSIONS[1:])
        self.assertStops("1.21.1", self.run_main, "send", site, **self.approved())
        self.assertEqual(site.uploads, [])

    def test_sends_the_exact_jar_once(self):
        self.write(settings=ON)
        site = FakeCurseForge()
        text = self.run_main("send", site, **self.approved())
        self.assertIn("20402", text)
        self.assertIn("not public yet", text)
        [request] = site.uploads
        self.assertEqual(request.full_url, "https://minecraft.curseforge.com/api/projects/1234/upload-file")
        self.assertEqual(request.get_header("X-api-token"), "t")
        self.assertIn(self.jar, request.data)
        metadata = json.loads(request.data.split(b"\r\n\r\n", 1)[1].split(b"\r\n--", 1)[0])
        self.assertEqual(metadata, {
            "changelog": "# 1.3.0-alpha.1\n\n### Fixed\n- a thing", "changelogType": "markdown",
            "displayName": "Dynamic Atmosphere 1.3.0-alpha.1",
            "gameVersionNames": ["1.21.1", "NeoForge", "Client", "Server"], "releaseType": "alpha",
            "isMarkedForManualRelease": True, "relations": {"projects": [
                {"slug": "flowing-fluids", "projectID": 1108809, "type": "requiredDependency"},
                {"slug": "layered-blocks", "projectID": 999, "type": "requiredDependency"}]}})

    def test_anything_but_a_file_id_is_never_success_or_retried(self):
        url = "https://minecraft.curseforge.com/"
        cases = [
            (b"{}", "unknown whether"), (b"<html>", "unknown whether"), (b'{"id": true}', "unknown whether"),
            (b'{"id": 0}', "unknown whether"), (b"[]", "unknown whether"),
            (URLError("lost"), "unknown whether"), (TimeoutError(), "unknown whether"),
            (HTTPError(url, 502, "", {}, io.BytesIO(b"")), "unknown whether"),
            (HTTPError(url, 302, "", {}, io.BytesIO(b"")), "unknown whether"),
            (HTTPError(url, 403, "", {}, io.BytesIO(b"no\n::add-mask::x")), "refused the upload (HTTP 403): no ::add"),
        ]
        for answer, words in cases:
            with self.subTest(answer=answer):
                self.write(settings=ON)
                site = FakeCurseForge(answer)
                self.assertStops(words, self.run_main, "send", site, **self.approved())
                self.assertEqual(len(site.uploads), 1)

    def test_redirects_are_not_followed(self):
        self.assertIsNone(cr.NoRedirect().redirect_request(None, None, 302, "", {}, "https://elsewhere"))


class WorkflowTest(unittest.TestCase):
    workflow = (ROOT / ".github/workflows/curseforge-publish.yml").read_text()

    def test_runs_by_hand_only(self):
        triggers = self.workflow.split("\non:\n", 1)[1].split("\npermissions:", 1)[0]
        self.assertEqual([l for l in triggers.splitlines() if l.startswith("  ") and l[2] != " "],
                         ["  workflow_dispatch:"])
        for other in (ROOT / ".github/workflows").glob("*.yml"):
            if other.name != "curseforge-publish.yml":
                self.assertNotIn("curseforge", other.read_text().lower(), other.name)

    def test_token_is_only_on_the_approved_upload_step(self):
        self.assertEqual(self.workflow.count("secrets.CURSEFORGE_TOKEN"), 1)
        plan, send = self.workflow.split("\n  send:\n", 1)
        self.assertNotIn("secrets.", plan.split("\njobs:\n", 1)[1])
        self.assertIn("environment: curseforge", send)
        self.assertIn("needs.plan.outputs.sendable == 'true' && github.ref == 'refs/heads/main'", send)


if __name__ == "__main__":
    unittest.main()
