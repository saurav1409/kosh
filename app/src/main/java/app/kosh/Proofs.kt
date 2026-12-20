package app.kosh

import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.ImageDecoder
import android.graphics.Matrix
import android.media.ExifInterface
import android.net.Uri
import android.os.Build
import android.provider.OpenableColumns
import androidx.core.content.FileProvider
import app.kosh.data.ReceiptAttachment
import java.io.File
import java.util.Locale
import java.util.UUID

/**
 * Proof pictures & receipt/warranty attachments (JPG, PNG, HEIC, PDF) attached to transactions.
 * Images are normalized and compressed into JPEG (handles HEIC natively on Android 9+ so they also
 * render cleanly on desktop browsers); PDFs are stored as-is up to [MAX_PDF_BYTES].
 */
object Proofs {
    private const val MAX_SIDE = 1800
    const val MAX_PDF_BYTES = 2_500_000L

    fun dir(context: Context): File = File(context.filesDir, "proofs").apply { mkdirs() }

    fun file(context: Context, name: String): File? =
        File(dir(context), name).takeIf { it.exists() && !name.contains('/') && !name.contains("..") }

    fun targetFile(context: Context, name: String): File {
        require(!name.contains('/') && !name.contains("..")) { "Invalid attachment id" }
        return File(dir(context), name)
    }

    fun contentUri(context: Context, name: String): Uri? =
        file(context, name)?.let { FileProvider.getUriForFile(context, "${context.packageName}.files", it) }

    /** A place for the camera app to write a new picture to, and the content Uri to hand it. */
    fun cameraTarget(context: Context): Pair<File, Uri> {
        val f = File(File(context.cacheDir, "camera").apply { mkdirs() }, "shot.jpg")
        return f to FileProvider.getUriForFile(context, "${context.packageName}.files", f)
    }

    /** Copies the picture at [uri] into the proofs folder. Returns its file name, or null if it could not be read. */
    fun import(context: Context, uri: Uri): String? = runCatching {
        val bmp = decodeScaledBitmap(context, uri) ?: return null
        val name = "${UUID.randomUUID()}.jpg"
        File(dir(context), name).outputStream().use { bmp.compress(Bitmap.CompressFormat.JPEG, 82, it) }
        name
    }.getOrNull()

    /**
     * Imports a receipt/warranty file (PDF, JPG, PNG, HEIC, WebP) from [uri] into local storage.
     * Images (including HEIC) are converted to compressed JPEG for fast sync and desktop browser compatibility.
     */
    fun importAttachment(context: Context, uri: Uri): Result<ReceiptAttachment> = runCatching {
        val resolver = context.contentResolver
        val rawName = queryDisplayName(context, uri) ?: "Receipt"
        val mime = resolver.getType(uri).orEmpty().lowercase(Locale.ENGLISH)
        val isPdf = mime == "application/pdf" || rawName.endsWith(".pdf", ignoreCase = true)

        if (isPdf) {
            val bytes = resolver.openInputStream(uri)?.use { it.readBytes() }
                ?: error("Could not read PDF file")
            if (bytes.isEmpty()) error("That PDF file is empty")
            if (bytes.size > MAX_PDF_BYTES) {
                error("PDF is too large (${formatBytes(bytes.size.toLong())}). Max size is 2.5 MB.")
            }
            val id = "rcpt_${UUID.randomUUID()}.pdf"
            val out = File(dir(context), id)
            out.writeBytes(bytes)
            val displayName = if (rawName.endsWith(".pdf", true)) rawName else "$rawName.pdf"
            ReceiptAttachment(
                id = id,
                name = displayName.take(140),
                mimeType = "application/pdf",
                sizeBytes = bytes.size.toLong(),
            )
        } else {
            val bmp = decodeScaledBitmap(context, uri)
                ?: error("Could not decode that image. Try JPG, PNG, HEIC, or PDF.")
            val id = "rcpt_${UUID.randomUUID()}.jpg"
            val out = File(dir(context), id)
            out.outputStream().use { bmp.compress(Bitmap.CompressFormat.JPEG, 82, it) }
            val cleanBase = rawName.substringBeforeLast('.').ifBlank { "Receipt" }
            ReceiptAttachment(
                id = id,
                name = "${cleanBase.take(130)}.jpg",
                mimeType = "image/jpeg",
                sizeBytes = out.length(),
            )
        }
    }

