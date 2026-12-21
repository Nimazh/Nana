package app.Nana

import androidx.datastore.preferences.core.*
import app.Nana.data.*
import app.Nana.ui.theme.AccentPreset
import org.junit.Assert.*
import org.junit.Test

/** Users upgrading from 0.5.x keep every choice they made and get safe defaults for everything new. */
class PrefsDefaultsTest {
    @Test fun freshInstallDefaults() {
        val p = PreferencesStore.read(emptyPreferences())
        assertEquals(PlaybackPrefs(), p.playback)
        assertTrue(p.playback.pauseOnDisconnect)
        assertFalse(p.playback.resumeOnBluetooth)
        assertFalse(p.playback.fadePlayPause)
        assertEquals(1f, p.playback.speed)
        assertEquals(Normalization.OFF, p.playback.normalization)
        assertFalse(p.eq.enabled)
        assertEquals(30, p.library.minDurationSec)
        assertEquals(DefaultArtistSeparators, p.library.separators)
        assertEquals(PlayerBackground.ARTWORK_GRADIENT, p.playerBackground)
        assertFalse(p.materialYou)
        assertTrue("crash capture on by default", p.crashLog)
        assertFalse("debug log off by default", p.debugLog)
        assertEquals(TrackSort.TITLE, p.tracksSort)
        assertTrue(p.tracksAscending)
        assertEquals(setOf(NotificationAction.LIKE, NotificationAction.SHUFFLE), p.notificationActions)
    }

    @Test fun upgradedUserKeepsOldChoices() {
        val old = mutablePreferencesOf(
            booleanPreferencesKey("onboarding_done") to true, stringPreferencesKey("user_name") to "Nima",
            booleanPreferencesKey("show_demo") to false, booleanPreferencesKey("glass_blur") to true,
            stringPreferencesKey("accent") to "CORAL", booleanPreferencesKey("reduce_motion") to true,
            stringPreferencesKey("sort_order") to "RECENT",
        )
        val p = PreferencesStore.read(old)
        assertTrue(p.onboardingDone); assertEquals("Nima", p.userName); assertFalse(p.showDemo)
        assertEquals(true, p.glassBlur); assertEquals(AccentPreset.CORAL, p.theme.accent); assertTrue(p.reduceMotion)
        assertEquals(SortOrder.RECENT, p.sort)
        assertEquals(PlaybackPrefs(), p.playback)
        assertEquals(PlayerBackground.ARTWORK_GRADIENT, p.playerBackground)
    }

    @Test fun garbageValuesFallBackToDefaults() {
        val bad = mutablePreferencesOf(
            stringPreferencesKey("player_background") to "NEON", floatPreferencesKey("playback_speed") to 9f,
            stringPreferencesKey("eq_bands") to "1,x,,3", stringSetPreferencesKey("notification_actions") to setOf("LIKE", "BOGUS"),
        )
        val p = PreferencesStore.read(bad)
        assertEquals(PlayerBackground.ARTWORK_GRADIENT, p.playerBackground)
        assertEquals(2f, p.playback.speed)
        assertEquals(listOf(1, 3), p.eq.bands)
        assertEquals(setOf(NotificationAction.LIKE), p.notificationActions)
    }
}
