package org.ytm.app

import android.content.ClipData
import android.content.ClipboardManager
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.ContentCopy
import androidx.compose.material.icons.filled.QrCode2
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import org.ytm.app.core.GlassButton
import org.ytm.app.core.GlowButton
import org.ytm.app.core.LocalGlass
import org.ytm.app.core.Shapes
import org.ytm.app.core.TaraneSheet

/**
 * Pure-Kotlin ISO/IEC 18004 QR Code encoder (Byte mode, Error Correction Level L, Versions 1..5,
 * up to 106 UTF-8 bytes — zero third-party dependencies).
 */
internal object QrCodeEncoder {

    private data class VersionSpec(val version: Int, val size: Int, val dataBytes: Int, val ecBytes: Int, val align: Int?)

    private val SPECS = listOf(
        VersionSpec(1, 21, 19, 7, null),
        VersionSpec(2, 25, 34, 10, 18),
        VersionSpec(3, 29, 55, 15, 22),
        VersionSpec(4, 33, 80, 20, 26),
        VersionSpec(5, 37, 108, 26, 30),
    )

    private val GF_EXP = IntArray(512)
    private val GF_LOG = IntArray(256)

    init {
        var x = 1
        for (i in 0 until 255) {
            GF_EXP[i] = x
            GF_LOG[x] = i
            x = x shl 1
            if (x and 0x100 != 0) x = x xor 0x11D
        }
        for (i in 255 until 512) GF_EXP[i] = GF_EXP[i - 255]
    }

    private fun gfMul(a: Int, b: Int): Int =
        if (a == 0 || b == 0) 0 else GF_EXP[GF_LOG[a] + GF_LOG[b]]

    private fun rsGenerator(degree: Int): IntArray {
        var poly = intArrayOf(1)
        for (i in 0 until degree) {
            val next = IntArray(poly.size + 1)
            val root = GF_EXP[i]
            for (j in poly.indices) {
                next[j] = next[j] xor poly[j]
                next[j + 1] = next[j + 1] xor gfMul(poly[j], root)
            }
            poly = next
        }
        return poly
    }

    private fun rsRemainder(data: ByteArray, ecBytes: Int): ByteArray {
        val gen = rsGenerator(ecBytes)
        val rem = IntArray(ecBytes)
        for (b in data) {
            val factor = (b.toInt() and 0xFF) xor rem[0]
            System.arraycopy(rem, 1, rem, 0, ecBytes - 1)
            rem[ecBytes - 1] = 0
            if (factor != 0) {
                for (j in 0 until ecBytes) {
                    rem[j] = rem[j] xor gfMul(gen[j + 1], factor)
                }
            }
        }
        return ByteArray(ecBytes) { rem[it].toByte() }
    }

    /** Computes the 15-bit ISO-18004 format information for EC level L (`01`) and [mask] (0..7). */
    internal fun formatBitsL(mask: Int): Int {
        val data = (0b01 shl 3) or (mask and 0x7)
        var rem = data shl 10
        val poly = 0b10100110111
        for (i in 4 downTo 0) {
            if ((rem ushr (i + 10)) and 1 != 0) {
                rem = rem xor (poly shl i)
            }
        }
        return ((data shl 10) or rem) xor 0b101010000010010
    }

