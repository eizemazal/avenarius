#!/usr/bin/env python3
# patch27: "Отправить позже" — долгое нажатие на кнопку отправки в чате
# показывает меню (15 минут / 1 час), сообщение сохраняется и уходит
# само даже если выйти из чата (пока жив процесс приложения).
import os
import re
import sys

BASE = os.path.expanduser("~/avenarius/composeApp/src/commonMain/kotlin/com/avenarius/app")
VM_PATH = os.path.join(BASE, "ui/AppViewModel.kt")
CHAT_PATH = os.path.join(BASE, "ui/screens/ChatScreen.kt")


def fail(msg):
    print(f"ОШИБКА: {msg}")
    sys.exit(1)


# ───────────────────────── AppViewModel.kt ─────────────────────────

with open(VM_PATH, encoding="utf-8") as f:
    vm = f.read()

if "class ScheduledSend" not in vm:
    anchor = (
        "    /** \"Вы отключили пароль\". */\n"
        "    DONE_REMOVED,\n"
        "}\n"
    )
    if anchor not in vm:
        fail("не нашёл конец enum TwoFaStep в AppViewModel.kt (DONE_REMOVED)")
    data_class = anchor + (
        "\n"
        "/** One \"Отправить позже\" entry: a message queued to send automatically at [dueAt]. */\n"
        "data class ScheduledSend(\n"
        "    val chatId: Long,\n"
        "    val text: String,\n"
        "    val dueAt: Long,\n"
        "    val cid: Long,\n"
        ")\n"
        "\n"
        "@OptIn(kotlin.io.encoding.ExperimentalEncodingApi::class)\n"
        "private fun String.encodeScheduledText(): String =\n"
        "    kotlin.io.encoding.Base64.encode(this.encodeToByteArray())\n"
        "\n"
        "@OptIn(kotlin.io.encoding.ExperimentalEncodingApi::class)\n"
        "private fun String.decodeScheduledText(): String =\n"
        "    kotlin.io.encoding.Base64.decode(this).decodeToString()\n"
    )
    vm = vm.replace(anchor, data_class, 1)
else:
    print("ScheduledSend уже добавлен, пропускаю этот шаг.")

if "private val scheduledSends" not in vm:
    anchor2 = "    private var draftFlushJob: Job? = null\n"
    if anchor2 not in vm:
        fail("не нашёл 'private var draftFlushJob: Job? = null' в AppViewModel.kt")
    insert = anchor2 + (
        "\n"
        "    // \"Отправить позже\": очередь сообщений, ждущих своего времени; хранится в\n"
        "    // Prefs, чтобы пережить перезапуск, и досылается фоновым циклом ниже — даже\n"
        "    // если чат (или всё приложение) уже закрыт, пока жив процесс.\n"
        "    private val scheduledSends: MutableList<ScheduledSend> = loadScheduledSends().toMutableList()\n"
        "\n"
        "    init {\n"
        "        viewModelScope.launch {\n"
        "            while (isActive) {\n"
        "                flushDueScheduledSends()\n"
        "                delay(20_000)\n"
        "            }\n"
        "        }\n"
        "    }\n"
        "\n"
        "    /** Ставит [text] в очередь на отправку в текущий чат через [delayMillis]. */\n"
        "    fun sendMessageLater(text: String, delayMillis: Long) {\n"
        "        val chat = _state.value.currentChat ?: return\n"
        "        val trimmed = text.trim()\n"
        "        if (trimmed.isEmpty()) return\n"
        "        scheduledSends.add(ScheduledSend(chat.id, trimmed, nowMillis() + delayMillis, nextCid()))\n"
        "        saveScheduledSends()\n"
        "    }\n"
        "\n"
        "    private suspend fun flushDueScheduledSends() {\n"
        "        val now = nowMillis()\n"
        "        val due = scheduledSends.filter { it.dueAt <= now }\n"
        "        if (due.isEmpty()) return\n"
        "        due.forEach { item ->\n"
        "            scheduledSends.remove(item)\n"
        "            runCatching { client.sendMessage(item.chatId, item.text, item.cid, null) }\n"
        "                .getOrNull()\n"
        "                ?.let { sent ->\n"
        "                    _state.update { s ->\n"
        "                        if (s.currentChat?.id == item.chatId && s.messages.none { it.id == sent.id }) {\n"
        "                            s.copy(messages = s.messages + sent)\n"
        "                        } else {\n"
        "                            s\n"
        "                        }\n"
        "                    }\n"
        "                }\n"
        "        }\n"
        "        saveScheduledSends()\n"
        "    }\n"
        "\n"
        "    private fun loadScheduledSends(): List<ScheduledSend> =\n"
        "        prefs.storage.getString(KEY_SCHEDULED_SENDS)\n"
        "            ?.split('|')\n"
        "            ?.mapNotNull { entry ->\n"
        "                val parts = entry.split(';')\n"
        "                if (parts.size != 4) return@mapNotNull null\n"
        "                runCatching {\n"
        "                    ScheduledSend(\n"
        "                        chatId = parts[0].toLong(),\n"
        "                        dueAt = parts[1].toLong(),\n"
        "                        cid = parts[2].toLong(),\n"
        "                        text = parts[3].decodeScheduledText(),\n"
        "                    )\n"
        "                }.getOrNull()\n"
        "            } ?: emptyList()\n"
        "\n"
        "    private fun saveScheduledSends() {\n"
        "        val encoded =\n"
        "            scheduledSends.joinToString(\"|\") {\n"
        "                \"${it.chatId};${it.dueAt};${it.cid};${it.text.encodeScheduledText()}\"\n"
        "            }.ifEmpty { null }\n"
        "        prefs.storage.putString(KEY_SCHEDULED_SENDS, encoded)\n"
        "    }\n"
    )
    vm = vm.replace(anchor2, insert, 1)
