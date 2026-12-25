# Nexus Mods release checklist

The page itself is made and changed by hand, on Nexus's website, by the account's owner. New versions can be
sent by `.github/workflows/nexus-publish.yml`, which uses Nexus's official [upload API][nexus-api]. It is off
(`nexus_publishing=disabled`) until the steps in [publishing-setup.md](publishing-setup.md) are done. Until
then, and whenever it isn't used, follow this list.

Rules last read on December 23, 2026. Read the two linked pages again before the first upload, because new
AI rules apply in full from January 2, 2027.

## Before the first page

- [ ] The release exists on GitHub and is the one to list.
- [ ] Layered Blocks 0.12.0 or newer is on Nexus, as this mod needs. [Mod 1624](https://www.nexusmods.com/minecraft/mods/1624)
      had 0.8.0 when last read, so its newer file has to be uploaded there first.
- [ ] The account's owner has read Nexus's terms and [file submission guidelines][rules].
- [ ] Every claim in the description is true of this version. Nexus prohibits misleading descriptions.

## Get the exact file

- [ ] Download `dynamicatmosphere-<version>.jar` from the GitHub release. Don't rebuild it.
- [ ] Check its sha256 against the one GitHub shows beside the file. For 1.4.0-alpha.1 it is
      `1008a43e6952fee951a3a7d92baa72b2c31132051cb842707faf5e25fa803180`.
- [ ] If the upload form takes a `.jar`, upload that file as it is. If it wants an archive, put only the
      untouched jar in a `.zip`. Nexus recommends zip or 7z over rar, and refuses password-protected files.
      Nexus also refuses "additional archives inside the mod structure". If it quarantines the zip because of
      the jar, ask its support; don't repack the jar.

## Fill in the page

Paste the fields, requirements, summary and description from [nexus-listing.md](nexus-listing.md), which follows
the points below.

- [ ] Game: Minecraft. Name: Dynamic Atmosphere. Version: the same as on GitHub.
- [ ] Say "Minecraft 1.21.1, NeoForge 21.1 or newer, on the server and every client" near the top.
- [ ] Required mods: Layered Blocks 0.12.0 or newer, and Flowing Fluids 1.0.6 or newer for NeoForge 1.21.1. List
      both as requirements, each linked to its own official page: Layered Blocks as Nexus mod 1624, Flowing
      Fluids as an off-site requirement. Don't upload either jar here.
- [ ] Near the top, say that the mod can damage builds and change terrain, that this is on by default, and that
      worlds should be backed up first.
- [ ] Changelog: the GitHub release notes, without their Installation part. License: MIT. Link the
      GitHub repository as the source.
- [ ] Every release so far is a GitHub prerelease. Keep "alpha" in the file's name, version and description,
      and don't call it stable. Once a full release exists, don't replace that main file with an alpha.
- [ ] Permissions: Nexus's new "AI Training/Tool Usage" and "Forks/Parallel Versions" choices start at
      "Ask Me". Choose them on purpose and keep them consistent with the MIT license.
- [ ] Pictures are real screenshots of this version.

## Tag the AI use

Nexus requires disclosure and allows AI-made mods when the tag is right. Its [AI policy][ai] has three tags.

- [ ] **AI-Generated Content: yes.** Nexus uses it where "AI produced the majority of the code", which is
      the case for this mod.
- [ ] **AI Media: yes** if the page text or any picture was made with AI. Nexus counts "AI promotional art,
      thumbnails, videos, mod page descriptions". The text in `docs/nexus-listing.md` was written with AI.
- [ ] **AI Assisted: no.** That tag is for "Developer-led code, content, or mod assets, with limited AI
      involvement" and asks for evidence of it.
- [ ] Say it in the description too, for example: "Most of this mod's code and this page's text were written
      with AI coding tools, directed and tested by the author." Change it if it isn't accurate.

## Publish and check

- [ ] The account's owner reads the whole page, then publishes it.
- [ ] After the virus scan, download the file from the page and compare the jar's sha256 again.
- [ ] Install that download and both required mods on a clean NeoForge 1.21.1 server and client, and start both.
- [ ] In a pull request, add the page's link to the README, its number to `nexus_mod_id` and the file's API File
      ID (Files tab, "Advanced") to `nexus_file_id` in `distribution.properties`.

## Each later release

The workflow sends the zip, name, description, category, changelog and required mods. It never archives the
previous file. It can't name Flowing Fluids, which isn't on Nexus,
so its owner adds that requirement. By hand:

- [ ] Update the version, file and SHA-256 in [nexus-listing.md](nexus-listing.md).
- [ ] Repeat "Get the exact file" and "Publish and check".
- [ ] Upload the new version, move the previous main file to old files, and add the changelog.
- [ ] Check that the tags and requirements are still right.

[nexus-api]: https://www.nexusmods.com/news/15454
[rules]: https://help.nexusmods.com/article/28-file-submission-guidelines
[ai]: https://help.nexusmods.com/article/180-ai-policy-changes-2026
