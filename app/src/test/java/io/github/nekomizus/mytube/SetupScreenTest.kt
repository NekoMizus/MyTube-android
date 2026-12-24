package io.github.nekomizus.mytube

import androidx.compose.ui.test.*
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35], qualifiers = "w320dp-h640dp")
class SetupScreenTest {
    @get:Rule val compose = createAndroidComposeRule<MainActivity>()

    @Test fun retainsAddressAndPortOnRotationAndRejectsConflictingInput() {
        compose.waitUntil(10000) { compose.onAllNodes(hasSetTextAction()).fetchSemanticsNodes().size == 2 }
        val fields = compose.onAllNodes(hasSetTextAction())
        fields[0].performTextInput("http://192.168.1.5:5000")
        fields[1].performTextInput("5001")
        compose.activityRule.scenario.recreate()
        compose.onNodeWithText("http://192.168.1.5:5000").assertExists()
        compose.onNodeWithText("5001").assertExists()
        compose.onNodeWithText("Connect").performScrollTo().performClick()
        compose.onNodeWithText("The ports differ.", substring = true).assertExists()
        fields[1].performTextClearance()
        compose.onNodeWithText("HTTP sends credentials", substring = true).assertExists()
    }
}
