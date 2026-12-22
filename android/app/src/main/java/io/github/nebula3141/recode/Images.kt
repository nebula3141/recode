package io.github.nebula3141.recode

import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.ImageDecoder
import android.net.Uri
import android.util.Base64
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.io.ByteArrayOutputStream

// Pictures to send to Claude: scaled to what it can make use of, and re-encoded, which also
// drops location and other metadata.
object Images {
    const val MAX = 4
    private const val SIDE = 1568

    suspend fun load(ctx: Context, uri: Uri): ImageData? = withContext(Dispatchers.IO) {
        runCatching {
            val bmp = ImageDecoder.decodeBitmap(ImageDecoder.createSource(ctx.contentResolver, uri)) { d, info, _ ->
                val f = maxOf(info.size.width, info.size.height).toFloat() / SIDE
                if (f > 1) d.setTargetSize((info.size.width / f).toInt().coerceAtLeast(1), (info.size.height / f).toInt().coerceAtLeast(1))
                d.allocator = ImageDecoder.ALLOCATOR_SOFTWARE
            }
            // Screenshots stay sharp as PNG when that's small enough; photos become JPEG.
            val png = ByteArrayOutputStream().also { bmp.compress(Bitmap.CompressFormat.PNG, 100, it) }
            if (png.size() <= 900_000) ImageData("image/png", b64(png))
            else ImageData("image/jpeg", b64(ByteArrayOutputStream().also { bmp.compress(Bitmap.CompressFormat.JPEG, 88, it) }))
        }.getOrNull()
    }

    private fun b64(o: ByteArrayOutputStream) = Base64.encodeToString(o.toByteArray(), Base64.NO_WRAP)

    fun preview(i: ImageData): Bitmap? = runCatching { val b = Base64.decode(i.data, Base64.NO_WRAP); BitmapFactory.decodeByteArray(b, 0, b.size, BitmapFactory.Options().apply { inSampleSize = 4 }) }.getOrNull()
}

// Something another app shared with ReCode, waiting for the user to choose where it goes.
data class SharedIn(val text: String, val images: List<ImageData>)
