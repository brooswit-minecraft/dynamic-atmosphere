# Publishing Dynamic Atmosphere to CurseForge

The GitHub release is the original. `.github/workflows/curseforge-publish.yml` can send that same jar
to CurseForge through CurseForge's [official upload API][api]. It is off: there is no CurseForge
project and no token yet, and `distribution.properties` says `curseforge_publishing=disabled`.

Nothing starts it automatically. GitHub releases continue on their own, and none goes to CurseForge by itself.

Layered Blocks comes first. Dynamic Atmosphere requires it, so it can't be sent until Layered Blocks has its
own approved CurseForge project.

## What each run does

| Run | What happens |
| --- | --- |
| `send` off (default) | Checks the GitHub release and prints what would be sent. Doesn't contact CurseForge. |
| `send` on, but publishing is disabled, a required mod has no verified project, or the run isn't on `main` | Fails and says nothing was sent. |
| `send` on, publishing enabled on `main` | Checks, waits for approval in the `curseforge` environment, checks again, uploads once. |

Checks before anything can be sent:

- The jar is the GitHub release asset, and its sha256 is the one GitHub recorded when it was published.
  Releases since 1.3.0-alpha.1 also carry a `.sha512` file, which must match too.
- The jar's own `neoforge.mods.toml` says `dynamicatmosphere`, the same version, Minecraft `[1.21.1]` and
  NeoForge.
- The jar sent after approval has the same hash as the one shown before it.

What CurseForge is told:

- **Game versions:** 1.21.1, NeoForge, Client and Server. The run first checks that CurseForge knows each name.
- **Release type:** a full GitHub release is `release`. A GitHub prerelease is `alpha` when its version
  says alpha, otherwise `beta`. Every release so far is an alpha.
- **Relations:** taken from the jar's required, optional and incompatible mods. The next section has
  the two it requires.
- **Changelog:** the GitHub release notes, without the steps for installing by hand from GitHub.
- **Manual release:** always on, so an approved file stays hidden until someone releases it on CurseForge.

A run counts as sent only when CurseForge answers with a file ID. If the answer is lost or unclear, the run
fails, says it doesn't know, and doesn't try again.

## Required mods

| Mod | CurseForge project |
| --- | --- |
| Flowing Fluids 1.0.6 or newer | [flowing-fluids][ff], ID 1108809, by Traben. Its files include 1.0.6 for NeoForge 1.21.1. |
| Layered Blocks 0.7.0 or newer | None yet, so `send` refuses. A check run says so. |

The Flowing Fluids details come from a copy of that page from Oct 26, 2026. Compare the ID with the page itself
before the first `send`. The API has no field for a relation's lowest version, so the listing's text has to
give both versions.

## What the API can't do

CurseForge's article describes no way to list a project's files, to name the project behind an ID, or to
read back the hash of an uploaded file. So a person has to check three things on CurseForge:

1. the project ID, before it is written into `distribution.properties`;
2. that the version isn't already on the project's Files page, before `send`;
3. that the file downloaded from CurseForge has the same sha256, before releasing it there.

The article also mentions no limited permissions for tokens. Treat a token as able to upload to every
project its account can. The `curseforge` environment below is what limits it here.

## Setup, once the listing is approved

These steps belong to the account's owner, not to the coding agent.

1. Publish Layered Blocks on CurseForge first, with a file of version 0.7.0 or newer that is released there.
2. On CurseForge, with the author account that will own the mod, read and accept the author terms and
   create the Minecraft mod project. `modrinth/body.md` can be the starting text, but it describes
   0.20.1-alpha.1, so bring it up to date first. Keep its warning that the mod can damage builds. The
   project needs a picture of at least 400 by 400 pixels.
3. Copy the project ID and the slug from the project's own page.
4. In this repository's settings, create an environment named `curseforge`. Add yourself as required
   reviewer and allow only the `main` branch. Do this before the first `send`, because GitHub makes a
   missing environment without any protection.
5. Create an API token on CurseForge's author site and save it as the `CURSEFORGE_TOKEN` secret of that
   environment. Don't make it a repository or organization secret, and don't paste it anywhere else.
6. Open a pull request that sets `curseforge_publishing=enabled` and both project values, and adds
   `layeredslopes` with its slug and ID to `CURSEFORGE_PROJECTS` in `scripts/curseforge_release.py`. Review
   each ID against its project's page.

To send a release after that: run **CurseForge publish** on `main` with the version and `send` off, read the
summary, run it again with `send` on, and approve it. After CurseForge approves the file, compare its sha256
and release it there.

To stop: set `curseforge_publishing=disabled`, or delete the token on CurseForge.

[ff]: https://www.curseforge.com/minecraft/mc-mods/flowing-fluids
[api]: https://support.curseforge.com/support/solutions/articles/9000197321-curseforge-api
