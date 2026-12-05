package io.github.devjardins.sidespeed.ui.about

import com.google.zxing.BinaryBitmap
import com.google.zxing.RGBLuminanceSource
import com.google.zxing.common.HybridBinarizer
import com.google.zxing.qrcode.QRCodeReader
import com.google.zxing.qrcode.decoder.ErrorCorrectionLevel
import io.github.devjardins.sidespeed.theme.SsTokens
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class QrCodeTest {
    @Test fun kofiQrIsSquareAndNonEmpty() {
        val first = qrMatrix(KOFI_URL)
        assertEquals(first.width, first.height)
        assertTrue(first.width > 0)
        var dark = 0
        for (x in 0 until first.width) {
            for (y in 0 until first.height) {
                if (first[x, y]) dark++
            }
        }
        assertTrue(dark > 0)
        // Deterministic: the same content encodes the same matrix.
        assertEquals(first.toString(), qrMatrix(KOFI_URL).toString())
    }

    @Test fun brandedKofiQrDecodesAfterCenterCutout() {
        val matrix = qrModules(KOFI_URL, ErrorCorrectionLevel.H)
        val grid = matrix.width
        assertEquals(grid, matrix.height)
        val cutout = cutoutModulesFor(grid)
        assertTrue(cutout in 5..9)

        val quiet = 4
        val scale = 4
        val dim = (grid + quiet * 2) * scale
        val bg = SsTokens.TEXT_PRIMARY.toInt()
        val ink = SsTokens.BACKGROUND.toInt()
        val pixels = IntArray(dim * dim) { bg }

        for (my in 0 until grid) {
            for (mx in 0 until grid) {
                if (isCutoutModule(mx, my, grid, cutout)) continue
                if (matrix.get(mx, my).toInt() != 0) {
                    val x0 = (quiet + mx) * scale
                    val y0 = (quiet + my) * scale
                    for (dy in 0 until scale) {
                        val rowOffset = (y0 + dy) * dim
                        for (dx in 0 until scale) {
                            pixels[rowOffset + x0 + dx] = ink
                        }
                    }
                }
            }
        }

        val decoded = QRCodeReader().decode(
            BinaryBitmap(HybridBinarizer(RGBLuminanceSource(dim, dim, pixels))),
        )
        assertEquals(KOFI_URL, decoded.text)
    }
}
