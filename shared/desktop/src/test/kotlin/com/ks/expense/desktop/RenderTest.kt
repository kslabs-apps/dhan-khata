package com.ks.expense.desktop

import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performTextInput
import androidx.compose.ui.test.runComposeUiTest
import java.nio.file.Files
import org.junit.Test

@OptIn(ExperimentalTestApi::class)
class RenderTest {
    private val dir = Files.createTempDirectory("render")
    private val lock = DesktopLock(dir.resolve("lock"), DeviceKey(FakeStore(), dir.resolve("ref")), iterations = 210_000)
    private val settings = DesktopSettings(dir.resolve("settings")).apply { language = "en" }

    @Test
    fun settingUpAPinOpensTheApp() = runComposeUiTest {
        setContent { DesktopRoot(lock, settings) }
        onNodeWithText("Protect your ledger").assertIsDisplayed()
        repeat(2) {
            onNodeWithTag("secret").performTextInput("2468")
            onNodeWithTag("submit").performClick()
        }
        waitUntil(timeoutMillis = 10_000) { lock.isSetUp }
        waitForIdle()
        onNodeWithText("Lock now").performClick()
        onNodeWithTag("secret").assertIsDisplayed()
    }

    @Test
    fun theLanguageAndThemeDropDownsChangeAtOnce() = runComposeUiTest {
        setContent { DesktopRoot(lock, settings) }
        onNodeWithText("Settings").performClick()
        onNodeWithTag("theme").performClick()
        onNodeWithText("Dark").performClick()
        onNodeWithTag("language").performClick()
        onNodeWithText("हिंदी").performClick()
        onNodeWithText("सेटिंग").assertIsDisplayed()
        check(settings.language == "hi" && settings.theme.storedValue == "dark")
    }
}
