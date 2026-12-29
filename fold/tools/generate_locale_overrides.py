#!/usr/bin/env python3
"""Origami: writes fold/res/values-*/strings_origami_overrides.xml for every locale.

Lawnchair's translations (lawnchair/res/values-*/strings.xml) name "Lawnchair" and "At a Glance"
(in each language's own words, e.g. "Auf einen Blick"). A phone set to that language reads those,
not values/, so the fold build overrides them. Lawnchair's own files stay untouched, so upstream
merges stay clean.

For each locale, every string whose English text names Lawnchair or At a Glance keeps its
translation with the names swapped: "Lawnchair" -> "Origami", and the locale's word for At a Glance
(its translation of smartspace_widget, or "At a Glance") -> "Enhanced Glance". Brand names are not
translated. English regional locales (en-r*) take the exact English Origami text from
fold/res/values where there is one. When a translation doesn't contain the name to swap (the
translator transliterated or rephrased it), the English Origami text is used if there is one,
otherwise the string is left as Lawnchair's and listed on stdout.

Any other translated string that names Lawnchair (in a locale where English doesn't) is swapped
too. Kept as Lawnchair's in other languages: search_provider_sponsored_description (the revenue
share is with the Lawnchair project; English locales take Origami's wording, which still names it).

Run from the repo root after an upstream merge or a Crowdin sync:
    python3 fold/tools/generate_locale_overrides.py
"""
import re
from pathlib import Path

ROOT = Path(__file__).resolve().parents[2]
UPSTREAM = ROOT / "lawnchair/res"
OVERLAY = ROOT / "fold/res"
OUT_NAME = "strings_origami_overrides.xml"
STRING_RE = re.compile(r'<string name="([^"]+)"([^>]*)>(.*?)</string>', re.S)
KEEP_LAWNCHAIR = {"search_provider_sponsored_description"}
GLANCE_BRAND = "Enhanced Glance"
APP_BRAND = "Origami"


def strings(path):
    return {m.group(1): (m.group(2), m.group(3)) for m in STRING_RE.finditer(path.read_text(encoding="utf-8"))}


default = {}
for f in sorted((UPSTREAM / "values").glob("*.xml")):
    default.update(strings(f))
ours = strings(OVERLAY / "values/strings_origami_overrides.xml")

brand_names = {
    n for n, (attrs, text) in default.items()
    if ("Lawnchair" in text or "At a Glance" in text)
    and 'translatable="false"' not in attrs
    and n not in KEEP_LAWNCHAIR
}


def glance_tokens(theirs):
    tokens = {"At a Glance"}
    word = theirs.get("smartspace_widget", (None, None))[1]
    if word:
        word = word.strip()
        tokens.add(word)
        # ru: Виджет \"Самое главное\" -> also Самое главное
        for quoted in re.findall(r'\\"(.+?)\\"|«(.+?)»|“(.+?)”', word):
            tokens.update(q for q in quoted if q)
    return sorted((t for t in tokens if len(t) >= 3), key=len, reverse=True)


def english_override(name):
    if name in ours:
        return ours[name][1]
    return None


skipped = []
written = []
for src in sorted(UPSTREAM.glob("values-*/strings.xml")):
    qualifier = src.parent.name[len("values-"):]
    theirs = strings(src)
    tokens = glance_tokens(theirs)
    is_english = qualifier.startswith("en-r") or qualifier == "en"
    out = []
    names = set(theirs) & set(default)
    for name in sorted(names):
        attrs, text = theirs[name]
        english = default[name][1]
        if is_english and name in ours:
            out.append((name, attrs, ours[name][1]))
            continue
        if name in KEEP_LAWNCHAIR:
            continue
        if name not in brand_names:
            if "Lawnchair" in text:
                out.append((name, attrs, text.replace("Lawnchair", APP_BRAND)))
            continue
        if name == "smartspace_widget":
            out.append((name, attrs, GLANCE_BRAND))
            continue
        new = text
        ok = True
        if "Lawnchair" in english:
            if "Lawnchair" in new:
                new = new.replace("Lawnchair", APP_BRAND)
            else:
                ok = False
        if "At a Glance" in english:
            hit = next((t for t in tokens if t in new), None)
            if hit:
                for t in tokens:
                    new = new.replace(t, GLANCE_BRAND)
            else:
                ok = False
        if not ok:
            fallback = english_override(name)
            if fallback is not None:
                out.append((name, attrs, fallback))
            else:
                skipped.append(f"{qualifier}:{name}")
            continue
        if new != text:
            out.append((name, attrs, new))
    dest = OVERLAY / f"values-{qualifier}/{OUT_NAME}"
    if not out:
        if dest.exists():
            dest.unlink()
            try:
                dest.parent.rmdir()
            except OSError:
                pass
        continue
    dest.parent.mkdir(parents=True, exist_ok=True)
    body = "\n".join(f'    <string name="{n}"{a}>{t}</string>' for n, a, t in out)
    dest.write_text(
        '<?xml version="1.0" encoding="utf-8"?>\n'
        "<!-- Origami: generated by fold/tools/generate_locale_overrides.py, do not edit by hand. -->\n"
        '<resources xmlns:xliff="urn:oasis:names:tc:xliff:document:1.2">\n' + body + "\n</resources>\n",
        encoding="utf-8",
    )
    written.append((dest.relative_to(ROOT), len(out)))

for path, count in written:
    print(path, count)
print(f"{len(written)} locale files written")
if skipped:
    print("Left as Lawnchair's (no name to swap, no English Origami text):", ", ".join(skipped))
