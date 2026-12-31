#!/usr/bin/env python3
"""Origami: generates OrigamiSettingsKeys.kt, which setting (stored key) is on which settings row.

Settings' per-screen sheet ("N settings differ", grouped by page, each with both screens' values
and Match) and the differs dots on rows and on the nav rows that lead to them need to know, for
every stored preference key, the page and row (OrigamiAnchor key) it is on, its label and how its
value reads. That is in the page composables themselves, so this script reads them:

- every `OrigamiAnchor("row") { ... }` in an Origami page composable (OrigamiPages*.kt), with the
  composables it calls (followed within ui/preferences), and the Glass & blur page;
- the preferences each gives a control to (`prefs.x` / `prefs2.x` / `FoldFolderStyle.KEY_X`),
  mapped to their stored keys through PreferenceManager.kt / PreferenceManager2.kt;
- each one's label (the `label = stringResource(R.string.x)` of its control, else the row's
  settings-search label) and kind (switch, percent slider, number, gesture, colour, text).

Run from the repository root after changing the settings pages:
    python3 fold/tools/generate_settings_keys.py
"""
import collections
import os
import re
import sys

ROOT = os.path.dirname(os.path.dirname(os.path.dirname(os.path.abspath(__file__))))
SRC = os.path.join(ROOT, "lawnchair/src/app/lawnchair")
UI = os.path.join(SRC, "ui/preferences")
OUT = os.path.join(UI, "destinations/OrigamiSettingsKeys.kt")

files = []
for d, _, fs in os.walk(UI):
    files += [os.path.join(d, f) for f in fs if f.endswith(".kt") and f != "OrigamiSettingsKeys.kt"]
texts = {f: open(f).read() for f in files}

func_re = re.compile(r"\bfun\s+(?:<[^>]*>\s*)?(?:[\w.]+\.)?(\w+)\s*\(")


def block_end(text, i):
    """Index of the '}' matching the '{' at i."""
    depth = 0
    for j in range(i, len(text)):
        c = text[j]
        if c == "{":
            depth += 1
        elif c == "}":
            depth -= 1
            if depth == 0:
                return j
    return len(text) - 1


funcs = collections.defaultdict(str)
for f, t in texts.items():
    for m in func_re.finditer(t):
        i = t.find("{", m.end())
        if i < 0:
            continue
        funcs[m.group(1)] += t[m.start():block_end(t, i) + 1]

# ---- preference names -> stored keys and types ----
pm = open(os.path.join(SRC, "preferences/PreferenceManager.kt")).read()
pm2 = open(os.path.join(SRC, "preferences2/PreferenceManager2.kt")).read()
KEYS = {}  # (manager, name) -> (key, type)
for m in re.finditer(r'val (\w+) = (\w+)\(\s*"([^"]+)"', pm):
    name, ctor, key = m.groups()
    typ = {"BoolPref": "bool", "IntPref": "int", "FloatPref": "float", "IdpIntPref": "int",
           "StringPref": "string", "StringSetPref": "set"}.get(ctor, "string")
    KEYS[("prefs", name)] = (key, typ)
for m in re.finditer(r"val (\w+)\s*=\s*(\w+)(?:<([\w.<>]+)>)?\(", pm2):
    name, ctor, generic = m.groups()
    window = pm2[m.end():m.end() + 400]
    k = re.search(r'(\w+)PreferencesKey\(\s*(?:name\s*=\s*)?"([^"]+)"', window)
    if not k:
        continue
    typ = {"boolean": "bool", "int": "int", "float": "float", "string": "string", "stringSet": "set"}.get(k.group(1), "string")
    if generic and "GestureHandler" in generic:
        typ = "gesture"
    if "ColorOption" in window[:200] or ctor in ("colorPreference",):
        typ = "color"
    KEYS[("prefs2", name)] = (k.group(2), typ)

fs_text = open(os.path.join(SRC, "folderstyle/FoldFolderStyle.kt")).read()
FS_KEYS = dict(re.findall(r'const val (KEY_\w+) = "(\w+)"', fs_text))


def folder_kind(key):
    if key.endswith("_color"):
        return "color"
    if "scale" in key or key in ("panel_width",):
        return "percent"
    if key.endswith("_dp") or key.endswith("_sp"):
        return "number"
    if key in ("plate_blur", "panel_blur", "show_label", "header_add_button", "header_color_button",
               "fit_to_contents", "solid_plate", "shape_follows_icon"):
        return "bool"
    if key in ("preset", "base_preset"):
        return "folder"
    return "text"


