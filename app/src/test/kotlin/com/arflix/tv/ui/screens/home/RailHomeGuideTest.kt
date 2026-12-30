package com.arflix.tv.ui.screens.home

import android.app.Application
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertIsFocused
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.performClick
import androidx.compose.ui.unit.dp
import com.arflix.tv.data.model.IptvProgram
import org.junit.Assert.assertEquals
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.ConscryptMode

@RunWith(RobolectricTestRunner::class)
@ConscryptMode(ConscryptMode.Mode.OFF)
@Config(sdk = [33], application = Application::class, qualifiers = "w960dp-h540dp-xhdpi")
class RailHomeGuideTest {
    @get:Rule val compose = createComposeRule()

    @Test fun followsTheHomeCursorToTheLastCardAndBackWithoutLosingSelection() {
        val now = System.currentTimeMillis()
        val cards = (0..9).map { index ->
            GuideTile(GUIDE_NOW, "id$index", "Test channel", null,
                IptvProgram("Programme $index", startUtcMillis = now - 60_000, endUtcMillis = now + 60_000))
        }
        val guide = HomeGuide("demo", cards.associateBy { it.key })
        val position = mutableIntStateOf(0)
        var selected: String? = null
        compose.setContent {
            CompositionLocalProvider(LocalHomeGuide provides guide) {
                HomeGuideRow(guide.rows.single(), position.intValue, 36.dp, 0, false) {
                    selected = it.status
                }
            }
        }
        listOf(0, 1, 9, 0).forEach { index ->
            compose.runOnIdle { position.intValue = index }
            compose.waitForIdle()
            compose.onNodeWithContentDescription("Programme $index,", substring = true)
                .assertIsDisplayed().assertIsFocused().performClick()
            compose.runOnIdle { assertEquals(cards[index].key, selected) }
        }
    }
}
