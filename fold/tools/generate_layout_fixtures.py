#!/usr/bin/env python3
"""Origami: sample home databases for tests (separate-layouts plan, M0).

Builds anonymised `favorites` rows (Launcher3's columns) from the transcribed One UI cover layout
in fold/layouts/oneui-cover-example.json, shaped like Alex's Origami database: 5x7 cover grid,
5 dock icons, the built-in Glance on every page (2 rows), folders with every child, a work-profile
folder, 1x1 to 4x2 widgets. Variants add the DIY fine grid (x24, with a free-canvas overlap like
build 332's), a widget stack, and a free ("Move anywhere") Glance widget.

Anonymised: no package, app name, folder name, widget provider or widget id from the phone.
Positions, spans, counts, containers, ranks and profiles are kept, since they are what the tests
are about. Output: fold/tests/fixtures/layouts/*.json (checked in; run again after changing this).

    python3 fold/tools/generate_layout_fixtures.py
"""
import copy
import json
import os

ROOT = os.path.abspath(os.path.join(os.path.dirname(__file__), "..", ".."))
SRC = os.path.join(ROOT, "fold", "layouts", "oneui-cover-example.json")
OUT = os.path.join(ROOT, "fold", "tests", "fixtures", "layouts")

DESKTOP, HOTSEAT = -100, -101
APP, FOLDER, APPWIDGET, CUSTOM_APPWIDGET, WIDGET_STACK = 0, 2, 4, 5, 100
WORK_PROFILE = 10
GLANCE_ROWS = 2
GLANCE_PROVIDER = "dev.dawnofwar911.foldlauncher/#custom-widget-glance"


class Ids:
    def __init__(self):
        self.next_id = 1
        self.app = 0
        self.widget = 0
        self.folder = 0

    def item(self):
        i = self.next_id
        self.next_id += 1
        return i

    def app_intent(self):
        self.app += 1
        pkg = "fixture.app.a%03d" % self.app
        return ("App %03d" % self.app,
                "#Intent;action=android.intent.action.MAIN;category=android.intent.category.LAUNCHER;"
                "launchFlags=0x10200000;component=%s/.Main;end" % pkg)

    def widget_id(self):
        self.widget += 1
        return 1000 + self.widget, "fixture.widget.w%02d/.Provider" % self.widget

    def folder_title(self):
        self.folder += 1
        return "Folder %s" % chr(ord("A") + self.folder - 1)


def row(_id, item_type, container, screen, x, y, sx, sy, title=None, intent=None, profile=0,
        rank=0, widget_id=-1, provider=None, options=0):
    return {
        "_id": _id, "title": title, "intent": intent, "container": container, "screen": screen,
        "cellX": x, "cellY": y, "spanX": sx, "spanY": sy, "itemType": item_type,
        "appWidgetId": widget_id, "appWidgetProvider": provider, "profileId": profile,
        "rank": rank, "options": options, "restored": 0,
    }


def build_cover():
    src = json.load(open(SRC))
    ids = Ids()
    rows = []
    for rank, _ in enumerate(src["hotseat"]):
        title, intent = ids.app_intent()
        rows.append(row(ids.item(), APP, HOTSEAT, rank, rank, 0, 1, 1, title, intent, rank=rank))
    for screen, page in enumerate(src["pages"]):
        # Origami's Glance on every page keeps its rows free on page 1 too (the seam the plan
        # removes): the transcription's page 2 starts at row 0, Origami's at row GLANCE_ROWS
        dy = 0 if screen == 0 else GLANCE_ROWS
        for item in page["items"]:
            t = item["type"]
            x, y, w, h = item["x"], item["y"] + dy, item["w"], item["h"]
            if t == "glance":
                continue  # the built-in Glance pinned / every page is no database row
            if t == "app":
                title, intent = ids.app_intent()
                rows.append(row(ids.item(), APP, DESKTOP, screen, x, y, 1, 1, title, intent))
            elif t == "widget":
                wid, provider = ids.widget_id()
                rows.append(row(ids.item(), APPWIDGET, DESKTOP, screen, x, y, w, h,
                                widget_id=wid, provider=provider))
            elif t == "folder":
                fid = ids.item()
                rows.append(row(fid, FOLDER, DESKTOP, screen, x, y, 1, 1, ids.folder_title()))
                for r, child in enumerate(item.get("apps", [])):
                    title, intent = ids.app_intent()
                    profile = WORK_PROFILE if child.get("profile") == "work" else 0
                    rows.append(row(ids.item(), APP, fid, 0, r % 4, r // 4, 1, 1, title, intent,
                                    profile=profile, rank=r))
    return {
        "name": "alex-cover-5x7",
        "about": "Alex's cover home as Origami stores it (whole cells), anonymised: 5x7 grid, "
                 "5 dock icons, Glance on every page (2 rows), 2 pages, 10 folders incl. a work-profile one.",
        "grid": {"cols": 5, "rows": 7, "hotseat": 5},
        "multiplier": 1,
        "glance": {"placement": "everyPage", "rows": GLANCE_ROWS},
        "allowedOverlaps": [],
        "rows": rows,
    }


