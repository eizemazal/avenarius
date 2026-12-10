package com.avenarius.app.util

import androidx.compose.foundation.layout.Column
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertIsEnabled
import androidx.compose.ui.test.assertIsNotEnabled
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performTextClearance
import androidx.compose.ui.test.performTextInput
import androidx.compose.ui.unit.dp
import com.avenarius.app.data.InMemoryStorage
import com.avenarius.app.data.Prefs
import com.avenarius.app.data.normalizeSpreadsheetPhoneDigits
import com.avenarius.app.model.UserInfo
import com.avenarius.app.net.DemoMaxApi
import com.avenarius.app.ui.AppIcons
import com.avenarius.app.ui.AppViewModel
import com.avenarius.app.ui.Screen
import com.avenarius.app.ui.normalizeContactPhone
import com.avenarius.app.ui.requestCode
import com.avenarius.app.ui.runSupportedComposeUiTest
import com.avenarius.app.ui.screens.ContactNameDialog
import com.avenarius.app.ui.screens.RoundCallButton
import com.avenarius.app.ui.screens.formatDuration
import com.avenarius.app.ui.screens.formatFileSize
import com.avenarius.app.ui.screens.formatVoiceDuration
import com.avenarius.app.ui.screens.linkInfoActions
import com.avenarius.app.ui.theme.Accent
import com.avenarius.app.ui.theme.AvenariusTheme
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.test.UnconfinedTestDispatcher
import kotlinx.coroutines.test.resetMain
import kotlinx.coroutines.test.setMain
import kotlin.test.AfterTest
import kotlin.test.BeforeTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertTrue

@OptIn(ExperimentalTestApi::class, ExperimentalCoroutinesApi::class)
class TextFormattersAndUiDeduplicationTest {
    private val testDispatcher = UnconfinedTestDispatcher()

    @BeforeTest
    fun setUp() {
        Dispatchers.setMain(testDispatcher)
    }

    @AfterTest
    fun tearDown() {
        Dispatchers.resetMain()
    }

    @Test
    fun phoneCharacterPredicatesAndNormalizersCoverAllBranches() {
        assertFalse(containsOnlyPhoneChars(""))
        assertFalse(containsOnlyPhoneChars("   "))
        assertTrue(containsOnlyPhoneChars("+7 (900)\u00A0000-11.22"))
        assertFalse(containsOnlyPhoneChars("+7 900 ext 5"))
        assertTrue(isPhonePunctuationOrDigit('('))
        assertFalse(isPhonePunctuationOrDigit('x'))

        // Russian domestic digit normalization
        assertEquals("79000001122", normalizeRussianPhoneDigits("89000001122"))
        assertNull(normalizeRussianPhoneDigits("89000001122", allowLeadingEight = false))
        assertEquals("79000001122", normalizeRussianPhoneDigits("79000001122", allowLeadingEight = false))
        assertEquals("79000001122", normalizeRussianPhoneDigits("9000001122"))
        assertNull(normalizeRussianPhoneDigits("15550109999"))
        assertNull(normalizeRussianPhoneDigits("12345"))

        // E.164 normalization (shared with normalizeContactPhone & requestCode)
        assertEquals("", normalizeE164Phone("   "))
        assertEquals("+79000001122", normalizeE164Phone("8 (900) 000-11-22"))
        assertEquals("+79000001122", normalizeE164Phone("900 000-11-22"))
        assertEquals("+79000001122", normalizeE164Phone("+7 900 000-11-22"))
        assertEquals("+15550109999", normalizeE164Phone("+1 (555) 010-9999"))
        // Explicit international '+81...' (e.g. Japan, 11 digits) must not be rewritten to '+7...'
        assertEquals("+81901234567", normalizeE164Phone("+81 90-1234-567"))
        assertEquals(normalizeE164Phone("8 (900) 000-11-22"), normalizeContactPhone("8 (900) 000-11-22"))

        // Spreadsheet phone digit normalization
        assertNull(normalizeSpreadsheetPhoneDigits("  "))
        assertEquals("79000001122", normalizeSpreadsheetPhoneDigits("8 (900) 000-11-22"))
        assertEquals("79000001122", normalizeSpreadsheetPhoneDigits("900-000-11-22"))
        assertEquals("491512345678", normalizeSpreadsheetPhoneDigits("+49 151 2345678"))
        assertNull(normalizeSpreadsheetPhoneDigits("491512345678"))
    }

    @Test
    fun requestCodeNormalizesDomesticEightPrefixForDemoAndNetwork() {
        val storage = InMemoryStorage()
        val vm = AppViewModel(prefs = Prefs(storage), realClient = DemoMaxApi(), ioDispatcher = testDispatcher)
        // Domestic 8-prefixed demo number normalizes to +79990000000 via unified normalizeContactPhone
        vm.requestCode("8 (999) 000-00-00")
        assertEquals(Screen.CODE, vm.state.value.screen)
    }

