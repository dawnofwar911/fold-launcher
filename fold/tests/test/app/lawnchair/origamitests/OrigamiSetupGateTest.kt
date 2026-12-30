package app.lawnchair.origamitests

import app.lawnchair.ui.preferences.destinations.OrigamiSetupGate
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * Origami first-run setup: only a fresh install that has never opened Settings or the app drawer
 * sees it; anyone upgrading or already using the launcher never does.
 */
class OrigamiSetupGateTest {

    private fun isNew(
        done: Boolean = false,
        settings: Boolean = false,
        drawer: Boolean = false,
        installed: Long = 1_000L,
        updated: Long = 1_000L,
    ) = OrigamiSetupGate.isNewUser(done, settings, drawer, installed, updated)

    @Test fun freshInstallSeesSetup() {
        assertTrue(isNew())
    }

    @Test fun existingUsersNeverSeeSetup() {
        assertFalse("already done", isNew(done = true))
        assertFalse("opened Settings before", isNew(settings = true))
        assertFalse("opened the app drawer before", isNew(drawer = true))
        assertFalse("upgraded in place", isNew(updated = 2_000L))
        assertFalse("unknown install time", isNew(installed = 0L, updated = 0L))
    }

    @Test fun prefKeyIsNew() {
        // A new key; no existing preference is renamed or reused.
        assertEquals("pref_origamiSetupDone", OrigamiSetupGate.PREF_SETUP_DONE)
    }
}
