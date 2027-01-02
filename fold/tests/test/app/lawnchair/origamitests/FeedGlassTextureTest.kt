/*
 * Copyright (C) 2027 dawnofwar911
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

package app.lawnchair.origamitests

import app.lawnchair.blur.GLASS_TEXTURE_FILM
import app.lawnchair.blur.GLASS_TEXTURE_PAPER
import app.lawnchair.feed.FeedGlassExtras
import dev.dawnofwar911.core.protocol.GlassKeys
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.annotation.Config

/**
 * GlassKeys v2 (origami-core v0.5.0): the glass extras sent to Enhanced Feed carry Origami's
 * glass texture: glass.texture ("none" / "film" / "paper", always sent) and
 * glass.texture_intensity (Float 0..1), with glass.version 2; core v0.6.0 adds
 * glass.settings_link = true (Origami's OPEN_GLANCE_SETTINGS handles section "glass").
 */
@RunWith(OrigamiRobolectricRunner::class)
@Config(sdk = [36], shadows = [OrigamiShadowLauncherApps::class])
class FeedGlassTextureTest {

    private fun values(texture: String, intensity: Float) = FeedGlassExtras.Values(
        enabled = true,
        style = FeedGlassExtras.STYLE_LIQUID,
        radius = 40,
        capture = false,
        dark = true,
        texture = texture,
        textureIntensity = intensity,
    )

    @Test fun wireKeysComeFromCore() {
        assertEquals("dev.dawnofwar911.glass.texture", FeedGlassExtras.KEY_TEXTURE)
        assertEquals("dev.dawnofwar911.glass.texture_intensity", FeedGlassExtras.KEY_TEXTURE_INTENSITY)
        assertEquals("dev.dawnofwar911.glass.settings_link", FeedGlassExtras.KEY_SETTINGS_LINK)
        assertEquals(2, FeedGlassExtras.VERSION)
        assertEquals(GlassKeys.VERSION_TEXTURE, FeedGlassExtras.VERSION)
        // Origami's own style values are the wire values
        assertEquals(GlassKeys.TEXTURE_FILM, GLASS_TEXTURE_FILM)
        assertEquals(GlassKeys.TEXTURE_PAPER, GLASS_TEXTURE_PAPER)
    }

    @Test fun textureOffIsNoneWhateverTheStyle() {
        assertEquals("none", FeedGlassExtras.textureOf(false, GLASS_TEXTURE_FILM))
        assertEquals("none", FeedGlassExtras.textureOf(false, GLASS_TEXTURE_PAPER))
    }

    @Test fun textureOnSendsTheStyle() {
        assertEquals("film", FeedGlassExtras.textureOf(true, GLASS_TEXTURE_FILM))
        assertEquals("paper", FeedGlassExtras.textureOf(true, GLASS_TEXTURE_PAPER))
        // An unknown stored value falls back to the default grain
        assertEquals("film", FeedGlassExtras.textureOf(true, "glitter"))
    }

    @Test fun intensityIsPercentOverHundred() {
        assertEquals(0.2f, FeedGlassExtras.textureIntensityOf(20), 1e-6f)
        assertEquals(0f, FeedGlassExtras.textureIntensityOf(0), 1e-6f)
        assertEquals(1f, FeedGlassExtras.textureIntensityOf(100), 1e-6f)
        assertEquals(1f, FeedGlassExtras.textureIntensityOf(150), 1e-6f)
        assertEquals(0f, FeedGlassExtras.textureIntensityOf(-5), 1e-6f)
    }

    @Test fun bundleCarriesVersionTwoAndTexture() {
        val b = FeedGlassExtras.toBundle(values("paper", 0.35f))
        assertEquals(2, b.getInt(GlassKeys.KEY_VERSION))
        assertEquals("paper", b.getString(GlassKeys.KEY_TEXTURE))
        assertEquals(0.35f, b.getFloat(GlassKeys.KEY_TEXTURE_INTENSITY), 1e-6f)
        assertTrue(b.getBoolean(GlassKeys.KEY_ENABLED))
        assertEquals("liquid", b.getString(GlassKeys.KEY_STYLE))
        assertEquals(40, b.getInt(GlassKeys.KEY_RADIUS))
        assertTrue(b.getBoolean(GlassKeys.KEY_DARK))
        // Backdrop opacity stays the feed's own
        assertTrue(!b.containsKey(GlassKeys.KEY_OPACITY))
        // core v0.6.0: Origami opens Look › Glass & blur for section "glass"; version stays 2
        assertTrue(b.getBoolean(GlassKeys.KEY_SETTINGS_LINK))
    }

    @Test fun textureOffIsStillSent() {
        val b = FeedGlassExtras.toBundle(values("none", 0.2f))
        assertTrue(b.containsKey(GlassKeys.KEY_TEXTURE))
        assertEquals("none", b.getString(GlassKeys.KEY_TEXTURE))
        assertTrue(b.containsKey(GlassKeys.KEY_TEXTURE_INTENSITY))
    }

    @Test fun describeNamesBothKeysForTheDebugZip() {
        val line = FeedGlassExtras.describe(FeedGlassExtras.toBundle(values("film", 0.2f)))
        assertTrue(line, line.startsWith("glass v2 "))
        assertTrue(line, "texture=film" in line)
        assertTrue(line, "texture_intensity=0.2" in line)
        assertTrue(line, "settings_link=true" in line)
        // A change of texture changes the line, so OverlayCallbackImpl re-sends the attach
        val other = FeedGlassExtras.describe(FeedGlassExtras.toBundle(values("paper", 0.2f)))
        assertTrue(line != other)
    }
}
