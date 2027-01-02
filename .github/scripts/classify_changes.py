#!/usr/bin/env python3
"""Origami CI: does a set of changed paths need a new APK?

Reads changed paths (one per line, repo-relative, as `git diff --name-only` prints them) on stdin
and prints one word, the class of the whole change:

  app    something that can end up in the APK or changes how it is built or signed (sources,
         resources, assets, manifests, Gradle files, submodules, proguard, signing, CI itself).
         fold.yml runs the unit tests and builds, signs and uploads the APK (and, on main,
         publishes the fold-nightly).
  tests  only test code or test data (fold/tests/**: JVM/Robolectric tests, fixtures, screenshot
         goldens; any **/src/test/** or **/src/androidTest/**). fold.yml runs the unit and
         screenshot tests and makes no APK.
  docs   only documentation (docs/**, any *.md, LICENSE/NOTICE, issue/PR templates, the example
         layout in fold/layouts). fold.yml runs a quick pass with no Gradle and makes no APK.

The most expensive class wins (app > tests > docs). A path no rule knows is app: when unsure,
build. No paths at all (an empty diff) is docs: there is nothing new to build or test.

  python3 .github/scripts/classify_changes.py --explain < paths.txt   # class + each app/tests path
  python3 .github/scripts/classify_changes.py --self-test             # the rule table below

Used by .github/workflows/fold.yml (build or skip) and fold-release.yml (which nightly a stable
tag can take its build number from).
"""
import fnmatch
import sys

# Paths that are packaged even if another rule would call them docs (a README inside res/ or
# assets/ would still be in the APK). Checked first.
ALWAYS_APP = [
    "*/res/*", "res/*",
    "*/assets/*", "assets/*",
]

DOCS = [
    "docs/*",
    "*.md",
    "LICENSE", "LICENSE.*", "LICENSE-*", "NOTICE", "NOTICE.*",
    ".github/ISSUE_TEMPLATE/*",
    ".github/PULL_REQUEST_TEMPLATE*",
    ".github/pull_request_template*",
    # Example layout for Settings > Backup & restore > Import layout: not a Gradle source set and
    # not packaged; fold/tools/generate_layout_fixtures.py reads it to write the test fixtures.
    "fold/layouts/*",
]

TESTS = [
    "fold/tests/*",          # test source set (build.gradle: test.java.srcDirs), fixtures, goldens
    "*/src/test/*", "src/test/*",
    "*/src/androidTest/*", "src/androidTest/*",
]

RANK = {"docs": 0, "tests": 1, "app": 2}


def _match(path, patterns):
    # fnmatch's * crosses "/", so "docs/*" is docs/** and "*.md" is **/*.md
    return any(fnmatch.fnmatchcase(path, p) for p in patterns)


def classify_path(path):
    path = path.strip()
    if path.startswith("./"):
        path = path[2:]
    if path.startswith("docs/"):  # not a source set anywhere, whatever the file (docs/assets/*.png)
        return "docs"
    if _match(path, ALWAYS_APP):
        return "app"
    if _match(path, DOCS):
        return "docs"
    if _match(path, TESTS):
        return "tests"
    return "app"


def classify(paths):
    kind = "docs"
    for p in paths:
        if not p.strip():
            continue
        c = classify_path(p)
        if RANK[c] > RANK[kind]:
            kind = c
    return kind


# path -> class. One row per rule; a row's comment says why it is there.
TABLE = [
    ("docs/PLAN.md", "docs"),
    ("docs/assets/settings.png", "docs"),                # docs/** whatever the file type
    ("README.md", "docs"),
    ("CHANGELOG.md", "docs"),                            # read by fold-release at tag time, not packaged
    ("fold/signing/README.md", "docs"),
    ("wmshell/src/com/android/wm/shell/docs/README.md", "docs"),  # .md in a java dir isn't packaged
    ("LICENSE.txt", "docs"),
    ("NOTICE", "docs"),
    (".github/ISSUE_TEMPLATE/bug.yml", "docs"),
    ("fold/layouts/oneui-cover-example.json", "docs"),
    ("fold/tests/test/app/lawnchair/origamitests/DockPairsTest.kt", "tests"),
    ("fold/tests/screenshots/dock_cover.png", "tests"),  # screenshot golden
    ("fold/tests/fixtures/layouts/cover.json", "tests"),
    ("fold/tests/README.md", "docs"),
    ("compatLib/src/test/java/FooTest.kt", "tests"),
    ("lawnchair/src/androidTest/java/FooTest.kt", "tests"),
    ("tests/shared/com/android/launcher3/Foo.java", "app"),  # tests/shared is in main's java srcDirs
    ("lawnchair/src/app/lawnchair/LawnchairApp.kt", "app"),
    ("src/com/android/launcher3/Launcher.java", "app"),
    ("quickstep/src/com/android/quickstep/Foo.kt", "app"),
    ("fold/res/values/strings.xml", "app"),
    ("fold/AndroidManifest.xml", "app"),
    ("lawnchair/assets/notes.md", "app"),                # packaged asset, even as .md
    ("res/raw/readme.md", "app"),
    ("build.gradle", "app"),
    ("settings.gradle", "app"),
    ("gradle/libs.versions.toml", "app"),
    ("gradle.properties", "app"),
    ("proguard.pro", "app"),
    ("fold/signing/origami.lineage", "app"),
    (".github/workflows/fold.yml", "app"),
    (".github/scripts/classify_changes.py", "app"),
    ("core", "app"),                                     # submodule pointer (origami-core)
    ("platform_frameworks_libs_systemui", "app"),
    ("fold/tools/generate_settings_keys.py", "app"),     # unsure: build
    ("fastlane/metadata/android/en-US/title.txt", "app"),  # unsure: build
]

# whole change -> class (most expensive wins; empty is docs)
SETS = [
    ([], "docs"),
    (["docs/PLAN.md", "CHANGELOG.md"], "docs"),
    (["CHANGELOG.md", "fold/tests/screenshots/dock_cover.png"], "tests"),
    (["fold/tests/test/X.kt", "lawnchair/src/Y.kt"], "app"),
    (["README.md", ".github/workflows/fold.yml"], "app"),
]


def self_test():
    bad = []
    for path, want in TABLE:
        got = classify_path(path)
        if got != want:
            bad.append(f"{path}: want {want}, got {got}")
    for paths, want in SETS:
        got = classify(paths)
        if got != want:
            bad.append(f"{paths}: want {want}, got {got}")
    for b in bad:
        print(f"::error title=classify_changes self-test::{b}")
    print(f"classify_changes self-test: {len(TABLE) + len(SETS)} rows, {len(bad)} failed")
    return 1 if bad else 0


def main(argv):
    if "--self-test" in argv:
        return self_test()
    paths = [l.rstrip("\n") for l in sys.stdin if l.strip()]
    kind = classify(paths)
    if "--explain" in argv:
        print(f"{len(paths)} changed paths -> {kind}", file=sys.stderr)
        for c in ("app", "tests"):
            hits = [p for p in paths if classify_path(p) == c]
            if hits:
                print(f"  {c} ({len(hits)}):", file=sys.stderr)
                for p in hits[:25]:
                    print(f"    {p}", file=sys.stderr)
                if len(hits) > 25:
                    print(f"    … and {len(hits) - 25} more", file=sys.stderr)
    print(kind)
    return 0


if __name__ == "__main__":
    sys.exit(main(sys.argv[1:]))
