package app.Nana

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.*
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onRoot
import androidx.compose.ui.unit.dp
import androidx.test.ext.junit.runners.AndroidJUnit4
import app.Nana.data.LrcParser
import app.Nana.playback.PlaybackAnchor
import app.Nana.ui.lyrics.*
import app.Nana.ui.theme.NanaTheme
import com.github.takahirom.roborazzi.captureRoboImage
import kotlinx.coroutines.flow.MutableStateFlow
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

/** The lyrics area alone. Words written for these pictures. */
@RunWith(AndroidJUnit4::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [34], qualifiers = "w390dp-h560dp-xhdpi")
class LyricsScreenshotTest {
    @get:Rule val compose = createComposeRule()
    private fun shot(name: String, fa: Boolean = false, font: Float = 1f, content: @Composable () -> Unit) {
        if (fa) RuntimeEnvironment.setQualifiers("+fa-ldrtl"); RuntimeEnvironment.setFontScale(font)
        compose.setContent { NanaTheme { Box(Modifier.fillMaxSize().background(Brush.verticalGradient(listOf(Color(0xFF5A2A18), Color(0xFF120804)))).padding(24.dp)) { content() } } }
        compose.waitForIdle(); compose.onRoot().captureRoboImage("build/outputs/roborazzi/lyrics_$name.png")
    }
    private val mixed = "[00:01.00]شب آرام است و پنجره باز\n[00:05.00]Stay with me tonight, دوست من\n[00:09.00]گفتی: «تا ساعت ۱۲ می‌مانم»\n[00:13.00]اَز این کوچه تا آن سَرِ دنیا\n[00:17.00]Every little light is on\n[00:21.00]خیلی‌خیلی‌دورترازآنچه‌فکرمی‌کردیم‌ورفتیم‌تاته‌جهان"
    @Composable private fun Words(text: String, ms: Long) = LyricsView(LyricsUi.Ready(LrcParser.parse(text)!!), MutableStateFlow(PlaybackAnchor(ms)))

    @Test fun mixedPersian() = shot("mixed_fa", fa = true) { Words(mixed, 9_100) }
    @Test fun largeText() = shot("large_text_fa", fa = true, font = 1.6f) { Words(mixed, 5_100) }
    @Test fun plain() = shot("plain_fa", fa = true) { Words(mixed.replace(Regex("\\[.*?]"), ""), 0) }
    @Test fun emptyEn() = shot("empty_en") { LyricsView(LyricsUi.None, MutableStateFlow(PlaybackAnchor()), empty = LyricsEmptyActions({}, {})) }
    @Test fun emptyFa() = shot("empty_fa", fa = true) { LyricsView(LyricsUi.None, MutableStateFlow(PlaybackAnchor()), empty = LyricsEmptyActions({}, {})) }
}
