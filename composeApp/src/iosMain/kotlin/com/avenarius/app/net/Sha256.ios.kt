@file:OptIn(ExperimentalForeignApi::class)

package com.avenarius.app.net

import kotlinx.cinterop.ExperimentalForeignApi
import kotlinx.cinterop.UByteVar
import kotlinx.cinterop.addressOf
import kotlinx.cinterop.reinterpret
import kotlinx.cinterop.usePinned
import platform.CoreCrypto.CC_SHA256
import platform.CoreCrypto.CC_SHA256_DIGEST_LENGTH

internal actual fun sha256(data: ByteArray): ByteArray {
    val out = ByteArray(CC_SHA256_DIGEST_LENGTH)
    val src = if (data.isEmpty()) ByteArray(1) else data
    src.usePinned { s ->
        out.usePinned { o ->
            CC_SHA256(s.addressOf(0), data.size.toUInt(), o.addressOf(0).reinterpret<UByteVar>())
        }
    }
    return out
}
