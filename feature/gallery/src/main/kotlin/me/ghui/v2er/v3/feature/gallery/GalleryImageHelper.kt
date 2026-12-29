package me.ghui.v2er.v3.feature.gallery

import android.content.ContentValues
import android.content.Context
import android.content.Intent
import android.graphics.Bitmap
import android.net.Uri
import android.os.Environment
import android.provider.MediaStore
import androidx.core.content.FileProvider
import coil3.SingletonImageLoader
import coil3.request.ImageRequest
import coil3.request.SuccessResult
import coil3.request.allowHardware
import coil3.toBitmap
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.io.ByteArrayOutputStream
import java.io.File
import java.io.IOException

internal data class EncodedImageData(
    val bytes: ByteArray,
    val mimeType: String,
    val extension: String,
)

internal object GalleryImageHelper {

    suspend fun saveImageToGallery(
        context: Context,
        imageUrl: String,
    ): Result<Uri> = withContext(Dispatchers.IO) {
        runCatching {
            val encoded = loadImageBytes(context, imageUrl)
            val fileName = "v2er_${System.currentTimeMillis()}.${encoded.extension}"
            val values = ContentValues().apply {
                put(MediaStore.Images.Media.DISPLAY_NAME, fileName)
                put(MediaStore.Images.Media.MIME_TYPE, encoded.mimeType)
                put(
                    MediaStore.Images.Media.RELATIVE_PATH,
                    "${Environment.DIRECTORY_PICTURES}/V2er",
                )
                put(MediaStore.Images.Media.IS_PENDING, 1)
            }

            val resolver = context.contentResolver
            val uri = resolver.insert(MediaStore.Images.Media.EXTERNAL_CONTENT_URI, values)
                ?: throw IOException("无法创建相册图片条目")

            try {
                resolver.openOutputStream(uri)?.use { output ->
                    output.write(encoded.bytes)
                    output.flush()
                } ?: throw IOException("无法写入相册输出流")

                val doneValues = ContentValues().apply {
                    put(MediaStore.Images.Media.IS_PENDING, 0)
                }
                resolver.update(uri, doneValues, null, null)
                uri
            } catch (t: Throwable) {
                resolver.delete(uri, null, null)
                throw t
            }
        }
    }

    suspend fun createShareIntent(
        context: Context,
        imageUrl: String,
    ): Result<Intent> = withContext(Dispatchers.IO) {
        runCatching {
            val encoded = loadImageBytes(context, imageUrl)
            val shareDir = File(context.cacheDir, "shared_images").apply { mkdirs() }
            val file = File(shareDir, "v2er_share_${System.currentTimeMillis()}.${encoded.extension}")
            file.writeBytes(encoded.bytes)

            val authority = "${context.packageName}.fileprovider"
            val contentUri = FileProvider.getUriForFile(context, authority, file)

            val sendIntent = Intent(Intent.ACTION_SEND).apply {
                type = encoded.mimeType
                putExtra(Intent.EXTRA_STREAM, contentUri)
                addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
            }
            Intent.createChooser(sendIntent, "分享图片")
        }
    }

    private suspend fun loadImageBytes(
        context: Context,
        imageUrl: String,
    ): EncodedImageData {
        val imageLoader = SingletonImageLoader.get(context)
        val request = ImageRequest.Builder(context)
            .data(imageUrl)
            .allowHardware(false)
            .build()

        val result = imageLoader.execute(request)
        if (result !is SuccessResult) {
            throw IOException("图片加载失败，无法保存或分享")
        }

        val diskCacheKey = result.diskCacheKey ?: imageUrl
        val cachedBytes = imageLoader.diskCache?.openSnapshot(diskCacheKey)?.use { snapshot ->
            runCatching { snapshot.data.toFile().readBytes() }.getOrNull()
        }
        if (cachedBytes != null && cachedBytes.isNotEmpty()) {
            val (mime, ext) = detectMimeAndExtension(cachedBytes, imageUrl)
            return EncodedImageData(
                bytes = cachedBytes,
                mimeType = mime,
                extension = ext,
            )
        }

        val bitmap = result.image.toBitmap()
        val out = ByteArrayOutputStream()
        bitmap.compress(Bitmap.CompressFormat.PNG, 100, out)
        return EncodedImageData(
            bytes = out.toByteArray(),
            mimeType = "image/png",
            extension = "png",
        )
    }

    private fun detectMimeAndExtension(bytes: ByteArray, url: String): Pair<String, String> {
        if (bytes.size >= 4) {
            // GIF87a / GIF89a
            if (bytes[0] == 0x47.toByte() && bytes[1] == 0x49.toByte() && bytes[2] == 0x46.toByte()) {
                return "image/gif" to "gif"
            }
            // PNG
            if (bytes[0] == 0x89.toByte() && bytes[1] == 0x50.toByte() &&
                bytes[2] == 0x4E.toByte() && bytes[3] == 0x47.toByte()
            ) {
                return "image/png" to "png"
            }
            // WebP (RIFF....WEBP)
            if (bytes.size >= 12 &&
                bytes[0] == 0x52.toByte() && bytes[1] == 0x49.toByte() &&
                bytes[2] == 0x46.toByte() && bytes[3] == 0x46.toByte() &&
                bytes[8] == 0x57.toByte() && bytes[9] == 0x45.toByte() &&
                bytes[10] == 0x42.toByte() && bytes[11] == 0x50.toByte()
            ) {
                return "image/webp" to "webp"
            }
            // JPEG
            if (bytes[0] == 0xFF.toByte() && bytes[1] == 0xD8.toByte()) {
                return "image/jpeg" to "jpg"
            }
        }
        val lower = url.substringBefore('?').lowercase()
        return when {
            lower.endsWith(".png") -> "image/png" to "png"
            lower.endsWith(".gif") -> "image/gif" to "gif"
            lower.endsWith(".webp") -> "image/webp" to "webp"
            else -> "image/jpeg" to "jpg"
        }
    }
}