# ---- pages: composable -> page id ----
PAGE_FN = {
    "OrigamiHomePage": "HOME", "OrigamiHomeGridPage": "HOME_GRID", "OrigamiHomeDockPage": "HOME_DOCK",
    "OrigamiHomeDockSpacingPage": "HOME_DOCK_SPACING", "OrigamiHomeFoldersPage": "HOME_FOLDERS",
    "OrigamiHomeFoldersClosedPage": "HOME_FOLDERS_CLOSED", "OrigamiHomeFoldersOpenPage": "HOME_FOLDERS_OPEN",
    "OrigamiHomeWidgetsPage": "HOME_WIDGETS", "OrigamiHomeDotsPage": "HOME_DOTS",
    "OrigamiHomeAdvancedPage": "HOME_ADVANCED", "OrigamiAppsPage": "APPS", "OrigamiAppsAdvancedPage": "APPS_ADVANCED",
    "OrigamiSearchPage": "SEARCH", "OrigamiSearchDockBarPage": "SEARCH_DOCK_BAR",
    "OrigamiSearchResultsPage": "SEARCH_RESULTS", "OrigamiGlancePage": "GLANCE", "OrigamiGlanceCardsPage": "GLANCE_CARDS",
    "OrigamiGlanceDateTimePage": "GLANCE_DATE_TIME", "OrigamiLookPage": "LOOK",
    "OrigamiLookIconDetailsPage": "LOOK_ICON_DETAILS", "OrigamiLookFontsPage": "LOOK_FONTS",
    "OrigamiLookUnfoldPage": "LOOK_UNFOLD", "OrigamiGesturesPage": "GESTURES",
    "OrigamiGesturesRecentsPage": "GESTURES_RECENTS", "OrigamiSystemPage": "SYSTEM",
    "OrigamiSystemAdvancedPage": "SYSTEM_ADVANCED",
}
# Whole pages without row anchors: their settings count on the row that opens them
WHOLE_PAGES = {"GlassBlurPreferences": ("LOOK", "glass")}

# Colour rows take their label from ColorPreferenceModelList (prefObject = prefs.x, labelRes = R.string.y)
cml = open(os.path.join(UI, "components/colorpreference/ColorPreferenceModelList.kt")).read()
COLOR_LABEL = {}
for m in re.finditer(r"prefObject\s*=\s*prefs\.(\w+),\s*labelRes\s*=\s*R\.string\.(\w+)", cml):
    key = KEYS.get(("prefs2", m.group(1)))
    if key:
        COLOR_LABEL[key[0]] = m.group(2)
# Rows whose control has its label built in
LABEL_OVERRIDES = {"pref_feedProvider": "feed_provider", "pref_recentActionOrder": "recents_actions_label"}

idx = open(os.path.join(UI, "destinations/OrigamiSettingsIndex.kt")).read()
INDEX_LABEL = {(p, a): lbl for lbl, p, a in re.findall(r'e\(R\.string\.(\w+), OrigamiPageId\.(\w+), "([^"]*)"', idx)}

pref_re = re.compile(r"\b(prefs2?|preferenceManager2?\(\))\.(\w+)")
label_re = re.compile(r"label\s*=\s*stringResource\((?:id\s*=\s*)?R\.string\.(\w+)\)")
call_re = re.compile(r"\b([A-Z]\w*)\s*[({]")
SKIP_CALLS = {"OrigamiAnchor", "OrigamiNavRow", "OrigamiRouteRow", "Column", "Row", "Box", "Text", "PreferenceGroup",
              "ExpandAndShrink", "Modifier"}


def expand(body, seen=None):
    """The body with the bodies of the composables it calls (within ui/preferences) appended."""
    seen = set() if seen is None else seen
    out = [body]
    for c in call_re.findall(body):
        if c in seen or c in SKIP_CALLS or c not in funcs or c.endswith("Page") or c in PAGE_FN:
            continue
        seen.add(c)
        out.append(expand(funcs[c], seen))
    return "\n".join(out)


def prefs_in(text):
    """(stored key, type, position) for every preference given a control in text."""
    found = []
    for m in pref_re.finditer(text):
        mgr = "prefs2" if "2" in m.group(1) else "prefs"
        key = KEYS.get((mgr, m.group(2)))
        if key is None:
            continue
        found.append((key[0], key[1], m.start()))
    for m in re.finditer(r"FoldFolderStyle\.(KEY_\w+)", text):
        k = FS_KEYS.get(m.group(1))
        if k:
            found.append((k, "folder:" + folder_kind(k), m.start()))
    return found


def label_near(text, pos):
    best, dist = None, 10 ** 9
    for m in label_re.finditer(text):
        d = abs(m.start() - pos)
        if d < dist and d < 600:
            best, dist = m.group(1), d
    return best


