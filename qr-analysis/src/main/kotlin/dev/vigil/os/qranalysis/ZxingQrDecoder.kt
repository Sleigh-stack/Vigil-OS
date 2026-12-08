package dev.vigil.os.qranalysis

import com.google.zxing.BinaryBitmap
import com.google.zxing.DecodeHintType
import com.google.zxing.common.HybridBinarizer
import com.google.zxing.qrcode.QRCodeReader

/**
 * QR decoding via ZXing. Callers pass raw ARGB pixels (for example from
 * `Bitmap.getPixels`); no Android framework types are needed here.
 */
class ZxingQrDecoder : QrImageDecoder {

    private val reader = QRCodeReader()

    override fun decode(width: Int, height: Int, pixels: IntArray): String? {
        if (width <= 0 || height <= 0 || pixels.size < width * height) return null
        return try {
            val source = com.google.zxing.RGBLuminanceSource(width, height, pixels)
            val bitmap = BinaryBitmap(HybridBinarizer(source))
            val result = reader.decode(bitmap, mapOf(DecodeHintType.TRY_HARDER to true))
            result.text
        } catch (_: Exception) {
            null
        } finally {
            reader.reset()
        }
    }
}
