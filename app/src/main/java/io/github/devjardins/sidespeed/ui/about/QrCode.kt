package io.github.devjardins.sidespeed.ui.about

import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.LinearGradient
import android.graphics.Paint
import android.graphics.Path
import android.graphics.RectF
import android.graphics.Shader
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.asImageBitmap
import com.google.zxing.BarcodeFormat
import com.google.zxing.common.BitMatrix
import com.google.zxing.qrcode.QRCodeWriter
import com.google.zxing.qrcode.decoder.ErrorCorrectionLevel
import com.google.zxing.qrcode.encoder.ByteMatrix
import com.google.zxing.qrcode.encoder.Encoder
import io.github.devjardins.sidespeed.theme.SsTokens

/** Support page linked (and QR-encoded) from the About screen. */
const val KOFI_URL = "https://ko-fi.com/devjardins"

/** QR matrix for [content]: square, quiet zone included. Pure JVM, covered by unit tests. */
fun qrMatrix(content: String, sizePx: Int = 512): BitMatrix =
    QRCodeWriter().encode(content, BarcodeFormat.QR_CODE, sizePx, sizePx)

/** Raw unscaled QR modules at [errorCorrection]; pure JVM for rendering and unit tests. */
fun qrModules(content: String, errorCorrection: ErrorCorrectionLevel = ErrorCorrectionLevel.H): ByteMatrix =
    Encoder.encode(content, errorCorrection).matrix ?: error("ZXing returned null QR matrix")

/** Odd center-cutout width in modules (leaves finder and timing patterns untouched). */
internal fun cutoutModulesFor(gridSize: Int): Int {
    if (gridSize < 21) return 0
    val rawMax = (gridSize - 16).coerceAtLeast(1)
    val maxSafe = if (rawMax % 2 == 0) (rawMax - 1).coerceAtLeast(1) else rawMax
    val target = ((gridSize * 0.22f).toInt() or 1).coerceIn(5.coerceAtMost(maxSafe), maxSafe)
    return if (target % 2 == 0) (target - 1).coerceAtLeast(1) else target
}

internal fun isCutoutModule(x: Int, y: Int, gridSize: Int, cutoutSize: Int): Boolean {
    if (cutoutSize <= 0) return false
    val start = (gridSize - cutoutSize) / 2
    val end = start + cutoutSize
    return x in start until end && y in start until end
}

internal fun isFinderModule(x: Int, y: Int, gridSize: Int): Boolean =
    (x < 7 && y < 7) || (x >= gridSize - 7 && y < 7) || (x < 7 && y >= gridSize - 7)

/**
 * Encodes [content] once and renders rounded `#080C11` obsidian modules on a crisp `#EEF2F7`
 * quiet zone. When [branded] is true, encodes with high error correction (30%) and embeds the
 * SideSpeed obsidian-emerald lightning emblem in a clean center cutout.
 */
@Composable
fun rememberQrBitmap(content: String, sizePx: Int = 512, branded: Boolean = false): ImageBitmap =
    remember(content, sizePx, branded) {
        val ec = if (branded) ErrorCorrectionLevel.H else ErrorCorrectionLevel.M
        val matrix = qrModules(content, ec)
        val gridSize = matrix.width
        val quiet = 3
        val totalModules = gridSize + quiet * 2
        val mod = sizePx.toFloat() / totalModules
        val bgColor = SsTokens.TEXT_PRIMARY.toInt()
        val inkColor = SsTokens.BACKGROUND.toInt()

        val bitmap = Bitmap.createBitmap(sizePx, sizePx, Bitmap.Config.ARGB_8888)
        val canvas = Canvas(bitmap)
        canvas.drawColor(bgColor)

        val inkPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = inkColor }
        val bgPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = bgColor }
        val rect = RectF()

        fun drawFinder(mx: Int, my: Int) {
            val left = (quiet + mx) * mod
            val top = (quiet + my) * mod
            val outerSize = 7f * mod
            rect.set(left, top, left + outerSize, top + outerSize)
            canvas.drawRoundRect(rect, mod * 1.6f, mod * 1.6f, inkPaint)

            rect.set(left + mod, top + mod, left + 6f * mod, top + 6f * mod)
            canvas.drawRoundRect(rect, mod * 1.05f, mod * 1.05f, bgPaint)

            rect.set(left + 2f * mod, top + 2f * mod, left + 5f * mod, top + 5f * mod)
            canvas.drawRoundRect(rect, mod * 0.75f, mod * 0.75f, inkPaint)
        }

        drawFinder(0, 0)
        drawFinder(gridSize - 7, 0)
        drawFinder(0, gridSize - 7)

        val cutout = if (branded) cutoutModulesFor(gridSize) else 0
        val inset = mod * 0.03f
        val r = mod * 0.28f
        for (y in 0 until gridSize) {
            for (x in 0 until gridSize) {
                if (isFinderModule(x, y, gridSize)) continue
                if (branded && isCutoutModule(x, y, gridSize, cutout)) continue
                if (matrix.get(x, y).toInt() != 0) {
                    val px = (quiet + x) * mod
                    val py = (quiet + y) * mod
                    rect.set(px + inset, py + inset, px + mod - inset, py + mod - inset)
                    canvas.drawRoundRect(rect, r, r, inkPaint)
                }
            }
        }

        if (branded && cutout > 0) {
            val cStart = (gridSize - cutout) / 2
            val cLeft = (quiet + cStart) * mod + mod * 0.55f
            val cTop = (quiet + cStart) * mod + mod * 0.55f
            val cRight = (quiet + cStart + cutout) * mod - mod * 0.55f
            val cBottom = (quiet + cStart + cutout) * mod - mod * 0.55f
            val badgeW = cRight - cLeft
            val badgeRadius = badgeW * 0.24f

            rect.set(cLeft, cTop, cRight, cBottom)
            canvas.drawRoundRect(rect, badgeRadius, badgeRadius, inkPaint)

            val borderPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
                style = Paint.Style.STROKE
                strokeWidth = (badgeW * 0.036f).coerceAtLeast(2f)
                color = (0x6E shl 24) or (SsTokens.ACCENT.toInt() and 0x00FFFFFF)
            }
            canvas.drawRoundRect(rect, badgeRadius, badgeRadius, borderPaint)

            val pad = badgeW * 0.19f
            val usable = badgeW - pad * 2f
            fun ptX(nx: Float) = cLeft + pad + (nx / 24f) * usable
            fun ptY(ny: Float) = cTop + pad + (ny / 24f) * usable
            val bolt = Path().apply {
                moveTo(ptX(13.6f), ptY(2.4f))
                lineTo(ptX(4.6f), ptY(13.4f))
                lineTo(ptX(11.1f), ptY(13.4f))
                lineTo(ptX(10.4f), ptY(21.6f))
                lineTo(ptX(19.4f), ptY(10.6f))
                lineTo(ptX(12.9f), ptY(10.6f))
                close()
            }
            val boltPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
                style = Paint.Style.FILL
                shader = LinearGradient(
                    cLeft + pad,
                    cTop + pad,
                    cRight - pad,
                    cBottom - pad,
                    intArrayOf(
                        SsTokens.ACCENT_SOFT.toInt(),
                        SsTokens.ACCENT.toInt(),
                        SsTokens.LOGO_TEAL.toInt(),
                    ),
                    null,
                    Shader.TileMode.CLAMP,
                )
            }
            canvas.drawPath(bolt, boltPaint)
        }

        bitmap.asImageBitmap()
    }