rows = collections.OrderedDict()  # key -> (page, anchor, label, kind, unit)
unlabelled = []


def add_rows(page, anchor, text):
    for key, typ, pos in prefs_in(text):
        if key in rows:
            continue
        window = text[max(0, pos - 500):pos + 500]
        if typ.startswith("folder:"):
            kind = typ.split(":")[1]
        elif typ == "bool":
            kind = "bool"
        elif typ == "float":
            kind = "percent" if re.search(r"showAsPercentage\s*=\s*true", window) else "number"
        elif typ == "int":
            kind = "number"
        elif typ in ("gesture", "color"):
            kind = typ
        else:
            kind = "text"
        unit = ""
        um = re.search(r'showUnit\s*=\s*"(\w+)"', text[pos:pos + 400])
        if um and kind == "number":
            unit = um.group(1)
        label = LABEL_OVERRIDES.get(key) or COLOR_LABEL.get(key) or label_near(text, pos) or INDEX_LABEL.get((page, anchor))
        if label is None:
            unlabelled.append(f"{page}/{anchor}: {key}")
            continue
        rows[key] = (page, anchor, label, kind, unit)


for fn, page in PAGE_FN.items():
    body = funcs.get(fn, "")
    for m in re.finditer(r'OrigamiAnchor\(\s*"([^"]+)"', body):
        i = body.find("{", m.end())
        block = body[i:block_end(body, i) + 1]
        add_rows(page, m.group(1), expand(block))
for fn, (page, anchor) in WHOLE_PAGES.items():
    add_rows(page, anchor, expand(funcs.get(fn, "")))

KIND = {"bool": "BOOL", "percent": "PERCENT", "number": "NUMBER", "text": "TEXT", "gesture": "GESTURE",
        "color": "COLOR", "folder": "FOLDER_PRESET"}
lines = []
for key, (page, anchor, label, kind, unit) in rows.items():
    extra = f', "{unit}"' if unit else ""
    lines.append(f'        Row("{key}", OrigamiPageId.{page}, "{anchor}", R.string.{label}, Kind.{KIND[kind]}{extra}),')

header = """/*
 * Copyright (C) 2026 dawnofwar911
 *
 * Licensed under the Apache License, Version 2.0 (the "License");
 * you may not use this file except in compliance with the License.
 * You may obtain a copy of the License at
 *
 *      http://www.apache.org/licenses/LICENSE-2.0
 *
 * Unless required by applicable law or agreed to in writing, software
 * distributed under the License is distributed on an "AS IS" BASIS,
 * WITHOUT WARRANTIES OR CONDITIONS OF ANY KIND, either express or implied.
 * See the License for the specific language governing permissions and
 * limitations under the License.
 */

// Generated by fold/tools/generate_settings_keys.py from the Origami settings pages: do not edit,
// run it again after changing a page.

package app.lawnchair.ui.preferences.destinations

import androidx.annotation.StringRes
import com.android.launcher3.R

/**
 * Origami: which stored setting is on which settings row, for the per-screen sheet and the
 * differs dots (see [OrigamiDiffers]).
 */
internal object OrigamiSettingsKeys {
    /** How a setting's stored value reads in the sheet. */
    enum class Kind { BOOL, PERCENT, NUMBER, TEXT, GESTURE, COLOR, FOLDER_PRESET }

    /** One setting: its stored key, the page and row it is on, its label and how it reads. */
    class Row(
        val key: String,
        val page: OrigamiPageId,
        val anchor: String,
        @StringRes val label: Int,
        val kind: Kind,
        val unit: String = "",
    )

    val rows: List<Row> = listOf(
"""
footer = """    )

    val byKey: Map<String, Row> by lazy { rows.associateBy { it.key } }

    /** The stored keys on one row of a page. */
    fun keysOf(page: OrigamiPageId, anchor: String): List<String> =
        rows.filter { it.page == page && it.anchor == anchor }.map { it.key }

    /** The stored keys on a page and on every page under it. */
    fun keysUnder(page: OrigamiPageId): List<String> =
        rows.filter { row -> generateSequence(row.page) { it.parent }.any { it == page } }.map { it.key }
}
"""
os.makedirs(os.path.dirname(OUT), exist_ok=True)
with open(OUT, "w") as f:
    f.write(header + "\n".join(lines) + "\n" + footer)
print(f"{len(rows)} settings on {len(set((r[0], r[1]) for r in rows.values()))} rows -> {os.path.relpath(OUT, ROOT)}")
if unlabelled:
    print("no label found (left out):", *unlabelled, sep="\n  ")
if "--check" in sys.argv:
    sys.exit(1 if unlabelled else 0)
