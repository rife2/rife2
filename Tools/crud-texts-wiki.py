#!/usr/bin/env python3
"""Rewrites the key tables of the CRUD-Texts wiki page from CrudTexts.properties.

Usage: Tools/crud-texts-wiki.py [wiki checkout], ../rife2.wiki by default.

Only what comes after the "keys below" sentence is replaced, the rest of the
page is edited in the wiki itself.
"""
import re
import sys
from pathlib import Path

ROOT = Path(__file__).resolve().parent.parent
BUNDLE = ROOT / "src/main/resources/rife/crud/CrudTexts.properties"
MARKER = "The keys below won't be renamed or removed without a note in the release.\n"


def prose(text):
    return re.sub(r"(\{\d\})", r"`\1`", text[0].upper() + text[1:])


def sentence(text):
    return prose(text) + ("" if text.endswith(".") else ".")


def section(block):
    title, _, remark = block[0][1:].strip().partition(";")
    out = ["## " + prose(title), ""]
    note = [remark.strip()] if remark else []
    table = False
    for line in block[1:]:
        if line.startswith("#"):
            if table:
                out.append("")
                table = False
            note.append(line[1:].strip())
            continue
        if note:
            out += [sentence(" ".join(note)), ""]
            note = []
        if not table:
            out += ["| Key | English text |", "|---|---|"]
            table = True
        key, text = line.split("=", 1)
        text = text.replace("\\u0020", " ").replace("|", "\\|")
        out.append(f"| `{key}` | `{text}` |")
    return "\n".join(out) + "\n"


def tables(bundle):
    # the first block is the comment about the file itself
    blocks = [b.split("\n") for b in re.split(r"\n\s*\n", bundle.strip())][1:]
    for block in blocks:
        if not block[0].startswith("#"):
            sys.exit(f"The block of {block[0]!r} doesn't start with a comment.")
    return "\n".join(section(b) for b in blocks)


def main():
    wiki = Path(sys.argv[1]) if len(sys.argv) > 1 else ROOT.parent / "rife2.wiki"
    page = wiki / "CRUD-Texts.md"
    text = page.read_text(encoding="utf-8")
    if text.count(MARKER) != 1:
        sys.exit(f"{page} doesn't have the sentence that the tables come after.")
    kept = text[:text.index(MARKER) + len(MARKER)]
    page.write_text(kept + "\n" + tables(BUNDLE.read_text(encoding="utf-8")), encoding="utf-8")


main()
