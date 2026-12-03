package com.avenarius.app.ui.screens

import androidx.compose.animation.core.LinearEasing
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.tween
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import com.avenarius.app.ui.IridescentGlass
import com.avenarius.app.ui.liquidGlass
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.sin

/** Full-screen "my QR code": dark liquid-glass backdrop, floating emoji, white QR card, scan and close buttons. */
@Composable
internal fun MyQrDialog(username: String, link: String, onScan: (() -> Unit)?, onClose: () -> Unit) {
    Dialog(onDismissRequest = onClose, properties = DialogProperties(usePlatformDefaultWidth = false)) {
        Box(Modifier.fillMaxSize().background(Color(0xFF0A0B10))) {
            IridescentGlass({ 0.35f }, { 0 })
            QrEmoji()
            val m = remember(link) { qrMatrix(link) }
            Column(
                Modifier.align(Alignment.Center).width(300.dp).clip(RoundedCornerShape(32.dp)).background(Color.White).padding(28.dp),
                horizontalAlignment = Alignment.CenterHorizontally,
            ) {
                if (m != null) {
                    Canvas(Modifier.size(244.dp)) {
                        val n = m.size
                        val cell = size.width / n
                        for (y in 0 until n) for (x in 0 until n) {
                            if (m[y][x]) drawRect(Color.Black, Offset(x * cell, y * cell), Size(cell + 0.6f, cell + 0.6f))
                        }
                    }
                } else {
                    Text(link, color = Color.Black)
                }
                Spacer(Modifier.height(16.dp))
                Text(username, color = Color.Black, fontSize = 22.sp, fontWeight = FontWeight.Bold)
            }
            Row(
                Modifier.align(Alignment.TopStart).fillMaxWidth().padding(start = 16.dp, end = 16.dp, top = 44.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Box(
                    Modifier.size(44.dp).liquidGlass(CircleShape, Color(0x55000000)).clickable(onClick = onClose),
                    contentAlignment = Alignment.Center,
                ) { Text("\u2715", color = Color.White, fontSize = 18.sp) }
                Spacer(Modifier.weight(1f))
                if (onScan != null) {
                    Box(
                        Modifier.height(44.dp).liquidGlass(RoundedCornerShape(22.dp), Color(0x55000000))
                            .clickable { onClose(); onScan() }.padding(horizontal = 18.dp),
                        contentAlignment = Alignment.Center,
                    ) { Text("Сканировать QR-код", color = Color.White, fontSize = 15.sp, fontWeight = FontWeight.Medium) }
                }
            }
        }
    }
}

@Composable
private fun QrEmoji() {
    val t = rememberInfiniteTransition(label = "emoji").animateFloat(0f, 1f, infiniteRepeatable(tween(16000, easing = LinearEasing)), label = "rise")
    val list = listOf("\uD83D\uDD25", "\uD83D\uDE0E", "\u2728", "\uD83D\uDC8E", "\uD83C\uDF08", "\uD83D\uDD25", "\uD83D\uDE0E", "\u2728", "\uD83D\uDCAB", "\uD83D\uDD25", "\uD83D\uDC8E", "\uD83C\uDF08")
    BoxWithConstraints(Modifier.fillMaxSize()) {
        val d = LocalDensity.current
        val wPx = with(d) { maxWidth.toPx() }
        val hPx = with(d) { maxHeight.toPx() }
        list.forEachIndexed { i, e ->
            val fx = (i * 0.173f + 0.07f) % 0.92f
            Text(
                e,
                fontSize = (14 + (i % 4) * 6).sp,
                modifier = Modifier.graphicsLayer {
                    val p = (t.value + i / list.size.toFloat()) % 1f
                    translationX = wPx * fx
                    translationY = hPx * (1f - p)
                    alpha = sin(PI.toFloat() * p) * 0.9f
                    rotationZ = sin(2f * PI.toFloat() * p) * 14f
                },
            )
        }
    }
}

// ---------- QR-кодировщик: байтовый режим, уровень коррекции M, версии 1..6 (до ~100 байт) ----------

private val ECC_PER_BLOCK = intArrayOf(10, 16, 26, 18, 24, 16)
private val NUM_BLOCKS = intArrayOf(1, 1, 1, 2, 2, 4)

private fun rawModules(v: Int): Int {
    var r = (16 * v + 128) * v + 64
    if (v >= 2) {
        val a = v / 7 + 2
        r -= (25 * a - 10) * a - 55
    }
    return r
}

private fun dataCodewords(v: Int): Int = rawModules(v) / 8 - ECC_PER_BLOCK[v - 1] * NUM_BLOCKS[v - 1]

private fun gfMul(x: Int, y: Int): Int {
    var z = 0
    for (i in 7 downTo 0) {
        z = (z shl 1) xor ((z ushr 7) * 0x11D)
        z = z xor (((y ushr i) and 1) * x)
    }
    return z and 0xFF
}

private fun rsDivisor(degree: Int): IntArray {
    val result = IntArray(degree)
    result[degree - 1] = 1
    var root = 1
    for (i in 0 until degree) {
        for (j in 0 until degree) {
            result[j] = gfMul(result[j], root)
            if (j + 1 < degree) result[j] = result[j] xor result[j + 1]
        }
        root = gfMul(root, 2)
    }
    return result
}

private fun rsRemainder(data: IntArray, divisor: IntArray): IntArray {
    val result = IntArray(divisor.size)
    for (b in data) {
        val factor = b xor result[0]
        for (i in 0 until result.size - 1) result[i] = result[i + 1]
        result[result.size - 1] = 0
        for (i in result.indices) result[i] = result[i] xor gfMul(divisor[i], factor)
    }
    return result
}

private fun addEccAndInterleave(data: IntArray, ver: Int): IntArray {
    val numBlocks = NUM_BLOCKS[ver - 1]
    val blockEcc = ECC_PER_BLOCK[ver - 1]
    val rawCw = rawModules(ver) / 8
    val numShort = numBlocks - rawCw % numBlocks
    val shortLen = rawCw / numBlocks
    val div = rsDivisor(blockEcc)
    val blocks = ArrayList<IntArray>()
    var k = 0
    for (i in 0 until numBlocks) {
        val datLen = shortLen - blockEcc + (if (i < numShort) 0 else 1)
        val dat = data.copyOfRange(k, k + datLen)
        k += datLen
        val block = IntArray(shortLen + 1)
        for (j in dat.indices) block[j] = dat[j]
        val ecc = rsRemainder(dat, div)
        for (j in ecc.indices) block[block.size - blockEcc + j] = ecc[j]
        blocks.add(block)
    }
    val result = IntArray(rawCw)
    var n = 0
    for (i in 0 until blocks[0].size) {
        for (j in blocks.indices) {
            if (i != shortLen - blockEcc || j >= numShort) {
                result[n] = blocks[j][i]
                n++
            }
        }
    }
    return result
}

internal fun qrMatrix(text: String): Array<BooleanArray>? {
    val bytes = text.encodeToByteArray()
    var ver = 1
    while (ver <= 6 && (4 + 8 + bytes.size * 8 + 7) / 8 > dataCodewords(ver)) ver++
    if (ver > 6) return null

    val bits = ArrayList<Int>()
    fun put(v: Int, n: Int) {
        for (i in n - 1 downTo 0) bits.add((v ushr i) and 1)
    }
    put(4, 4)
    put(bytes.size, 8)
    for (b in bytes) put(b.toInt() and 0xFF, 8)
    val cap = dataCodewords(ver) * 8
    var term = minOf(4, cap - bits.size)
    while (term > 0) { bits.add(0); term-- }
    while (bits.size % 8 != 0) bits.add(0)
    var pad = 0xEC
    while (bits.size < cap) {
        put(pad, 8)
        pad = pad xor 0xEC xor 0x11
    }
    val data = IntArray(bits.size / 8)
    for (i in bits.indices) data[i ushr 3] = data[i ushr 3] or (bits[i] shl (7 - (i and 7)))
    val codewords = addEccAndInterleave(data, ver)

    val size = ver * 4 + 17
    val mod = Array(size) { BooleanArray(size) }
    val fn = Array(size) { BooleanArray(size) }
    fun set(x: Int, y: Int, d: Boolean) {
        mod[y][x] = d
        fn[y][x] = true
    }

    for (i in 0 until size) {
        set(6, i, i % 2 == 0)
        set(i, 6, i % 2 == 0)
    }
    fun finder(cx: Int, cy: Int) {
        for (dy in -4..4) for (dx in -4..4) {
            val dist = maxOf(abs(dx), abs(dy))
            val xx = cx + dx
            val yy = cy + dy
            if (xx in 0 until size && yy in 0 until size) set(xx, yy, dist != 2 && dist != 4)
        }
    }
    finder(3, 3); finder(size - 4, 3); finder(3, size - 4)
    if (ver >= 2) {
        val numAlign = ver / 7 + 2
        val pos = IntArray(numAlign)
        pos[0] = 6
        val step = if (ver == 32) 26 else (ver * 4 + numAlign * 2 + 1) / (numAlign * 2 - 2) * 2
        var p = size - 7
        for (i in numAlign - 1 downTo 1) {
            pos[i] = p
            p -= step
        }
        for (i in 0 until numAlign) for (j in 0 until numAlign) {
            if ((i == 0 && j == 0) || (i == 0 && j == numAlign - 1) || (i == numAlign - 1 && j == 0)) continue
            for (dy in -2..2) for (dx in -2..2) set(pos[i] + dx, pos[j] + dy, maxOf(abs(dx), abs(dy)) != 1)
        }
    }
    fun format(mask: Int) {
        val d = mask // уровень M = 0b00
        var rem = d
        repeat(10) { rem = (rem shl 1) xor ((rem ushr 9) * 0x537) }
        val fb = ((d shl 10) or rem) xor 0x5412
        fun bit(i: Int) = ((fb ushr i) and 1) != 0
        for (i in 0..5) set(8, i, bit(i))
        set(8, 7, bit(6)); set(8, 8, bit(7)); set(7, 8, bit(8))
        for (i in 9..14) set(14 - i, 8, bit(i))
        for (i in 0..7) set(size - 1 - i, 8, bit(i))
        for (i in 8..14) set(8, size - 15 + i, bit(i))
        set(8, size - 8, true)
    }
    format(0)

    var bi = 0
    var right = size - 1
    while (right >= 1) {
        if (right == 6) right = 5
        for (vert in 0 until size) {
            for (j in 0..1) {
                val x = right - j
                val upward = ((right + 1) and 2) == 0
                val y = if (upward) size - 1 - vert else vert
                if (!fn[y][x] && bi < codewords.size * 8) {
                    mod[y][x] = ((codewords[bi ushr 3] ushr (7 - (bi and 7))) and 1) != 0
                    bi++
                }
            }
        }
        right -= 2
    }

    fun applyMask(m: Int) {
        for (y in 0 until size) for (x in 0 until size) {
            val inv = when (m) {
                0 -> (x + y) % 2 == 0
                1 -> y % 2 == 0
                2 -> x % 3 == 0
                3 -> (x + y) % 3 == 0
                4 -> (x / 3 + y / 2) % 2 == 0
                5 -> x * y % 2 + x * y % 3 == 0
                6 -> (x * y % 2 + x * y % 3) % 2 == 0
                else -> ((x + y) % 2 + x * y % 3) % 2 == 0
            }
            if (!fn[y][x] && inv) mod[y][x] = !mod[y][x]
        }
    }
    fun penalty(): Int {
        var p = 0
        for (y in 0 until size) {
            var run = 1
            for (x in 1 until size) {
                if (mod[y][x] == mod[y][x - 1]) { run++; if (run == 5) p += 3 else if (run > 5) p++ } else run = 1
            }
        }
        for (x in 0 until size) {
            var run = 1
            for (y in 1 until size) {
                if (mod[y][x] == mod[y - 1][x]) { run++; if (run == 5) p += 3 else if (run > 5) p++ } else run = 1
            }
        }
        for (y in 0 until size - 1) for (x in 0 until size - 1) {
            val c = mod[y][x]
            if (c == mod[y][x + 1] && c == mod[y + 1][x] && c == mod[y + 1][x + 1]) p += 3
        }
        return p
    }
    var best = 0
    var bestP = Int.MAX_VALUE
    for (m in 0 until 8) {
        applyMask(m)
        format(m)
        val p = penalty()
        if (p < bestP) { bestP = p; best = m }
        applyMask(m)
    }
    applyMask(best)
    format(best)
    return mod
}
