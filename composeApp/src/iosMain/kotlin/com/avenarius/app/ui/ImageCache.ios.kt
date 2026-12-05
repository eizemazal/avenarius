@file:OptIn(ExperimentalForeignApi::class)

package com.avenarius.app.ui

import kotlinx.cinterop.ExperimentalForeignApi
import platform.Foundation.NSCachesDirectory
import platform.Foundation.NSFileManager
import platform.Foundation.NSFileSize
import platform.Foundation.NSNumber
import platform.Foundation.NSSearchPathForDirectoriesInDomains
import platform.Foundation.NSUserDomainMask

actual fun imageCacheDirectory(): String? {
    val caches = NSSearchPathForDirectoriesInDomains(NSCachesDirectory, NSUserDomainMask, true).firstOrNull() as? String
    return caches?.let { "$it/avenarius_images" }
}

actual fun imageCacheSizeOnDisk(): Long {
    val dir = imageCacheDirectory() ?: return 0L
    val fm = NSFileManager.defaultManager
    val names = fm.subpathsOfDirectoryAtPath(dir, null) ?: return 0L
    var total = 0L
    for (n in names) {
        val attrs = fm.attributesOfItemAtPath("$dir/$n", null) ?: continue
        total += (attrs[NSFileSize] as? NSNumber)?.longLongValue ?: 0L
    }
    return total
}

actual fun clearImageCacheOnDisk() {
    val dir = imageCacheDirectory() ?: return
    NSFileManager.defaultManager.removeItemAtPath(dir, null)
}