    /** Encodes [text] into a square boolean matrix (`true` = dark module), or null if >106 bytes. */
    fun encode(text: String): Array<BooleanArray>? {
        val payload = text.toByteArray(Charsets.UTF_8)
        val spec = SPECS.firstOrNull { payload.size + 2 <= it.dataBytes } ?: return null

        // Build byte-mode bit stream: mode (0100), 8-bit length, payload, terminator, pad bytes.
        val bits = ArrayList<Int>(spec.dataBytes * 8)
        fun pushBits(value: Int, count: Int) {
            for (i in count - 1 downTo 0) bits += (value ushr i) and 1
        }
        pushBits(0b0100, 4)
        pushBits(payload.size, 8)
        for (b in payload) pushBits(b.toInt() and 0xFF, 8)
        val maxBits = spec.dataBytes * 8
        val term = minOf(4, maxBits - bits.size)
        pushBits(0, term)
        while (bits.size % 8 != 0) bits += 0
        val data = ByteArray(spec.dataBytes)
        val byteCount = bits.size / 8
        for (i in 0 until byteCount) {
            var v = 0
            for (b in 0 until 8) v = (v shl 1) or bits[i * 8 + b]
            data[i] = v.toByte()
        }
        var pad = 0
        for (i in byteCount until spec.dataBytes) {
            data[i] = (if (pad++ % 2 == 0) 0xEC else 0x11).toByte()
        }
        val ec = rsRemainder(data, spec.ecBytes)
        val codewords = ByteArray(data.size + ec.size)
        System.arraycopy(data, 0, codewords, 0, data.size)
        System.arraycopy(ec, 0, codewords, data.size, ec.size)

        val n = spec.size
        val dark = Array(n) { BooleanArray(n) }
        val function = Array(n) { BooleanArray(n) }

        fun setFn(r: Int, c: Int, isDark: Boolean) {
            if (r in 0 until n && c in 0 until n) {
                dark[r][c] = isDark
                function[r][c] = true
            }
        }

        // Finder patterns + 1-module white separators
        fun placeFinder(top: Int, left: Int) {
            for (dr in -1..7) {
                for (dc in -1..7) {
                    val r = top + dr
                    val c = left + dc
                    if (r !in 0 until n || c !in 0 until n) continue
                    val border = dr == -1 || dr == 7 || dc == -1 || dc == 7
                    val outer = dr == 0 || dr == 6 || dc == 0 || dc == 6
                    val inner = dr in 2..4 && dc in 2..4
                    setFn(r, c, !border && (outer || inner))
                }
            }
        }
        placeFinder(0, 0)
        placeFinder(0, n - 7)
        placeFinder(n - 7, 0)

        // Alignment pattern (Versions 2..5)
        spec.align?.let { center ->
            for (dr in -2..2) {
                for (dc in -2..2) {
                    val d = maxOf(kotlin.math.abs(dr), kotlin.math.abs(dc))
                    setFn(center + dr, center + dc, d != 1)
                }
            }
        }

        // Timing patterns
        for (i in 8 until n - 8) {
            if (!function[6][i]) setFn(6, i, i % 2 == 0)
            if (!function[i][6]) setFn(i, 6, i % 2 == 0)
        }

        // Dark module
        setFn(n - 8, 8, true)

        // Reserve format strips
        for (i in 0..8) {
            if (i != 6) {
                if (!function[8][i]) function[8][i] = true
                if (!function[i][8]) function[i][8] = true
            }
        }
        for (i in n - 8 until n) {
            function[8][i] = true
            if (i >= n - 7) function[i][8] = true
        }

        // Zigzag data placement
        var bitIdx = 0
        val totalBits = codewords.size * 8
        var col = n - 1
        var upward = true
        while (col > 0) {
            if (col == 6) col--
            for (step in 0 until n) {
                val r = if (upward) n - 1 - step else step
                for (dc in 0..1) {
                    val c = col - dc
                    if (!function[r][c]) {
                        val bit = if (bitIdx < totalBits) {
                            ((codewords[bitIdx ushr 3].toInt() and 0xFF) ushr (7 - (bitIdx and 7))) and 1
                        } else 0
                        bitIdx++
                        // Apply Mask 0: (r + c) % 2 == 0
                        dark[r][c] = (bit == 1) xor ((r + c) % 2 == 0)
                    }
                }
            }
            col -= 2
            upward = !upward
        }

        // Write 15-bit format info for EC-L, Mask 0
        val fmt = formatBitsL(0)
        fun fmtBit(pos: Int): Boolean = ((fmt ushr pos) and 1) == 1
        val topLeftHorizCols = intArrayOf(0, 1, 2, 3, 4, 5, 7, 8)
        for (i in topLeftHorizCols.indices) dark[8][topLeftHorizCols[i]] = fmtBit(14 - i)
        val topLeftVertRows = intArrayOf(7, 5, 4, 3, 2, 1, 0)
        for (i in topLeftVertRows.indices) dark[topLeftVertRows[i]][8] = fmtBit(6 - i)
        for (i in 0 until 7) dark[n - 1 - i][8] = fmtBit(14 - i)
        for (i in 0 until 8) dark[8][n - 8 + i] = fmtBit(7 - i)

        return dark
    }
}

@Composable
internal fun WifiRemoteQrSheet(
    url: String,
    onCopied: (String) -> Unit,
    onDismiss: () -> Unit,
) {
    val context = LocalContext.current
    val glass = LocalGlass.current
    val matrix = remember(url) { QrCodeEncoder.encode(url) }
    val token = remember(url) { url.substringAfter("token=", "").takeIf { it.isNotBlank() } }

    TaraneSheet(
        title = "Wi-Fi Web Remote",
        subtitle = "Scan with another phone or open the tokenized link on your laptop (same Wi-Fi)",
        icon = Icons.Filled.QrCode2,
        onDismiss = onDismiss,
    ) {
        if (matrix != null) {
            Box(Modifier.fillMaxWidth(), contentAlignment = Alignment.Center) {
                Box(
                    Modifier
                        .clip(Shapes.card)
                        .background(Color.White)
                        .padding(14.dp),
                ) {
                    Canvas(Modifier.size(216.dp)) {
                        val n = matrix.size
                        val cell = size.width / n
                        for (r in 0 until n) {
                            for (c in 0 until n) {
                                if (matrix[r][c]) {
                                    drawRect(
                                        color = Color(0xFF0E0E14),
                                        topLeft = Offset(c * cell, r * cell),
                                        size = Size(cell + 0.4f, cell + 0.4f),
                                    )
                                }
                            }
                        }
                    }
                }
            }
        }
        if (token != null) {
            Text(
                text = "Session token: $token",
                style = MaterialTheme.typography.titleSmall.copy(
                    fontFamily = FontFamily.Monospace,
                    fontWeight = FontWeight.SemiBold,
                ),
                color = glass.glow,
            )
        }
        Text(
            text = url,
            style = MaterialTheme.typography.bodySmall.copy(fontFamily = FontFamily.Monospace),
            color = glass.inkDim,
        )
        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(10.dp)) {
            GlassButton("Close", modifier = Modifier.weight(1f), onClick = onDismiss)
            GlowButton(
                text = "Copy link",
                icon = Icons.Filled.ContentCopy,
                modifier = Modifier.weight(1.3f),
            ) {
                val cm = context.getSystemService(ClipboardManager::class.java)
                cm?.setPrimaryClip(ClipData.newPlainText("Tarane Remote", url))
                onCopied("Copied tokenized remote link")
                onDismiss()
            }
        }
    }
}
