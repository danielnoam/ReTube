# Notes for the next release

A pull request that changes something a person can notice adds one file here, named after its branch
(`claude/my-feature` → `claude-my-feature.md`), with its lines for the changelog in plain, user-facing
words:

```md
### New

- **What it's called, or does.** What it does for you, and where it is.

### Fixed

- What was wrong, and what happens now.
```

The headings are `### New`, `### Changed`, `### Fixed` and `### Removed`. Bold the key phrase: the update
sheet shows only that (or the first sentence). Indent wrapped lines by two spaces.

- **Never edit `CHANGELOG.md` on a feature branch.** Each branch has its own file here, so two branches
  never clash.
- A build that has any of these notes (a test build, a build of main) shows them on top of Settings ›
  About › Changelog as "Not released yet".
- A push that changes only `.md` files doesn't rebuild a test build: add the notes along with the code.
- **The release PR** runs `python3 tools/release_notes.py 1.21.0`, which moves the notes into
  `CHANGELOG.md` under that version and deletes these files. It then needs the same entry in Spanish in
  `CHANGELOG.es.md`. For another release of the same version (`dn-1.21.0-2`), run it with the same number:
  it adds the notes to that version's entry. `fork-release.yml` stops when notes are left here.
