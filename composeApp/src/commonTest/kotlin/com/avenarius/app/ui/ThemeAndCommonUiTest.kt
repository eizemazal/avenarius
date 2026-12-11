package com.avenarius.app.ui

import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.size
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalUriHandler
import androidx.compose.ui.platform.UriHandler
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.unit.dp
import com.avenarius.app.ui.components.Avatar
import com.avenarius.app.ui.components.CenteredSpinner
import com.avenarius.app.ui.components.ErrorText
import com.avenarius.app.ui.components.LinkedText
import com.avenarius.app.ui.components.OnlineDot
import com.avenarius.app.ui.components.SmallSpinner
import com.avenarius.app.ui.components.clickableRow
import com.avenarius.app.ui.components.initials
import com.avenarius.app.ui.components.openUriSafely
import com.avenarius.app.ui.components.senderNameColor
import com.avenarius.app.ui.theme.Accent
import com.avenarius.app.ui.theme.AvenariusColors
import com.avenarius.app.ui.theme.AvenariusTheme
import com.avenarius.app.ui.theme.ThemeMode
import com.avenarius.app.ui.theme.accentOf
import com.avenarius.app.ui.theme.isDark
import com.avenarius.app.ui.theme.isLightTheme
import com.avenarius.app.ui.theme.onScrim
import com.avenarius.app.ui.theme.prefValue
import com.avenarius.app.ui.theme.rotateHue
import com.avenarius.app.ui.theme.themeModeOf
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNotNull
import kotlin.test.assertTrue

@OptIn(ExperimentalTestApi::class)
class ThemeAndCommonUiTest {
    @Test
    fun themeModesAccentsAndHueRotation() {
        for (mode in ThemeMode.entries) {
            assertEquals(mode, themeModeOf(mode.prefValue()))
        }
        assertEquals(ThemeMode.SYSTEM, themeModeOf("unexpected"))

        for (accent in Accent.entries) {
            assertEquals(accent, accentOf(accent.name))
            assertTrue(accent.label.isNotBlank())
            assertNotNull(accent.light.primary)
            assertNotNull(accent.light.onPrimary)
            assertNotNull(accent.light.container)
            assertNotNull(accent.light.onContainer)
            assertNotNull(accent.dark.primary)
            assertNotNull(accent.partner)
        }
        assertEquals(Accent.BLUE, accentOf(null))
        assertEquals(Accent.BLUE, accentOf("UNKNOWN"))
        assertNotNull(AvenariusColors)

        // rotateHue branches: d == 0f (black & grey), max == red, max == green, max == blue, negative turn
        assertEquals(Color.Black, Color.Black.rotateHue(90f))
        val grey = Color(0.5f, 0.5f, 0.5f, 0.8f).rotateHue(45f)
        assertEquals(0.8f, grey.alpha, 0.01f)
        assertNotNull(Color(1f, 0.2f, 0.1f).rotateHue(120f))
        assertNotNull(Color(0.1f, 0.9f, 0.2f).rotateHue(-60f))
        assertNotNull(Color(0.2f, 0.1f, 0.95f).rotateHue(240f))
        assertNotNull(Color(0.9f, 0.1f, 0.8f).rotateHue(30f))
    }

    @kotlin.test.BeforeTest
    fun setUp() = ensureBuildFingerprint()

    @Test
    fun avenariusThemeAndAllAppIconsRender(): Unit =
        runSupportedComposeUiTest {
            var observedLight = false
            var observedDark = true
            var scrimColor: Color? = null
            var darkSystemMode: Boolean? = null

            setContent {
                darkSystemMode = ThemeMode.SYSTEM.isDark()
                assertTrue(ThemeMode.DARK.isDark())
                assertFalse(ThemeMode.LIGHT.isDark())

                Column {
                    for (accent in Accent.entries) {
                        AvenariusTheme(dark = false, accent = accent, uiScale = 1f, fontScale = 1f) {
                            observedLight = isLightTheme()
                            scrimColor = MaterialTheme.colorScheme.onScrim
                        }
                        AvenariusTheme(dark = true, accent = accent, uiScale = 1.1f, fontScale = 1.05f) {
                            observedDark = isLightTheme()
                        }
                    }

                    AvenariusTheme(dark = true, accent = Accent.BLUE, uiScale = 1f, fontScale = 1f) {
                        val icons =
                            listOf(
                                AppIcons.Back,
                                AppIcons.More,
                                AppIcons.Send,
                                AppIcons.Retry,
                                AppIcons.Close,
                                AppIcons.Edit,
                                AppIcons.Play,
                                AppIcons.Pause,
                                AppIcons.Attach,
                                AppIcons.Mic,
                                AppIcons.VideoNote,
                                AppIcons.Open,
                                AppIcons.Search,
                                AppIcons.Reply,
                                AppIcons.Copy,
                                AppIcons.Forward,
                                AppIcons.Delete,
                                AppIcons.Expand,
                                AppIcons.Collapse,
                                AppIcons.Delivered,
                                AppIcons.Read,
                                AppIcons.Chats,
                                AppIcons.Contacts,
                                AppIcons.Settings,
                                AppIcons.ChatsSelected,
                                AppIcons.ContactsSelected,
                                AppIcons.SettingsSelected,
                                AppIcons.Muted,
                                AppIcons.Unmuted,
                                AppIcons.Pin,
                                AppIcons.QrScan,
                                AppIcons.Lock,
                                AppIcons.Clean,
                                AppIcons.Info,
                                AppIcons.Logout,
                                AppIcons.HideOnline,
                                AppIcons.ScrollDown,
                                AppIcons.Call,
                                AppIcons.VideoCall,
                                AppIcons.CallEnd,
                                AppIcons.MicOff,
                                AppIcons.Video,
                                AppIcons.VideoOff,
                                AppIcons.SwitchCamera,
                                AppIcons.SpeakerOn,
                                AppIcons.SpeakerOff,
                            )
                        Row {
                            icons.forEach { painter ->
                                Icon(painter, contentDescription = null, modifier = Modifier.size(16.dp))
                            }
                        }
                        Text("Иконки загружены")
                    }
                }
            }

            onNodeWithText("Иконки загружены").assertIsDisplayed()
            assertTrue(observedLight)
            assertFalse(observedDark)
            assertEquals(Color.White, scrimColor)
            assertNotNull(darkSystemMode)
        }

