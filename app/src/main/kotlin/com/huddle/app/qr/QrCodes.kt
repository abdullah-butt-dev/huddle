package com.huddle.app.qr

import android.graphics.Bitmap
import android.graphics.Color
import androidx.camera.core.ImageAnalysis
import androidx.camera.core.ImageProxy
import com.google.zxing.BarcodeFormat
import com.google.zxing.BinaryBitmap
import com.google.zxing.DecodeHintType
import com.google.zxing.EncodeHintType
import com.google.zxing.MultiFormatReader
import com.google.zxing.PlanarYUVLuminanceSource
import com.google.zxing.ReaderException
import com.google.zxing.common.HybridBinarizer
import com.google.zxing.qrcode.QRCodeWriter

object QrCodes {
    /** Always dark on white, in both themes, because many cameras fail on inverted codes. */
    fun bitmap(text: String, size: Int = 720): Bitmap {
        val matrix = QRCodeWriter().encode(
            text, BarcodeFormat.QR_CODE, size, size, mapOf(EncodeHintType.MARGIN to 1),
        )
        val pixels = IntArray(matrix.width * matrix.height) { i ->
            if (matrix.get(i % matrix.width, i / matrix.width)) Color.BLACK else Color.WHITE
        }
        return Bitmap.createBitmap(pixels, matrix.width, matrix.height, Bitmap.Config.ARGB_8888)
    }
}

/** Decodes on the phone with ZXing. No model download and no network. */
class QrAnalyzer(private val onText: (String) -> Unit) : ImageAnalysis.Analyzer {
    private val reader = MultiFormatReader().apply {
        setHints(mapOf(DecodeHintType.POSSIBLE_FORMATS to listOf(BarcodeFormat.QR_CODE)))
    }

    override fun analyze(image: ImageProxy) {
        image.use {
            val plane = it.planes[0]
            val data = ByteArray(plane.buffer.remaining()).also(plane.buffer::get)
            val stride = plane.rowStride
            // The last row can be shorter than the stride, so trust the data, not the header.
            val rows = minOf(it.height, data.size / stride)
            if (rows == 0) return
            val source = PlanarYUVLuminanceSource(data, stride, rows, 0, 0, minOf(it.width, stride), rows, false)
            try {
                onText(reader.decodeWithState(BinaryBitmap(HybridBinarizer(source))).text)
            } catch (e: ReaderException) {
                // No code in this frame.
            } finally {
                reader.reset()
            }
        }
    }
}
