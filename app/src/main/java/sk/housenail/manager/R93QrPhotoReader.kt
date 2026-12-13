package sk.housenail.manager

import android.content.ContentResolver
import android.graphics.ImageDecoder
import android.net.Uri
import com.google.zxing.BinaryBitmap
import com.google.zxing.DecodeHintType
import com.google.zxing.RGBLuminanceSource
import com.google.zxing.common.HybridBinarizer
import com.google.zxing.multi.qrcode.detector.MultiDetector
import com.google.zxing.qrcode.decoder.Decoder
import java.io.ByteArrayOutputStream
import java.nio.ByteBuffer
import kotlin.math.min
import kotlin.math.roundToInt

/** Local-only QR reading. No file persistence, network upload or automatic mutation. */
internal object R93QrPhotoReader {
    private const val MAX_BYTES = 32 * 1024 * 1024
    private const val MAX_SIDE = 4096
    fun read(resolver: ContentResolver, uri: Uri): String {
        val bytes = requireNotNull(resolver.openInputStream(uri)).use { input ->
            val out = ByteArrayOutputStream()
            val buffer = ByteArray(16384)
            var total = 0
            while (true) {
                val count = input.read(buffer)
                if (count < 0) break
                total += count
                require(total <= MAX_BYTES) { "Image exceeds limit" }
                out.write(buffer, 0, count)
            }
            out.toByteArray()
        }
        require(bytes.isNotEmpty())
        val bitmap = ImageDecoder.decodeBitmap(ImageDecoder.createSource(ByteBuffer.wrap(bytes))) { decoder, info, _ ->
            val w = info.size.width
            val h = info.size.height
            require(w > 0 && h > 0)
            decoder.allocator = ImageDecoder.ALLOCATOR_SOFTWARE
            val scale = min(1.0, MAX_SIDE.toDouble() / maxOf(w,h))
            decoder.setTargetSize(maxOf(1,(w*scale).roundToInt()),maxOf(1,(h*scale).roundToInt()))
        }
        try {
            val w = bitmap.width
            val h = bitmap.height
            val pixels = IntArray(w*h)
            bitmap.getPixels(pixels,0,w,0,0,w,h)
            val binary = BinaryBitmap(HybridBinarizer(RGBLuminanceSource(w,h,pixels)))
            val hints = mapOf<DecodeHintType,Any>(DecodeHintType.TRY_HARDER to true)
            val detected = MultiDetector(binary.blackMatrix).detectMulti(hints)
            val codes = detected.map { Decoder().decode(it.bits,hints).text.trim() }.filter { it.isNotEmpty() }.distinct()
            require(codes.size == 1) { "Expected exactly one QR value" }
            return codes.single()
        } finally {
            bitmap.recycle()
        }
    }
}
