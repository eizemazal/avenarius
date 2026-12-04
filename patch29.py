#!/usr/bin/env python3
# patch29: подключает onSendLater = viewModel::sendMessageLater рядом с
# onSend = viewModel::sendMessage в App.kt, чтобы "Отправить позже" реально
# работало (patch27 добавил параметр со значением по умолчанию-заглушкой).
import os
import re
import sys

PATH = os.path.expanduser(
    "~/avenarius/composeApp/src/commonMain/kotlin/com/avenarius/app/ui/App.kt"
)

with open(PATH, encoding="utf-8") as f:
    content = f.read()

if "onSendLater = viewModel::sendMessageLater" in content:
    print("Уже подключено, ничего не делаю.")
    sys.exit(0)

pat = re.compile(r"([ \t]*)onSend = viewModel::sendMessage,[ \t]*\n")
m = pat.search(content)
if not m:
    print("ОШИБКА: не нашёл 'onSend = viewModel::sendMessage,' в App.kt")
    sys.exit(1)

indent = m.group(1)
content = (
    content[: m.end()]
    + f"{indent}onSendLater = viewModel::sendMessageLater,\n"
    + content[m.end():]
)

with open(PATH, "w", encoding="utf-8") as f:
    f.write(content)

print("Готово. Пересобирай: ./gradlew :composeApp:assembleDebug")