    /** Saves raw bytes downloaded from cloud sync into local proofs storage. */
    fun saveBytes(context: Context, id: String, bytes: ByteArray): File {
        val out = targetFile(context, id)
        out.writeBytes(bytes)
        return out
    }

    /** Loads a saved proof picture, reduced so its longer side is about [maxSide] pixels. */
    fun load(context: Context, name: String, maxSide: Int): Bitmap? = runCatching {
        val f = file(context, name) ?: return null
        val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
        BitmapFactory.decodeFile(f.path, bounds)
        var sample = 1
        while (maxOf(bounds.outWidth, bounds.outHeight) / (sample * 2) >= maxSide) sample *= 2
        BitmapFactory.decodeFile(f.path, BitmapFactory.Options().apply { inSampleSize = sample })
    }.getOrNull()

    fun formatBytes(bytes: Long): String = when {
        bytes <= 0L -> ""
        bytes < 1024L -> "$bytes B"
        bytes < 1024L * 1024L -> "${bytes / 1024L} KB"
        else -> String.format(Locale.ENGLISH, "%.1f MB", bytes / (1024.0 * 1024.0))
    }

    private fun queryDisplayName(context: Context, uri: Uri): String? = runCatching {
        context.contentResolver.query(uri, arrayOf(OpenableColumns.DISPLAY_NAME), null, null, null)?.use { c ->
            if (c.moveToFirst()) c.getString(0)?.takeIf { it.isNotBlank() } else null
        }
    }.getOrNull() ?: uri.lastPathSegment?.substringAfterLast('/')?.takeIf { it.isNotBlank() }

    private fun decodeScaledBitmap(context: Context, uri: Uri): Bitmap? {
        if (Build.VERSION.SDK_INT >= 28) {
            val decoded = runCatching {
                val src = ImageDecoder.createSource(context.contentResolver, uri)
                ImageDecoder.decodeBitmap(src) { decoder, info, _ ->
                    decoder.allocator = ImageDecoder.ALLOCATOR_SOFTWARE
                    val w = info.size.width
                    val h = info.size.height
                    val longest = maxOf(w, h)
                    if (longest > MAX_SIDE) {
                        val scale = MAX_SIDE.toFloat() / longest.toFloat()
                        decoder.setTargetSize((w * scale).toInt().coerceAtLeast(1), (h * scale).toInt().coerceAtLeast(1))
                    }
                }
            }.getOrNull()
            if (decoded != null) return decoded
        }

        val resolver = context.contentResolver
        val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
        resolver.openInputStream(uri)?.use { BitmapFactory.decodeStream(it, null, bounds) } ?: return null
        if (bounds.outWidth <= 0 || bounds.outHeight <= 0) return null
        var sample = 1
        while (maxOf(bounds.outWidth, bounds.outHeight) / (sample * 2) >= MAX_SIDE) sample *= 2
        var bmp = resolver.openInputStream(uri)?.use {
            BitmapFactory.decodeStream(it, null, BitmapFactory.Options().apply { inSampleSize = sample })
        } ?: return null

        val degrees = runCatching {
            resolver.openInputStream(uri)?.use {
                when (ExifInterface(it).getAttributeInt(ExifInterface.TAG_ORIENTATION, ExifInterface.ORIENTATION_NORMAL)) {
                    ExifInterface.ORIENTATION_ROTATE_90 -> 90f
                    ExifInterface.ORIENTATION_ROTATE_180 -> 180f
                    ExifInterface.ORIENTATION_ROTATE_270 -> 270f
                    else -> 0f
                }
            }
        }.getOrDefault(0f) ?: 0f
        val scale = minOf(1f, MAX_SIDE.toFloat() / maxOf(bmp.width, bmp.height))
        if (degrees != 0f || scale < 1f) {
            val m = Matrix().apply { postScale(scale, scale); postRotate(degrees) }
            bmp = Bitmap.createBitmap(bmp, 0, 0, bmp.width, bmp.height, m, true)
        }
        return bmp
    }
}
