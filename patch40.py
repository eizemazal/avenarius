#!/usr/bin/env python3
# patch40: iOS-хранилище (NSUserDefaults + файлы в Documents/blobs) и точка входа
# MainViewController (ComposeUIViewController -> App(viewModel)).
# Только новые файлы; существующие не трогаем.
import os
import sys

ROOT = os.path.expanduser("~/avenarius/composeApp/src/iosMain/kotlin/com/avenarius/app")

FILES = {}

FILES["data/IosStorage.kt"] = (
    "class IosStorage",
    r'''@file:OptIn(BetaInteropApi::class, ExperimentalForeignApi::class)

package com.avenarius.app.data

import kotlinx.cinterop.BetaInteropApi
import kotlinx.cinterop.ExperimentalForeignApi
import platform.Foundation.NSData
import platform.Foundation.NSDocumentDirectory
import platform.Foundation.NSFileManager
import platform.Foundation.NSSearchPathForDirectoriesInDomains
import platform.Foundation.NSString
import platform.Foundation.NSTemporaryDirectory
import platform.Foundation.NSUTF8StringEncoding
import platform.Foundation.NSUserDefaults
import platform.Foundation.NSUserDomainMask
import platform.Foundation.create
import platform.Foundation.dataWithContentsOfFile
import platform.Foundation.stringWithContentsOfFile
import platform.Foundation.writeToFile

/**
 * iOS-реализация [AppStorage]: ключи и значения лежат в NSUserDefaults, блобы
 * (кэш истории сообщений) в отдельных файлах Documents/blobs, по одному на имя.
 */
class IosStorage : AppStorage {
    private val defaults = NSUserDefaults.standardUserDefaults
    private val fm = NSFileManager.defaultManager

    private val blobDir: String by lazy {
        val docs = NSSearchPathForDirectoriesInDomains(NSDocumentDirectory, NSUserDomainMask, true).firstOrNull() as? String
        "${docs ?: NSTemporaryDirectory()}/blobs"
    }

    private fun ensureDir() {
        fm.createDirectoryAtPath(blobDir, withIntermediateDirectories = true, attributes = null, error = null)
    }

    /** Имя приходит от нас, но разделитель не должен вывести за пределы каталога. */
    private fun pathOf(name: String): String = blobDir + "/" + name.replace(Regex("[^A-Za-z0-9_.-]"), "_")

    override fun getString(key: String): String? = defaults.stringForKey(key)

    override fun putString(
        key: String,
        value: String?,
    ) {
        if (value == null) defaults.removeObjectForKey(key) else defaults.setObject(value, forKey = key)
    }

    override fun readBlob(name: String): String? =
        runCatching { NSString.stringWithContentsOfFile(pathOf(name), encoding = NSUTF8StringEncoding, error = null) }.getOrNull()

    override fun writeBlob(
        name: String,
        value: String,
    ) {
        runCatching {
            ensureDir()
            // atomically = true: запись через временный файл, обрыв не оставит обрезанную копию.
            NSString.create(string = value).writeToFile(pathOf(name), atomically = true, encoding = NSUTF8StringEncoding, error = null)
        }
    }

    override fun deleteBlob(name: String) {
        runCatching { fm.removeItemAtPath(pathOf(name), error = null) }
    }

    override fun deleteAllBlobs() {
        runCatching { fm.removeItemAtPath(blobDir, error = null) }
    }

    override fun blobsSizeBytes(): Long =
        runCatching {
            val names = fm.contentsOfDirectoryAtPath(blobDir, error = null).orEmpty()
            names.sumOf { n -> (NSData.dataWithContentsOfFile("$blobDir/$n")?.length?.toLong() ?: 0L) }
        }.getOrDefault(0L)
}
''',
)

FILES["MainViewController.kt"] = (
    "fun MainViewController",
    r'''package com.avenarius.app

import androidx.compose.ui.window.ComposeUIViewController
import com.avenarius.app.data.IosStorage
import com.avenarius.app.data.Prefs
import com.avenarius.app.net.MaxClient
import com.avenarius.app.ui.App
import com.avenarius.app.ui.AppViewModel
import platform.UIKit.UIViewController

// Один на процесс: как на десктопе, ViewModel создаётся напрямую, без фабрики.
private val viewModel: AppViewModel by lazy { AppViewModel(Prefs(IosStorage()), MaxClient()) }

/** Точка входа для iOS: Swift-обёртка показывает этот контроллер. */
fun MainViewController(): UIViewController = ComposeUIViewController { App(viewModel) }
''',
)

created = []
for rel, (marker, code) in FILES.items():
    path = os.path.join(ROOT, rel)
    if os.path.exists(path):
        print("Пропускаю (уже есть): " + rel)
        continue
    for dp, _, fs in os.walk(os.path.expanduser("~/avenarius/composeApp/src/iosMain")):
        for fn in fs:
            if fn.endswith(".kt"):
                with open(os.path.join(dp, fn), encoding="utf-8") as f:
                    if marker in f.read():
                        print("ОШИБКА: '" + marker + "' уже есть в " + fn)
                        sys.exit(1)
    os.makedirs(os.path.dirname(path), exist_ok=True)
    with open(path, "w", encoding="utf-8") as f:
        f.write(code)
    created.append(rel)

print("Создано: " + (", ".join(created) if created else "ничего"))