else:
    print("scheduledSends уже добавлен, пропускаю этот шаг.")

if "KEY_SCHEDULED_SENDS" not in vm.split("companion object")[-1].split("const val DEMO_CODE")[0] and "const val KEY_SCHEDULED_SENDS" not in vm:
    anchor3 = '        const val DEMO_CODE = "00000"\n'
    if anchor3 not in vm:
        fail("не нашёл 'const val DEMO_CODE' в companion object AppViewModel.kt")
    vm = vm.replace(
        anchor3,
        anchor3 + '        const val KEY_SCHEDULED_SENDS = "scheduled_sends"\n',
        1,
    )

with open(VM_PATH, "w", encoding="utf-8") as f:
    f.write(vm)
print("AppViewModel.kt пропатчен.")

# ───────────────────────── ChatScreen.kt ─────────────────────────

with open(CHAT_PATH, encoding="utf-8") as f:
    chat = f.read()

changed = False

# 1. opt-in для combinedClickable (экспериментальный API) — на уровне файла.
if "@file:OptIn(androidx.compose.foundation.ExperimentalFoundationApi::class)" not in chat:
    m = re.search(r"^package [^\n]+\n", chat, re.M)
    if not m:
        fail("не нашёл строку package в ChatScreen.kt")
    chat = (
        chat[: m.start()]
        + "@file:OptIn(androidx.compose.foundation.ExperimentalFoundationApi::class)\n\n"
        + chat[m.start():]
    )
    changed = True

# 2. импорты.
needed_imports = [
    "import androidx.compose.foundation.combinedClickable",
    "import androidx.compose.material3.DropdownMenu",
    "import androidx.compose.material3.DropdownMenuItem",
    "import androidx.compose.runtime.getValue",
    "import androidx.compose.runtime.setValue",
    "import androidx.compose.runtime.mutableStateOf",
    "import androidx.compose.runtime.remember",
]
m = re.search(r"^package [^\n]+\n", chat, re.M)
if not m:
    fail("не нашёл строку package в ChatScreen.kt (шаг 2)")
insert_at = m.end()
for imp in needed_imports:
    if imp not in chat:
        chat = chat[:insert_at] + imp + "\n" + chat[insert_at:]
        insert_at += len(imp) + 1
        changed = True

# 3. новый параметр onSendLater сразу после onSend: (String) -> Unit,
if "onSendLater:" not in chat:
    pat = re.compile(r"([ \t]*)onSend:\s*\(String\)\s*->\s*Unit,[ \t]*\n")
    m = pat.search(chat)
    if not m:
        fail("не нашёл параметр 'onSend: (String) -> Unit,' в ChatScreen.kt")
    indent = m.group(1)
    chat = chat[: m.end()] + f"{indent}onSendLater: (String, Long) -> Unit = {{ _, _ -> }},\n" + chat[m.end():]
    changed = True