def fine(base, m=24):
    f = copy.deepcopy(base)
    f["name"] = "alex-cover-5x7-fine-x24"
    f["about"] = ("The same layout with the DIY fine grid at Free (x24): desktop positions and spans in "
                  "sub-cells (120x168), with the 1x1 widget below Chrome nudged 3 sub-cells up over it on the free "
                  "canvas (as Alex's Fitbit widget over Chrome in build 332's log).")
    f["multiplier"] = m
    for r in f["rows"]:
        if r["container"] == DESKTOP:
            for k in ("cellX", "cellY", "spanX", "spanY"):
                r[k] *= m
    # The free-canvas overlap of build 332's log: the 1x1 widget under Chrome nudged 3 sub-cells
    # up, over Chrome (Alex's Fitbit widget, placed by hand on the free canvas)
    chrome = next(r for r in f["rows"] if r["container"] == DESKTOP and r["screen"] == 0
                  and r["itemType"] == APP and r["cellX"] == 2 * m and r["cellY"] == 3 * m)
    nudged = next(r for r in f["rows"] if r["container"] == DESKTOP and r["screen"] == 0
                  and r["itemType"] == APPWIDGET and r["cellX"] == 2 * m and r["cellY"] == 4 * m)
    nudged["cellY"] -= 3
    f["allowedOverlaps"] = [[nudged["_id"], chrome["_id"]]]
    return f


def stack(base):
    s = copy.deepcopy(base)
    s["name"] = "alex-cover-5x7-widget-stack"
    s["about"] = ("The cover layout with page 2's 4x2 countdown widget turned into a widget stack of two "
                  "(the stack row holds position and span; each member is a widget row in it).")
    big = next(r for r in s["rows"] if r["itemType"] == APPWIDGET and r["spanX"] == 4 and r["spanY"] == 2)
    sid = max(r["_id"] for r in s["rows"]) + 1
    s["rows"].append(row(sid, WIDGET_STACK, DESKTOP, big["screen"], big["cellX"], big["cellY"], 4, 2))
    big.update({"container": sid, "screen": 0, "cellX": 0, "cellY": 0, "rank": 0})
    s["rows"].append(row(sid + 1, APPWIDGET, sid, 0, 0, 0, 4, 2, rank=1,
                         widget_id=1098, provider="fixture.widget.w98/.Provider"))
    return s


def free_glance(base):
    g = copy.deepcopy(base)
    g["name"] = "alex-cover-5x7-free-glance"
    g["about"] = ("The cover layout with the Glance set to Move anywhere: a custom widget row (5x2 at the top "
                  "of page 1) instead of reserved rows; page 2's items moved up into the rows it no longer keeps.")
    g["glance"] = {"placement": "free", "rows": GLANCE_ROWS}
    for r in g["rows"]:
        if r["container"] == DESKTOP and r["screen"] == 1:
            r["cellY"] -= GLANCE_ROWS
    gid = max(r["_id"] for r in g["rows"]) + 1
    g["rows"].append(row(gid, CUSTOM_APPWIDGET, DESKTOP, 0, 0, 0, 5, GLANCE_ROWS,
                         widget_id=-1, provider=GLANCE_PROVIDER))
    return g


def main():
    os.makedirs(OUT, exist_ok=True)
    base = build_cover()
    for f in (base, fine(base), stack(base), free_glance(base)):
        f["source"] = "fold/layouts/oneui-cover-example.json via fold/tools/generate_layout_fixtures.py"
        with open(os.path.join(OUT, f["name"] + ".json"), "w") as out:
            json.dump(f, out, indent=1, ensure_ascii=True)
            out.write("\n")
        print(f["name"], len(f["rows"]), "rows")


if __name__ == "__main__":
    main()