    @Test
    fun commonUiComponentsLinksAvatarsAndImageCache(): Unit =
        runSupportedComposeUiTest {
            assertEquals("АП", initials("Анна Петрова Сергеевна"))
            assertEquals("7", initials("  7  "))
            assertEquals("?", initials("   ---  "))

            ImageDiskCache.instance = null
            assertTrue(ImageDiskCache.sizeBytes >= 0L)
            ImageDiskCache.clear()

            val openedUris = mutableListOf<String>()
            val fakeUriHandler =
                object : UriHandler {
                    override fun openUri(uri: String) {
                        if (uri == "throw://boom") error("unhandled scheme")
                        openedUris += uri
                    }
                }
            fakeUriHandler.openUriSafely("https://example.org")
            fakeUriHandler.openUriSafely("mailto:test@example.org")
            fakeUriHandler.openUriSafely("tel:+79990001122")
            fakeUriHandler.openUriSafely("ivan@example.ru")
            fakeUriHandler.openUriSafely("plain-relative")
            fakeUriHandler.openUriSafely("throw://boom")
            assertEquals(
                listOf(
                    "https://example.org",
                    "mailto:test@example.org",
                    "tel:+79990001122",
                    "mailto:ivan@example.ru",
                    "plain-relative",
                ),
                openedUris,
            )
            openedUris.clear()

            var avatarClicks = 0
            var rowClicks = 0
            val internalLinks = mutableListOf<String>()
            var senderCol: Color? = null

            setContent {
                CompositionLocalProvider(LocalUriHandler provides fakeUriHandler) {
                    AvenariusTheme(dark = false, accent = Accent.TEAL, uiScale = 1f, fontScale = 1f) {
                        senderCol = senderNameColor("Алексей")
                        Column {
                            Avatar(name = "Иван Петров", url = null, size = 44.dp, onClick = { avatarClicks++ }, online = true)
                            Avatar(name = "Анна", url = "test://ava.jpg", size = 40.dp, onClick = null, online = false)
                            OnlineDot(avatarSize = 40.dp)
                            ErrorText(null)
                            ErrorText("Текст ошибки")
                            Row(Modifier.clickableRow { rowClicks++ }) {
                                Text("Нажми строку")
                            }
                            LinkedText(
                                text = "Просто текст без ссылок",
                                style = MaterialTheme.typography.bodyMedium,
                                color = MaterialTheme.colorScheme.onSurface,
                            )
                            LinkedText(
                                text = "Ввод https://max.ru/join/abc и ivan@mail.ru и example.com/docs конец",
                                style = MaterialTheme.typography.bodyMedium,
                                color = MaterialTheme.colorScheme.onSurface,
                            )
                            LinkedText(
                                text = "https://max.ru/join/internal",
                                style = MaterialTheme.typography.bodyMedium,
                                color = MaterialTheme.colorScheme.onSurface,
                                onInternalLink = {
                                    internalLinks += it
                                    true
                                },
                            )
                            LinkedText(
                                text = "ivan@mail.ru",
                                style = MaterialTheme.typography.bodyMedium,
                                color = MaterialTheme.colorScheme.onSurface,
                                onInternalLink = { false },
                            )
                            LinkedText(
                                text = "example.com/path",
                                style = MaterialTheme.typography.bodyMedium,
                                color = MaterialTheme.colorScheme.onSurface,
                            )
                        }
                    }
                }
            }

            assertNotNull(senderCol)
            onNodeWithText("ИП").assertIsDisplayed().performClick()
            assertEquals(1, avatarClicks)
            onNodeWithContentDescription("Анна").assertIsDisplayed()
            onNodeWithText("Текст ошибки").assertIsDisplayed()
            onNodeWithText("Нажми строку").performClick()
            assertEquals(1, rowClicks)

            onNodeWithText("https://max.ru/join/internal").performClick()
            assertEquals(listOf("https://max.ru/join/internal"), internalLinks)

            onNodeWithText("ivan@mail.ru").performClick()
            onNodeWithText("example.com/path").performClick()
            assertEquals(listOf("mailto:ivan@mail.ru", "https://example.com/path"), openedUris)
        }

    @Test
    fun spinnersRenderWithoutHanging(): Unit =
        runSupportedComposeUiTest {
            mainClock.autoAdvance = false
            setContent {
                AvenariusTheme(dark = true, accent = Accent.GREEN, uiScale = 1f, fontScale = 1f) {
                    Column {
                        SmallSpinner()
                        CenteredSpinner()
                    }
                }
            }
            mainClock.advanceTimeByFrame()
        }
}
