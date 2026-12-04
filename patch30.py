#!/usr/bin/env python3
# patch30: «Завтра в 9:00» в меню "Отправить позже".
# Без новых библиотек и expect/actual: локальное время берётся из formatClock().
import os
import re
import shutil
import sys

BASE = os.path.expanduser(
    "~/avenarius/composeApp/src/commonMain/kotlin/com/avenarius/app/ui"
)
TIME = os.path.join(BASE, "Time.kt")
CHAT = os.path.join(BASE, "screens", "ChatScreen.kt")

FUNC = '''
/**
 * Миллисекунд от сейчас до завтрашних 09:00 по местному времени.
 * Локальные часы берутся из [formatClock], поэтому отдельный доступ к часовому
 * поясу не нужен; второй проход поправляет сдвиг в день перехода на летнее время.
 */
fun delayUntilTomorrowNine(): Long {
    val now = nowMillis()
    val (h, m) = formatClock(now).split(":").map { it.toInt() }
    val sinceMidnight = (h * 60L + m) * 60_000L + now % 60_000L
    var target = now - sinceMidnight + 33 * 3_600_000L
    val (th, tm) = formatClock(target).split(":").map { it.toInt() }
    target += (9 * 60 - (th * 60 + tm)) * 60_000L
    return (target - now).coerceAtLeast(60_000L)
}
'''

ITEM = '''{i}DropdownMenuItem(
{i}    text = {{ Text("Завтра в 9:00") }},
{i}    onClick = {{
{i}        showSchedule = false
{i}        onSendLater(draft, delayUntilTomorrowNine())
{i}        draft = ""
{i}        onDraftChange("")
{i}    }},
{i})
'''


def read(p):
    with open(p, encoding="utf-8") as f:
        return f.read()


def write(p, s):
    with open(p, "w", encoding="utf-8") as f:
        f.write(s)


time_src = read(TIME)
chat = read(CHAT)

if "Завтра в 9:00" in chat:
    print("Уже применено, ничего не делаю.")
    sys.exit(0)

pat = re.compile(
    r'([ \t]*)DropdownMenuItem\(\s*text = \{ Text\("Через 1 час"\) \},'
    r'.*?onSendLater\(draft, 60 \* 60_000L\)\s*draft = ""\s*'
    r'onDraftChange\(""\)\s*\},\s*\)\n',
    re.S,
)
m = pat.search(chat)
if not m:
    print('ОШИБКА: не нашёл пункт "Через 1 час" в ChatScreen.kt')
    sys.exit(1)

for p in (TIME, CHAT):
    shutil.copy(p, p + ".bak30")

chat = chat[: m.end()] + ITEM.format(i=m.group(1)) + chat[m.end():]

imp = "import com.avenarius.app.ui.delayUntilTomorrowNine"
if imp not in chat:
    chat, n = re.subn(
        r"(package com\.avenarius\.app\.ui\.screens\n)", r"\1\n" + imp + "\n", chat, 1
    )
    if n == 0:
        print("ОШИБКА: не нашёл package в ChatScreen.kt")
        sys.exit(1)

if "fun delayUntilTomorrowNine" not in time_src:
    write(TIME, time_src.rstrip("\n") + "\n" + FUNC)

write(CHAT, chat)
print("Готово. Бэкапы: *.bak30. Собирай: ./gradlew :composeApp:assembleDebug")
