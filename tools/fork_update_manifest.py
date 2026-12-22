#!/usr/bin/env python3
"""Write newtube.json for a ReTube fork release (fork-release.yml), the manifest the in-app updater
reads from releases/latest/download/newtube.json. Same format as tools/update_manifest.py (see its
docstring), but the version comes from the tag (dn-<version>-<N>). The changelog lines are CHANGELOG.md's
and CHANGELOG.es.md's, for this version and the few before it, so a phone that skipped a release sees both.
--notes also writes this version's whole entry, for the release page ("Full release notes" in the app).

    tools/fork_update_manifest.py --tag dn-1.17.1-3 --repo danielnoam/newtube --dist dist --out dist/newtube.json
"""
import argparse
import json
import pathlib
import re
import sys

from update_manifest import parse_changelog, version_code

ROOT = pathlib.Path(__file__).resolve().parent.parent
ABIS = ["arm64-v8a", "armeabi-v7a", "x86"]
MAX_LINES = 8
MAX_VERSIONS = 4
OLDEST = (1, 18, 0)  # the fork's first own release; older entries are NewTube's


def entries(base, name, code, english, spanish):
    """{version name: its code and lines}, newest first. An older version counts as its first release (-1)."""
    if next(iter(english), None) != base:
        sys.exit(f"CHANGELOG.md starts at {next(iter(english), None)}, not {base}")
    result = {}
    for version in list(english)[:MAX_VERSIONS]:
        if tuple(int(p) for p in version.split(".")) < OLDEST:
            break
        entry = {"versionCode": code if version == base else version_code(version) * 100 + 1,
                 "changelog": english[version][:MAX_LINES] or ["Bug fixes and improvements"]}
        if spanish.get(version):
            entry["changelog_es"] = spanish[version][:MAX_LINES]
        result[name if version == base else version] = entry
    return result


def full_entry(base, text):
    """The lists of this version as CHANGELOG.md has them, without its heading and the line under it."""
    m = re.search(rf"^## {re.escape(base)}\b.*?$(.*?)(?=^## |\Z)", text, re.M | re.S)
    body = m.group(1) if m else ""
    lists = re.search(r"^### ", body, re.M)
    return body[lists.start():].strip() if lists else ""


def main():
    ap = argparse.ArgumentParser()
    ap.add_argument("--tag", required=True, help="release tag, e.g. dn-1.17.1-3")
    ap.add_argument("--repo", required=True, help="owner/name the release is published on")
    ap.add_argument("--dist", required=True, help="folder with the release APKs")
    ap.add_argument("--out", required=True)
    ap.add_argument("--notes", help="also write this version's changelog entry to this file")
    args = ap.parse_args()

    m = re.fullmatch(r"dn-(\d+\.\d+\.\d+)-(\d+)", args.tag)
    if not m or not 0 < int(m.group(2)) < 100:
        sys.exit(f"tag {args.tag} is not dn-<x.y.z>-<1..99>")
    base, revision = m.group(1), int(m.group(2))

    gradle = (ROOT / "smarttubetv" / "build.gradle").read_text(encoding="utf-8")
    code = re.search(r"versionCode\s+(\d+)\s*\*\s*100\s*\+\s*forkRevision", gradle)
    name = re.search(r'baseName\s*=\s*forkRevision\s*>\s*0\s*\?\s*"([\d.]+)-', gradle)
    if not code or not name or name.group(1) != base:
        sys.exit(f"build.gradle's stmobile version is not {base}: retag to match it")
    version_name = f"{base}-{revision}"
    release_code = int(code.group(1)) * 100 + revision

    dist = pathlib.Path(args.dist)
    url = f"https://github.com/{args.repo}/releases/download/{args.tag}"
    package = {}
    for abi in ABIS:
        apk = dist / f"ReTube_{version_name}_{abi}.apk"
        if apk.is_file():
            package[f"downloadUrlList_{abi}"] = [f"{url}/{apk.name}"]
            package[f"downloadSize_{abi}"] = apk.stat().st_size
    universal = dist / f"ReTube_{version_name}_universal.apk"
    if not universal.is_file():
        sys.exit(f"{universal.name} is missing from {dist}")
    package["downloadUrlList"] = [f"{url}/{universal.name}"]
    package["downloadSize"] = universal.stat().st_size

    manifest = {"package": package, **entries(base, version_name, release_code,
                                              parse_changelog(ROOT / "CHANGELOG.md"),
                                              parse_changelog(ROOT / "CHANGELOG.es.md"))}
    pathlib.Path(args.out).write_text(json.dumps(manifest, ensure_ascii=False, indent=2) + "\n", encoding="utf-8")
    if args.notes:
        text = (ROOT / "CHANGELOG.md").read_text(encoding="utf-8")
        pathlib.Path(args.notes).write_text(full_entry(base, text) + "\n", encoding="utf-8")


if __name__ == "__main__":
    main()
