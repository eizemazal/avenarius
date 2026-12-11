package com.avenarius.app.ui

import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.width
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.assertIsEnabled
import androidx.compose.ui.test.assertIsNotEnabled
import androidx.compose.ui.test.getUnclippedBoundsInRoot
import androidx.compose.ui.test.hasSetTextAction
import androidx.compose.ui.test.onAllNodesWithContentDescription
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.test.performTextReplacement
import androidx.compose.ui.unit.dp
import com.avenarius.app.model.Sticker
import com.avenarius.app.model.StickerSet
import com.avenarius.app.model.StickerShelf
import com.avenarius.app.ui.components.SheetAction
import com.avenarius.app.ui.screens.PollFormSheet
import com.avenarius.app.ui.screens.StickerSheet
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

@OptIn(ExperimentalTestApi::class)
class ComposerSheetsUiTest {
    @Test
    fun longSheetActionLabelWrapsInANarrowMenu(): Unit =
        runSupportedComposeUiTest {
            val longLabel = "Отметить все сообщения в этом диалоге как непрочитанные"
            setContent {
                MaterialTheme {
                    Column(Modifier.width(180.dp)) {
                        SheetAction(AppIcons.Add, "OK") {}
                        SheetAction(AppIcons.Add, longLabel) {}
                    }
                }
            }

            val shortLabel = onNodeWithText("OK", useUnmergedTree = true).getUnclippedBoundsInRoot()
            val wrappedLabel = onNodeWithText(longLabel, useUnmergedTree = true).getUnclippedBoundsInRoot()
            assertTrue(wrappedLabel.bottom - wrappedLabel.top > shortLabel.bottom - shortLabel.top)
        }

    @Test
    fun pollRequiresTwoAnswersAndSubmitsQuestionAndSelectedSettings(): Unit =
        runSupportedComposeUiTest {
            var submitted: Triple<String, List<String>, Int>? = null
            setContent {
                MaterialTheme {
                    PollFormSheet(
                        onCreate = { question, answers, settings -> submitted = Triple(question, answers, settings) },
                        onDismiss = {},
                    )
                }
            }

            val create = onNodeWithText("Создать")
            val inputs = onAllNodes(hasSetTextAction())
            val question = "Which time works? ".repeat(12)
            create.assertIsNotEnabled()
            inputs[0].performTextReplacement(question)
            inputs[1].performTextReplacement("Morning")
            create.assertIsNotEnabled()
            inputs[2].performTextReplacement("Afternoon")
            create.assertIsEnabled()

            onNodeWithText("Добавить ответ").performScrollTo().performClick()
            inputs[3].performScrollTo().performTextReplacement("Evening")
            onAllNodesWithContentDescription("Убрать ответ")[1].performScrollTo().performClick()
            onNodeWithText("Анонимный").performScrollTo().performClick()
            onNodeWithText("Несколько ответов").performScrollTo().performClick()
            onNodeWithText("Можно переголосовать").performScrollTo().performClick()
            create.performScrollTo().performClick()

            runOnIdle {
                assertEquals(Triple(question.take(200), listOf("Morning", "Evening"), 3), submitted)
            }
        }

    @Test
    fun stickerSheetLoadsRecentThenSelectedSetAndSendsOnlyLoadedStickers(): Unit =
        runSupportedComposeUiTest {
            val recent = Sticker(1, "")
            val selected = Sticker(2, "")
            val set = StickerSet(7, "Коты", iconUrl = null, stickerIds = listOf(selected.id))
            var shelf by mutableStateOf<StickerShelf?>(null)
            var stickers by mutableStateOf(mapOf(recent.id to recent))
            val loads = mutableListOf<List<Long>>()
            val sent = mutableListOf<Sticker>()
            setContent {
                MaterialTheme {
                    StickerSheet(shelf, stickers, onLoad = { loads.add(it) }, onSend = { sent.add(it) }, onDismiss = {})
                }
            }

            val sticker = onNodeWithContentDescription("Стикер")
            sticker.assertDoesNotExist()
            runOnIdle { shelf = StickerShelf(sets = emptyList(), recent = emptyList()) }
            onNodeWithText("У вас пока нет стикеров.", substring = true).assertExists()
            runOnIdle {
                assertEquals(emptyList(), loads)
                shelf = StickerShelf(sets = listOf(set), recent = listOf(recent.id))
            }
            sticker.performClick()

            onNodeWithText("К").performClick()
            sticker.assertDoesNotExist()
            runOnIdle {
                assertEquals(listOf(listOf(recent.id), listOf(selected.id)), loads)
                assertEquals(listOf(recent), sent)
                stickers = stickers + (selected.id to selected)
            }
            sticker.performClick()

            runOnIdle { assertEquals(listOf(recent, selected), sent) }
        }
}
