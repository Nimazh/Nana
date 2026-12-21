package app.Nana

import androidx.compose.ui.test.*
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.foundation.layout.PaddingValues
import androidx.test.ext.junit.runners.AndroidJUnit4
import app.Nana.profile.AvatarChoice
import app.Nana.profile.ProfileUi
import app.Nana.ui.screens.ProfileActions
import app.Nana.ui.screens.ProfileScreen
import app.Nana.ui.theme.NanaTheme
import org.junit.Assert.*
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith

@RunWith(AndroidJUnit4::class)
@org.robolectric.annotation.Config(qualifiers = "w390dp-h844dp-xxhdpi")
class ProfileUiTest {
    @get:Rule val compose = createComposeRule()

    @Test fun pickerSavesTheSelectionAndCancelRestores() {
        val saved = mutableListOf<AvatarChoice?>()
        compose.setContent { NanaTheme { ProfileScreen(ProfileUi(name = "Nima"), null, null, ProfileActions(onSaveAvatar = { saved += it }), PaddingValues()) } }
        compose.onNodeWithText("Change picture").performClick()
        compose.onNodeWithContentDescription("Moon").performClick()
        compose.onNodeWithText("Save").performClick()
        compose.waitForIdle()
        assertEquals(listOf<AvatarChoice?>(AvatarChoice.Preset("nana_pfp_02")), saved)
        compose.onNodeWithText("Change picture").performClick()
        compose.onNodeWithContentDescription("Soda Cat").performClick()
        compose.onNodeWithText("Cancel").performClick()
        compose.waitForIdle()
        assertEquals("cancel commits nothing", 1, saved.size)
        compose.onNodeWithText("Change picture").assertExists()
    }
}
