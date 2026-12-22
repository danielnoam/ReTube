#!/usr/bin/env python3
"""Move the notes in changes/ into CHANGELOG.md for a release (see changes/README.md).

    tools/release_notes.py 1.21.0            # new version, or more notes for the one on top
    tools/release_notes.py --check           # fail when notes are left (fork-release.yml)

Notes with the same heading become one list. CHANGELOG.es.md isn't touched: translate the entry by
hand (until then the app shows that version in English).
"""
import argparse
import datetime
import pathlib
import re
import sys

ROOT = pathlib.Path(__file__).resolve().parent.parent
ORDER = ["New", "Changed", "Fixed", "Removed"]


def note_files(root):
    return sorted(p for p in (root / "changes").glob("*.md") if p.name != "README.md")


def add_sections(sections, text):
    """Adds the "### X" lists of text to {title: [item, with its wrapped lines]}."""
    items = None
    for line in text.splitlines():
        if line.startswith("### "):
            items = sections.setdefault(line[4:].strip(), [])
        elif line.startswith("- ") and items is not None:
            items.append(line.rstrip())
        elif line.startswith("  ") and line.strip() and items:
            items[-1] += "\n" + line.rstrip()
        elif line.strip():
            raise ValueError(f"not in a list: {line!r}")
    return sections


def render(sections):
    titles = sorted((t for t in sections if sections[t]),
                    key=lambda t: ORDER.index(t) if t in ORDER else len(ORDER))
    return "\n\n".join(f"### {t}\n\n" + "\n".join(sections[t]) for t in titles)


def release(version, root=ROOT, today=None):
    if not re.fullmatch(r"\d+\.\d+\.\d+", version):
        raise ValueError(f"version must be x.y.z, not {version}")
    files = note_files(root)
    notes = {}
    for path in files:
        try:
            add_sections(notes, path.read_text(encoding="utf-8"))
        except ValueError as e:
            raise ValueError(f"{path.name}: {e}") from None
    if not any(notes.values()):
        raise ValueError("nothing to release: no notes in changes/")

    path = root / "CHANGELOG.md"
    log = path.read_text(encoding="utf-8")
    start = re.search(r"^## ", log, re.M).start()
    rest = log[start:]
    if re.match(rf"## {re.escape(version)}\b", rest):
        # Another release of the version on top: its own text stays, the notes join its lists.
        after = re.search(r"^## ", rest[3:], re.M)
        end = after.start() + 3 if after else len(rest)
        entry, rest = rest[:end], rest[end:]
        lists = re.search(r"^### ", entry, re.M)
        head = entry[:lists.start()] if lists else entry.rstrip("\n") + "\n\n"
        merged = add_sections({}, entry[lists.start():] if lists else "")
        for title, items in notes.items():
            merged.setdefault(title, []).extend(items)
        entry = head + render(merged)
    else:
        date = today or datetime.date.today().isoformat()
        entry = f"## {version} — {date}\n\n{render(notes)}"
    path.write_text(log[:start] + entry + "\n" + ("\n" + rest if rest else ""), encoding="utf-8")
    for note in files:
        note.unlink()
    return len(files)


def main():
    ap = argparse.ArgumentParser()
    ap.add_argument("version", nargs="?")
    ap.add_argument("--check", action="store_true", help="fail when changes/ still has notes")
    args = ap.parse_args()
    if args.check:
        left = [p.name for p in note_files(ROOT)]
        if left:
            sys.exit(f"changes/ has notes that aren't in CHANGELOG.md: {', '.join(left)}. "
                     "Run tools/release_notes.py <version> in the release PR first.")
        return
    if not args.version:
        ap.error("give a version, or --check")
    try:
        count = release(args.version)
    except ValueError as e:
        sys.exit(str(e))
    print(f"{count} notes moved into CHANGELOG.md under {args.version}. Now add the entry in Spanish to CHANGELOG.es.md.")


if __name__ == "__main__":
    main()
