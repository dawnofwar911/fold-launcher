package app.lawnchair.origamitests

import app.lawnchair.wallpaper.PreviewWallpaper
import app.lawnchair.wallpaper.PreviewWallpaper.Source
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * Alex (1 Jan 2027): Settings' previews showed a pink/orange gradient, never his live wallpaper.
 * Lawnchair used the live wallpaper service's thumbnail; previews now take Origami's own frames
 * ([PreviewWallpaper]) and fall back to the wallpaper's colours or the theme colour, never the
 * thumbnail.
 */
class PreviewWallpaperTest {

    private fun candidates(
        live: Boolean = true,
        access: Boolean = false,
        captureConnected: Boolean = false,
        hasFrame: Boolean = false,
        hasStill: Boolean = false,
        hasColours: Boolean = true,
    ) = PreviewWallpaper.candidates(live, access, captureConnected, hasFrame, hasStill, hasColours)

    @Test fun liveWallpaperPrefersTheFrameHomeLastShowed() {
        assertEquals(
            listOf(Source.LIVE_FRAME, Source.LIVE_CAPTURE, Source.GLASS_STILL, Source.COLOURS, Source.THEME),
            candidates(hasFrame = true, captureConnected = true, hasStill = true),
        )
        assertEquals(listOf(Source.LIVE_CAPTURE, Source.COLOURS, Source.THEME), candidates(captureConnected = true))
        assertEquals(listOf(Source.GLASS_STILL, Source.COLOURS, Source.THEME), candidates(hasStill = true))
    }

    @Test fun liveWallpaperWithoutShizukuFallsBackToColoursThenTheme() {
        assertEquals(listOf(Source.COLOURS, Source.THEME), candidates())
        assertEquals(listOf(Source.THEME), candidates(hasColours = false))
        // Wallpaper access doesn't help a live wallpaper
        assertEquals(candidates(), candidates(access = true))
    }

    @Test fun staticWallpaperReadsTheDrawableWithAccessElseItsFile() {
        assertEquals(listOf(Source.STATIC, Source.STATIC_FILE, Source.COLOURS, Source.THEME), candidates(live = false, access = true))
        assertEquals(listOf(Source.STATIC_FILE, Source.COLOURS, Source.THEME), candidates(live = false))
        assertEquals(listOf(Source.STATIC_FILE, Source.LIVE_CAPTURE, Source.COLOURS, Source.THEME), candidates(live = false, captureConnected = true))
        // A frame kept for a live wallpaper is never used for a static one
        assertFalse(Source.LIVE_FRAME in candidates(live = false, hasFrame = true, hasStill = true))
    }

    @Test fun everyListEndsWithTheThemeColour() {
        for (live in listOf(true, false)) for (a in listOf(true, false)) for (c in listOf(true, false)) for (f in listOf(true, false)) {
            val list = candidates(live = live, access = a, captureConnected = c, hasFrame = f, hasStill = f, hasColours = a)
            assertEquals(Source.THEME, list.last())
            assertEquals(list.size, list.toSet().size)
        }
    }

    @Test fun sourceKeysAreWhatTheLogSays() {
        assertEquals(listOf("static", "static_file", "live_frame", "live_capture", "glass_still", "colours", "theme"), Source.entries.map { it.key })
    }

    @Test fun aBlackCaptureShowsNothing() {
        assertFalse(PreviewWallpaper.showsSomething(IntArray(0)))
        assertFalse(PreviewWallpaper.showsSomething(IntArray(400) { 0xFF000000.toInt() }))
        assertFalse(PreviewWallpaper.showsSomething(IntArray(400) { 0x00FFFFFF }))
        // A dark wallpaper with some light in it is kept
        assertTrue(PreviewWallpaper.showsSomething(IntArray(400) { if (it % 10 == 0) 0xFF803020.toInt() else 0xFF050505.toInt() }))
        assertTrue(PreviewWallpaper.showsSomething(IntArray(400) { 0xFFE05A20.toInt() }))
    }

    @Test fun framesAreKeptPerWallpaperAndScreen() {
        assertNull(PreviewWallpaper.frameKey(null, "INNER"))
        assertNull(PreviewWallpaper.frameKey("", "INNER"))
        val inner = PreviewWallpaper.frameKey("com.samsung.android.wallpaper.live/.Video#42", "INNER")
        val cover = PreviewWallpaper.frameKey("com.samsung.android.wallpaper.live/.Video#42", "COVER")
        val other = PreviewWallpaper.frameKey("com.samsung.android.wallpaper.live/.Video#43", "INNER")
        assertEquals("com.samsung.android.wallpaper.live_.Video_42_INNER", inner)
        assertNotEquals(inner, cover)
        assertNotEquals(inner, other)
    }
}
