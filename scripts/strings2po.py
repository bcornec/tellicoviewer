#!/usr/bin/env python3
"""
scripts/strings2po.py
Regenerates po/tellicoviewer.pot and po/<lang>.po from the Android string
resources, so that the PO files never fall behind strings.xml.

  - msgctxt = name= of the <string>
  - msgid   = English text (app/src/main/res/values/strings.xml)
  - msgstr  = translation (app/src/main/res/values-<lang>/strings.xml), if any

Usage (from the project root):
    python3 scripts/strings2po.py            # pot + every existing po/<lang>.po
    python3 scripts/strings2po.py fr de      # pot + po/fr.po and po/de.po

Strings with translatable="false" are skipped. A string missing from the
translated strings.xml gets an empty msgstr (to translate).
"""
import sys
import xml.etree.ElementTree as ET
from pathlib import Path

ROOT = Path(__file__).resolve().parent.parent
RES = ROOT / "app" / "src" / "main" / "res"
PO_DIR = ROOT / "po"

POT_HEADER = """# TellicoViewer - Fichier de traduction (template PO)
# Ce fichier est généré par scripts/strings2po.py à partir de
# app/src/main/res/values/strings.xml : ne pas l'éditer à la main.
#
# msgctxt est l'identifiant du string (correspond au name= dans strings.xml)
msgid ""
msgstr ""
"Project-Id-Version: TellicoViewer\\n"
"MIME-Version: 1.0\\n"
"Content-Type: text/plain; charset=UTF-8\\n"
"Content-Transfer-Encoding: 8bit\\n"
"""

PO_HEADER = """# TellicoViewer - Traduction {lang}
# This file is distributed under the same license as the TellicoViewer package.
# Généré par scripts/strings2po.py à partir de values/strings.xml et
# values-{lang}/strings.xml.
msgid ""
msgstr ""
"Project-Id-Version: TellicoViewer\\n"
"Language: {lang}\\n"
"MIME-Version: 1.0\\n"
"Content-Type: text/plain; charset=UTF-8\\n"
"Content-Transfer-Encoding: 8bit\\n"
"Plural-Forms: nplurals=2; plural=(n > 1);\\n"
"""


def android_unescape(text: str) -> str:
    """Android resource escapes → plain text (\\n stays a real newline)."""
    out, i = [], 0
    while i < len(text):
        c = text[i]
        if c == "\\" and i + 1 < len(text):
            n = text[i + 1]
            out.append({"n": "\n", "t": "\t"}.get(n, n))  # \' \" \\ \@ \? → literal
            i += 2
        else:
            out.append(c)
            i += 1
    return "".join(out)


def po_quote(text: str) -> str:
    return '"' + text.replace("\\", "\\\\").replace('"', '\\"') \
                     .replace("\n", "\\n").replace("\t", "\\t") + '"'


def read_strings(path: Path) -> dict:
    """Ordered {name: text} for every translatable <string> of a strings.xml."""
    if not path.exists():
        return {}
    result = {}
    for el in ET.parse(path).getroot().iter("string"):
        if el.get("translatable") == "false":
            continue
        # itertext() keeps the text of inline tags such as <b> or <xliff:g>
        result[el.get("name")] = android_unescape("".join(el.itertext()))
    return result


def entry(name: str, msgid: str, msgstr: str) -> str:
    lines = []
    if "%" in msgid:
        lines.append("#, c-format")
    lines += [f"msgctxt {po_quote(name)}",
              f"msgid {po_quote(msgid)}",
              f"msgstr {po_quote(msgstr)}"]
    return "\n".join(lines) + "\n"


def main(langs):
    source = read_strings(RES / "values" / "strings.xml")
    PO_DIR.mkdir(exist_ok=True)

    pot = POT_HEADER + "".join("\n" + entry(n, t, "") for n, t in source.items())
    (PO_DIR / "tellicoviewer.pot").write_text(pot, encoding="utf-8")
    print(f"po/tellicoviewer.pot : {len(source)} chaînes")

    if not langs:
        langs = sorted(p.stem for p in PO_DIR.glob("*.po"))
    for lang in langs:
        translated = read_strings(RES / f"values-{lang}" / "strings.xml")
        po = PO_HEADER.format(lang=lang) + "".join(
            "\n" + entry(n, t, translated.get(n, "")) for n, t in source.items())
        (PO_DIR / f"{lang}.po").write_text(po, encoding="utf-8")
        missing = [n for n in source if n not in translated]
        print(f"po/{lang}.po : {len(source) - len(missing)}/{len(source)} traduites"
              + (f" — à traduire : {', '.join(missing)}" if missing else ""))


if __name__ == "__main__":
    main(sys.argv[1:])
