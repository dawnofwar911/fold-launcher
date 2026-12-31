# Settings screenshots

Golden images for `SettingsScreenshotTest` (fold/tests/test/app/lawnchair/origamitests): the real
Settings pages rendered by Robolectric on the Galaxy Z Fold8 Ultra's cover (411x960 dp) and inner
(859x954 dp) sizes at xhdpi, English (UK), font scale 1.0. CI's unit test step compares each page
with its image here (Roborazzi verify); up to 0.5 % of pixels may differ.

A page that changes on purpose: take the new `*_actual.png` from the failed run's
`unit-test-report` artifact (`test-results/.../screenshots/`), drop the `_actual` suffix and commit
it here, or record locally:

    ./gradlew testLawnWithQuickstepFoldReleaseUnitTest --tests '*SettingsScreenshotTest*' -PorigamiRecordScreenshots
