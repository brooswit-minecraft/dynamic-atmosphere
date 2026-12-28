# Publishing Dynamic Atmosphere to CurseForge

The GitHub release is the original. `.github/workflows/curseforge-publish.yml` can send that same jar
to CurseForge through CurseForge's [official upload API][api]. It is off: `distribution.properties` says
`curseforge_publishing=disabled`, and there is no CurseForge project for this mod yet.

The accounts, environment and switch are described in [publishing-setup.md](publishing-setup.md).

## Layered Blocks comes first

Dynamic Atmosphere requires it, so nothing can be sent until Layered Blocks has its own approved CurseForge
project with a file of version 0.13.0 or newer.

The other required mod, Flowing Fluids 1.0.6 or newer, is [flowing-fluids][ff], ID 1108809, by Traben. The ID was
checked against its live page on December 23, 2026.

## What each run does

| Run | What happens |
| --- | --- |
| A Release run finished on `main` and made a release | Checks it. If publishing is enabled, checks again and uploads once. |
| A Release run that made no release | Nothing. |
| By hand, `send` off (default) | Checks the GitHub release and prints what would be sent. Doesn't contact CurseForge. |
| By hand, `send` on | The same as after a release. Fails while publishing is disabled. |
| By hand, `found` set | Records what a person saw on CurseForge. Sends nothing. |

Checks before anything can be sent:

- The release and its jar were published by GitHub's own release bot, from a tag on `main`.
- The jar is the GitHub release asset, and its sha256 is the one GitHub recorded when it was published.
  Releases since 1.3.0-alpha.1 also carry a `.sha512` file, which must match too.
- The jar's own `neoforge.mods.toml` says `dynamicatmosphere`, the same version, Minecraft `[1.21.1]` and
  NeoForge.
- Project, jar, metadata and publishing code are the ones the run checked first, and `main` still has publishing
  enabled for that project at the moment of sending.

What CurseForge is told:

- **Game versions:** 1.21.1, NeoForge, Client and Server. The run first checks that CurseForge knows each name.
- **Release type:** a full GitHub release is `release`. A GitHub prerelease is `alpha` when its version
  says alpha, otherwise `beta`. Every release so far is an alpha.
- **Relations:** taken from the jar's required, optional and incompatible mods. It requires two, both named above.
  Until the Layered Blocks project is in `distribution.properties`, a check run says so and publishing can't be
  enabled. The API has no field for a relation's lowest version, so the listing's text has to give it.
- **Changelog:** the GitHub release notes, without the steps for installing by hand from GitHub.
- **Manual release:** off, so a file becomes public once CurseForge's moderators approve it.

A run counts as sent only when CurseForge answers with a file ID. If the answer is lost or unclear, the run
fails, says it doesn't know, and that version is blocked until a person has looked.

## What the API can't do

CurseForge's article describes no way to list a project's files, to name the project behind an ID, or to
read back the hash of an uploaded file. Instead, this repository keeps its own record: each upload is a GitHub
deployment of the release's tag, on the repository's Deployments page. A version recorded as sent is never
sent again. It can't know about a file someone uploaded by hand until that is recorded: run the workflow with
that version and `found` set to `sent`.

A person still has to check on CurseForge:

1. the project ID, before it is written into `distribution.properties`;
2. that no version uploaded there by hand is still unrecorded, before publishing is turned on;
3. after the first upload, that the file downloaded from CurseForge has the same sha256.

## The project page

The account's owner creates the project by hand. `modrinth/body.md` can be the starting text, but it describes
0.20.1-alpha.1, so bring it up to date first. Keep its warning that the mod can damage builds. The project
needs a picture of at least 400 by 400 pixels.

[api]: https://support.curseforge.com/support/solutions/articles/9000197321-curseforge-api
[ff]: https://www.curseforge.com/minecraft/mc-mods/flowing-fluids