else:
    print("onSendLater уже есть в параметрах ChatScreen.kt, пропускаю.")

# 4. var showSchedule перед Box с кнопкой отправки.
if "var showSchedule by remember" not in chat:
    pat = re.compile(
        r"Box\(\s*\n\s*Modifier\s*\n\s*\.size\(if \(voiceRecordingSupported"
    )
    m = pat.search(chat)
    if not m:
        fail("не нашёл Box(...) кнопки отправки (voiceRecordingSupported) в ChatScreen.kt")
    # индент берём от начала строки, на которой стоит "Box("
    line_start = chat.rfind("\n", 0, m.start()) + 1
    indent = chat[line_start:m.start()]
    chat = (
        chat[:line_start]
        + f"{indent}var showSchedule by remember {{ mutableStateOf(false) }}\n"
        + chat[line_start:]
    )
    changed = True
else:
    print("showSchedule уже объявлена, пропускаю.")

# 5. clickable -> combinedClickable с долгим нажатием.
if "onLongClick = { showSchedule = true }" not in chat:
    pat = re.compile(
        r"(if \(canSend\) \{\s*\n\s*)Modifier\.clickable \{(\s*\n\s*if \(recording\) \{)"
    )
    m = pat.search(chat)
    if not m:
        fail("не нашёл 'if (canSend) { Modifier.clickable { if (recording) {' в ChatScreen.kt")
    chat = (
        chat[: m.start()]
        + m.group(1)
        + "Modifier.combinedClickable(onLongClick = { showSchedule = true }) {"
        + m.group(2)
        + chat[m.end():]
    )
    changed = True
else:
    print("combinedClickable уже подключён, пропускаю.")

# 6. меню DropdownMenu внутри Box кнопки отправки.
if "DropdownMenu(expanded = showSchedule" not in chat:
    pat = re.compile(
        r"(contentAlignment = Alignment\.Center,\s*\n[ \t]*\)\s*\{\s*\n)([ \t]*)if \(sendingAttachment\)"
    )
    m = pat.search(chat)
    if not m:
        fail("не нашёл 'contentAlignment = Alignment.Center, ) { if (sendingAttachment)' в ChatScreen.kt")
    indent = m.group(2)
    menu = (
        f"{indent}DropdownMenu(expanded = showSchedule, onDismissRequest = {{ showSchedule = false }}) {{\n"
        f"{indent}    DropdownMenuItem(\n"
        f'{indent}        text = {{ Text("Через 15 минут") }},\n'
        f"{indent}        onClick = {{\n"
        f"{indent}            showSchedule = false\n"
        f"{indent}            onSendLater(draft, 15 * 60_000L)\n"
        f'{indent}            draft = ""\n'
        f'{indent}            onDraftChange("")\n'
        f"{indent}        }},\n"
        f"{indent}    )\n"
        f"{indent}    DropdownMenuItem(\n"
        f'{indent}        text = {{ Text("Через 1 час") }},\n'
        f"{indent}        onClick = {{\n"
        f"{indent}            showSchedule = false\n"
        f"{indent}            onSendLater(draft, 60 * 60_000L)\n"
        f'{indent}            draft = ""\n'
        f'{indent}            onDraftChange("")\n'
        f"{indent}        }},\n"
        f"{indent}    )\n"
        f"{indent}}}\n"
    )
    chat = chat[: m.end(1)] + menu + m.group(2) + "if (sendingAttachment)" + chat[m.end():]
    changed = True
else:
    print("DropdownMenu уже добавлен, пропускаю.")

if not changed:
    print("ChatScreen.kt: всё уже применено, файл не менялся.")
else:
    with open(CHAT_PATH, "w", encoding="utf-8") as f:
        f.write(chat)
    print("ChatScreen.kt пропатчен.")

print()
print("Готово. Дальше нужно найти место, где вызывается композер с onSend = ...,")
print("и прокинуть туда onSendLater = viewModel::sendMessageLater. Для этого пришли:")
print()
print("grep -n 'onSend = ' composeApp/src/commonMain/kotlin/com/avenarius/app/ui/screens/ChatScreen.kt")
print()
print("Пересобирай: ./gradlew :composeApp:compileDebugKotlinAndroid")