    @Test
    fun durationAndByteFormattersCoverDecimalBinaryHoursAndPadding() {
        assertEquals("0:00", formatElapsedDuration(-15L))
        assertEquals("0:07", formatElapsedDuration(7L))
        assertEquals("00:07", formatElapsedDuration(7L, zeroPadMinutes = true))
        assertEquals("12:34", formatElapsedDuration(754L, zeroPadMinutes = true))
        assertEquals("65:05", formatElapsedDuration(3905L, includeHours = false))
        assertEquals("1:05:05", formatElapsedDuration(3905L, includeHours = true))

        assertEquals("0:09", formatVoiceDuration(9))
        assertEquals("0:00", formatVoiceDuration(-3))
        assertEquals("2:05", formatDuration(125))
        assertEquals("2:03:04", formatDuration(7384))

        // Decimal SI bytes (file attachments)
        assertEquals("0 Б", formatByteCount(-100L))
        assertEquals("999 Б", formatByteCount(999L))
        assertEquals("1 КБ", formatByteCount(1_000L))
        assertEquals("2.4 МБ", formatByteCount(2_450_000L))
        assertEquals("2.4 МБ", formatFileSize(2_450_000L))

        // Binary 1024 bytes with comma separator (settings cache row)
        assertEquals("1023 Б", formatByteCount(1023L, binaryUnits = true, decimalComma = true))
        assertEquals("42 КБ", formatByteCount(42L * 1024L, binaryUnits = true, decimalComma = true))
        assertEquals("1,5 МБ", formatByteCount(1536L * 1024L, binaryUnits = true, decimalComma = true))
    }

    @Test
    fun contactNameDialogSplitsOrPreservesNamesAndValidatesInput() =
        runSupportedComposeUiTest {
            var submitted: Pair<String, String>? = null
            var dismissed = 0
            val splitUser = UserInfo(id = 10L, name = "Alex Mercer", firstName = null, lastName = null)

            setContent {
                AvenariusTheme(dark = false, accent = Accent.VIOLET, fontScale = 1f, uiScale = 1f) {
                    ContactNameDialog(
                        user = splitUser,
                        title = "Добавить контакт",
                        confirmLabel = "Добавить",
                        onConfirm = { first, last -> submitted = first to last },
                        onDismiss = { dismissed++ },
                    )
                }
            }

            onNodeWithText("Добавить контакт").assertIsDisplayed()
            onNodeWithText("Alex").assertIsDisplayed()
            onNodeWithText("Mercer").assertIsDisplayed()
            onNodeWithText("Добавить").assertIsEnabled()

            // Clearing first name disables confirm button
            onNodeWithText("Alex").performTextClearance()
            onNodeWithText("Добавить").assertIsNotEnabled()

            // Entering new first name re-enables confirm and submits both fields
            onNodeWithText("Имя").performTextInput("Jordan")
            onNodeWithText("Добавить").assertIsEnabled().performClick()
            assertEquals("Jordan" to "Mercer", submitted)
            assertEquals(1, dismissed)
        }

    @Test
    fun contactNameDialogWithKnownFirstNameOnlyAndLinkActionsAndRoundCallButton() =
        runSupportedComposeUiTest {
            var showDialog by mutableStateOf(true)
            var dismissed = false
            var copiedLink: String? = null
            var sharedLink: String? = null
            var roundClicks = 0
            val singleNameUser = UserInfo(id = 11L, name = "Mononym Title", firstName = "Mononym", lastName = null)

            setContent {
                AvenariusTheme(dark = false, accent = Accent.VIOLET, fontScale = 1f, uiScale = 1f) {
                    val emptyActions = linkInfoActions(link = null, onCopy = {})
                    val presentActions =
                        linkInfoActions(
                            link = "https://example.org/invite",
                            onCopy = { copiedLink = it },
                            onShare = { sharedLink = it },
                        )
                    Column {
                        Text("emptyCount=${emptyActions.size}")
                        presentActions.forEach { action ->
                            TextButton(onClick = action.onClick) { Text(action.label) }
                        }
                        RoundCallButton(
                            icon = AppIcons.Call,
                            bg = Color.Green,
                            onClick = { roundClicks++ },
                            contentDescription = "Круглая кнопка звонка",
                            size = 64.dp,
                            iconSize = 28.dp,
                        )
                    }
                    if (showDialog) {
                        ContactNameDialog(
                            user = singleNameUser,
                            title = "Изменить контакт",
                            confirmLabel = "Сохранить",
                            onConfirm = { _, _ -> },
                            onDismiss = {
                                dismissed = true
                                showDialog = false
                            },
                        )
                    }
                }
            }

            onNodeWithText("Mononym").assertIsDisplayed()
            onNodeWithText("Отмена").performClick()
            assertTrue(dismissed)

            onNodeWithText("emptyCount=0").assertIsDisplayed()

            onNodeWithText("Скопировать ссылку").performClick()
            assertEquals("https://example.org/invite", copiedLink)

            onNodeWithText("Поделиться ссылкой").performClick()
            assertEquals("https://example.org/invite", sharedLink)

            onNodeWithContentDescription("Круглая кнопка звонка").performClick()
            assertEquals(1, roundClicks)
        }
}
