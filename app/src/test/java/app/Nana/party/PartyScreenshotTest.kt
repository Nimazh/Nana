package app.Nana.party

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onRoot
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.unit.dp
import androidx.test.ext.junit.runners.AndroidJUnit4
import app.Nana.data.Track
import app.Nana.data.TrackSource
import app.Nana.ui.screens.PartyActions
import app.Nana.ui.screens.PartyContent
import app.Nana.ui.theme.Nana
import app.Nana.ui.theme.NanaPalette
import app.Nana.ui.theme.NanaTheme
import com.github.takahirom.roborazzi.captureRoboImage
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

@RunWith(AndroidJUnit4::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(qualifiers = "w390dp-h844dp-xxhdpi")
class PartyScreenshotTest {
    @get:Rule val compose = createComposeRule()
    private val item = PartyItem("i", 1, "Low Tide Letters", "Nima Z", 214_000, "audio/mpeg")
    private val tracks = listOf(
        Track("ms:1", "content://media/1", "Low Tide Letters", "Nima Z", "Shore", "k", 214_000, TrackSource.DEVICE, 0, null, fileName = "a.mp3"),
        Track("ms:2", "content://media/2", "شب", "سارا", "Night", "k2", 188_000, TrackSource.DEVICE, 0, null, fileName = "b.m4a"),
    )

    private fun shot(name: String, rtl: Boolean = false, state: PartyUiState) {
        compose.setContent {
            CompositionLocalProvider(LocalLayoutDirection provides if (rtl) LayoutDirection.Rtl else LayoutDirection.Ltr) {
                NanaTheme(NanaPalette.Default) {
                    Box(Modifier.fillMaxSize().background(Nana.Sheet).padding(top = 24.dp)) { PartyContent(state, "Nima", tracks, PartyActions()) }
                }
            }
        }
        compose.onRoot().captureRoboImage("build/outputs/roborazzi/party_$name.png")
    }

    private val host = PartyUiState(PartyRole.HOST, PartyPhase.HOSTING, roomName = "Nima", addresses = listOf("192.168.43.1"), port = 40123, item = item,
        requests = listOf(JoinRequest("g2", "Sara", null, "482 913")), members = listOf(Member("g1", "Ali", null, false)))
    private val guest = PartyUiState(PartyRole.GUEST, PartyPhase.IN_SYNC, addresses = listOf("192.168.43.1"), port = 40123, item = item,
        members = listOf(Member("g1", "Ali", null, false), Member("g3", "Sara", null, false)), syncErrorMs = -12, rttMs = 9)

    @Test fun p01_landing() = shot("01_landing", state = PartyUiState())
    @Test fun p02_host() = shot("02_host", state = host)
    @Test fun p03_guestAwaiting() = shot("03_guest_awaiting", state = PartyUiState(PartyRole.GUEST, PartyPhase.AWAITING_APPROVAL, addresses = listOf("192.168.43.1"), port = 40123, code = "482 913"))
    @Test fun p04_guestInSync() = shot("04_guest_in_sync", state = guest)
    @Test fun p05_ended() = shot("05_ended", state = PartyUiState(phase = PartyPhase.ENDED, endReason = PartyEndReason.HOST_LOST))

    @Config(qualifiers = "fa-w390dp-h844dp-xxhdpi")
    @Test fun p06_hostRtlPersian() = shot("06_host_fa_rtl", rtl = true, state = host)
    @Config(qualifiers = "fa-w390dp-h844dp-xxhdpi")
    @Test fun p07_landingRtlPersian() = shot("07_landing_fa_rtl", rtl = true, state = PartyUiState())
    @Config(qualifiers = "fa-w390dp-h844dp-xxhdpi")
    @Test fun p08_guestRtlPersian() = shot("08_guest_fa_rtl", rtl = true, state = guest)
}
