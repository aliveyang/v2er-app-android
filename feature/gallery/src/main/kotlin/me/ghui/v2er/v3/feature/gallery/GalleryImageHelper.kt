package me.ghui.v2er.v3.feature.gallery

import android.content.ClipData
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
import me.ghui.v2er.v3.core.model.suspendRunCatching
import java.io.File
import java.io.FileInputStream
import java.io.FileOutputStream
import java.io.IOException
import java.io.OutputStream

internal object GalleryImageHelper {

    private const val SHARE_DIR_NAME = "shared_images"
    private const val SHARE_FILE_TTL_MS = 24L * 60L * 60L * 1000L

    private sealed interface ImagePayload {
        val mimeType: String
        val extension: String

        class DiskFile(
            val file: File,
            override val mimeType: String,
            override val extension: String,
        ) : ImagePayload

        class EncodedBitmap(
            val bitmap: Bitmap,
            override val mimeType: String = "image/png",
            override val extension: String = "png",
        ) : ImagePayload

        fun writeTo(output: OutputStream) {
            when (this) {
                is DiskFile -> FileInputStream(file).use { input ->
                    input.copyTo(output, bufferSize = 16 * 1024)
                }
                is EncodedBitmap -> {
                    bitmap.compress(Bitmap.CompressFormat.PNG, 100, output)
                }
            }
        }
    }

    suspend fun saveImageToGallery(
        context: Context,
        imageUrl: String,
    ): Result<Uri> = withContext(Dispatchers.IO) {
        suspendRunCatching {
            withLoadedImage(context, imageUrl) { payload ->
                val fileName = "v2er_${System.currentTimeMillis()}.${payload.extension}"
                val values = ContentValues().apply {
                    put(MediaStore.Images.Media.DISPLAY_NAME, fileName)
                    put(MediaStore.Images.Media.MIME_TYPE, payload.mimeType)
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
                        payload.writeTo(output)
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
    }

    suspend fun createShareIntent(
        context: Context,
        imageUrl: String,
    ): Result<Intent> = withContext(Dispatchers.IO) {
        suspendRunCatching {
            withLoadedImage(context, imageUrl) { payload ->
                val shareDir = File(context.cacheDir, SHARE_DIR_NAME).apply { mkdirs() }
                cleanupStaleSharedImages(shareDir)
                val file = File(shareDir, "v2er_share_${System.currentTimeMillis()}.${payload.extension}")
                try {
                    FileOutputStream(file).use { out ->
                        payload.writeTo(out)
                        out.flush()
                    }
                } catch (t: Throwable) {
                    runCatching { file.delete() }
                    throw t
                }

                val authority = "${context.packageName}.fileprovider"
                val contentUri = FileProvider.getUriForFile(context, authority, file)

                val sendIntent = Intent(Intent.ACTION_SEND).apply {
                    type = payload.mimeType
                    putExtra(Intent.EXTRA_STREAM, contentUri)
                    clipData = ClipData.newRawUri("image", contentUri)
                    addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
                }
                Intent.createChooser(sendIntent, "分享图片").apply {
                    addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
                }
            }
        }
    }

    private fun cleanupStaleSharedImages(shareDir: File) {
        val cutoff = System.currentTimeMillis() - SHARE_FILE_TTL_MS
        runCatching {
            shareDir.listFiles()?.forEach { file ->
                if (file.isFile && file.lastModified() < cutoff) {
                    file.delete()
                }
            }
        }
    }

    private suspend fun <T> withLoadedImage(
        context: Context,
        imageUrl: String,
        consumer: (ImagePayload) -> T,
    ): T {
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
        val snapshot = imageLoader.diskCache?.openSnapshot(diskCacheKey)
        if (snapshot != null) {
            snapshot.use { snap ->
                val cachedFile = snap.data.toFile()
                if (cachedFile.isFile && cachedFile.length() > 0L) {
                    val header = readMagicHeader(cachedFile)
                    val (mime, ext) = detectMimeAndExtension(header, imageUrl)
                    return consumer(ImagePayload.DiskFile(cachedFile, mime, ext))
                }
            }
        }

        val bitmap = result.image.toBitmap()
        return consumer(ImagePayload.EncodedBitmap(bitmap))
    }

    private fun readMagicHeader(file: File): ByteArray {
        val buf = ByteArray(12)
        val count = runCatching {
            FileInputStream(file).use { it.read(buf) }
        }.getOrDefault(0)
        return if (count > 0) buf.copyOf(count) else ByteArray(0)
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
