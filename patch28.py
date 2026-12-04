#!/usr/bin/env python3
# patch28: чинит return@clickable -> return@combinedClickable в кнопке
# отправки (сломалось после patch27, который заменил Modifier.clickable
# на Modifier.combinedClickable для долгого нажатия).
import os
import re
import sys

PATH = os.path.expanduser(
    "~/avenarius/composeApp/src/commonMain/kotlin/com/avenarius/app/ui/screens/ChatScreen.kt"
)

with open(PATH, encoding="utf-8") as f:
    content = f.read()

pat = re.compile(
    r"(Modifier\.combinedClickable\(onLongClick = \{ showSchedule = true \}\) \{"
    r"(?:(?!\}\s*\}\s*else \{).)*?)return@clickable",
    re.S,
)

m = pat.search(content)
if not m:
    if "return@combinedClickable" in content:
        print("Уже исправлено, ничего не делаю.")
        sys.exit(0)
    print("ОШИБКА: не нашёл 'return@clickable' внутри блока combinedClickable")
    sys.exit(1)

fixed = content[: m.end() - len("return@clickable")] + "return@combinedClickable" + content[m.end():]

with open(PATH, "w", encoding="utf-8") as f:
    f.write(fixed)

print("Готово. Пересобирай: ./gradlew :composeApp:compileDebugKotlinAndroid")
