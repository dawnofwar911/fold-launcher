package app.lawnchair.origamitests

import app.lawnchair.blur.GlassSource
import app.lawnchair.preferences.ScreenScope
import app.lawnchair.preferences.ScreenScope.Screen
import app.lawnchair.preferences.scope.SettingScopes
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * Build 372 (Alex, 31 Dec): the inner screen's wide At a Glance lost its frosted plate whenever
 * Shizuku's session closed, because a live wallpaper could only be blurred from Shizuku frames.
 * Glass now blurs a still of the live wallpaper until Shizuku is back ([GlassSource]); and the
 * Glass and blur keys are one value for both screens since the per-screen trim.
 */
class GlassSourceTest {

    private fun decide(
        compositor: Boolean = false,
        live: Boolean = true,
        staticAccess: Boolean = false,
        captureOn: Boolean = true,
        captureReady: Boolean = false,
        hasStill: Boolean = false,
        hasThumbnail: Boolean = false,
    ) = GlassSource.decide(compositor, live, staticAccess, captureOn, captureReady, hasStill, hasThumbnail)

    @Test fun compositorWinsWhateverTheWallpaper() {
        assertEquals(GlassSource.COMPOSITOR, decide(compositor = true))
        assertEquals(GlassSource.COMPOSITOR, decide(compositor = true, live = false))
        assertEquals(GlassSource.COMPOSITOR, decide(compositor = true, captureOn = false))
    }

    @Test fun staticWallpaperNeedsAccess() {
        assertEquals(GlassSource.STATIC_COPY, decide(live = false, staticAccess = true))
        assertEquals(GlassSource.NONE, decide(live = false, staticAccess = false))
        // Shizuku and stills are only for live wallpapers
        assertEquals(GlassSource.NONE, decide(live = false, captureReady = true, hasStill = true, hasThumbnail = true))
    }

    @Test fun liveWallpaperWithShizukuUsesLiveFrames() {
        assertEquals(GlassSource.LIVE_CAPTURE, decide(captureReady = true))
        assertEquals(GlassSource.LIVE_CAPTURE, decide(captureReady = true, hasStill = true, hasThumbnail = true))
        assertFalse(GlassSource.LIVE_CAPTURE.isStillForLive)
    }

    @Test fun shizukuDownKeepsGlassWithAStill() {
        // The regression: Shizuku not running must not leave glass with nothing to blur
        assertEquals(GlassSource.LIVE_STILL, decide(hasStill = true))
        assertEquals(GlassSource.LIVE_STILL, decide(hasStill = true, hasThumbnail = true))
        assertEquals(GlassSource.LIVE_THUMBNAIL, decide(hasThumbnail = true))
        assertTrue(GlassSource.LIVE_STILL.blurs && GlassSource.LIVE_STILL.isStillForLive)
        assertTrue(GlassSource.LIVE_THUMBNAIL.blurs && GlassSource.LIVE_THUMBNAIL.isStillForLive)
        // Nothing kept and no preview: plain look (the Glance plate is then a visible tint)
        assertEquals(GlassSource.NONE, decide())
        assertFalse(GlassSource.NONE.blurs)
    }

    @Test fun stillsOnlyForThoseWhoTurnedTheCaptureOn() {
        assertEquals(GlassSource.NONE, decide(captureOn = false, hasStill = true, hasThumbnail = true))
    }

    @Test fun thumbnailMustBeAPictureNotAnIcon() {
        assertTrue(GlassSource.usableThumbnail(512, 900))
        assertFalse(GlassSource.usableThumbnail(96, 96))
        assertFalse(GlassSource.usableThumbnail(0, 0))
    }

    @Test fun stillKeySeparatesScreensAndWallpapers() {
        val inner = GlassSource.stillKey("com.samsung/.Live#12", 2256, 2504)
        val cover = GlassSource.stillKey("com.samsung/.Live#12", 1080, 2520)
        val other = GlassSource.stillKey("com.samsung/.Live#13", 2256, 2504)
        assertNotEquals(inner, cover)
        assertNotEquals(inner, other)
        assertTrue(inner!!.all { it.isLetterOrDigit() || it in "._-x" })
        assertTrue(inner.endsWith("_2256x2504"))
        assertNull(GlassSource.stillKey(null, 100, 100))
        assertNull(GlassSource.stillKey("a", 0, 100))
    }

    @Test fun stillsKeptAtMostOnceAMinute() {
        assertTrue(GlassSource.stillDue(0L, 5_000L))
        assertFalse(GlassSource.stillDue(10_000L, 10_000L + GlassSource.STILL_SAVE_INTERVAL_MS - 1))
        assertTrue(GlassSource.stillDue(10_000L, 10_000L + GlassSource.STILL_SAVE_INTERVAL_MS))
    }

    /**
     * Stage F2 moved Glass and blur to its own page; the per-screen trim (31 Dec) made it one value
     * for both screens: every glass key resolves to the same stored key on either screen.
     */
    @Test fun glassKeysAreSharedAfterTheTrim() {
        val shared = listOf(
            "pref_glassBlurEnabled", "pref_glassBlurStyle", "pref_glassBlurRadius", "pref_glassMaxOpacity",
            "pref_glassTextureEnabled", "pref_glassTextureIntensity", "pref_glassTextureStyle",
            "pref_glassSurfaceWallpaper", "pref_glassSurfaceDock", "pref_glassSurfaceSearch",
            "pref_glassSurfaceFolders", "pref_glassSurfacePopups", "pref_glassSurfaceWidgets",
            "pref_glassSurfaceDrawer", "pref_glassSurfaceSheets",
        )
        for (key in shared) {
            assertFalse(key, SettingScopes.isPerScreen(key))
            assertTrue(key, key in app.lawnchair.preferences.scope.PerScreenTrim.MOVED_GLASS)
            assertEquals(key, key, ScreenScope.keyFor(key, Screen.COVER))
            assertEquals(key, key, ScreenScope.keyFor(key, Screen.INNER))
        }
        // One value for both screens: the capture itself
        for (key in listOf("pref_glassLiveWallpaperCapture", "pref_glassLiveWallpaperFps")) {
            assertFalse(key, SettingScopes.isPerScreen(key))
            assertEquals(key, key, ScreenScope.keyFor(key, Screen.INNER))
        }
        // The Glance plate is per screen (Alex, 31 Dec 2026: on for the inner screen, off for the cover)
        for (key in listOf("pref_foldGlanceBoldPlate", "pref_foldGlanceBoldPlateFrosted")) {
            assertTrue(key, SettingScopes.isPerScreen(key))
            assertEquals(key, key + SettingScopes.INNER_SUFFIX, ScreenScope.keyFor(key, Screen.INNER))
            assertEquals(key, key, ScreenScope.keyFor(key, Screen.COVER))
        }
    }
}
