package me.ghui.v2er.v3.feature.editor

import android.content.Context
import android.net.Uri
import android.provider.OpenableColumns
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.io.ByteArrayOutputStream

private const val MAX_EDITOR_IMAGE_BYTES = 10 * 1024 * 1024

internal data class EditorPickedImage(
    val bytes: ByteArray,
    val fileName: String,
    val mimeType: String,
)

internal suspend fun readEditorPickedImage(context: Context, uri: Uri): EditorPickedImage? =
    withContext(Dispatchers.IO) {
        runCatching {
            val resolver = context.contentResolver
            val mimeType = resolver.getType(uri) ?: "image/jpeg"
            var fileName = "upload.jpg"
            var reportedSize = -1L
            resolver.query(
                uri,
                arrayOf(OpenableColumns.DISPLAY_NAME, OpenableColumns.SIZE),
                null,
                null,
                null,
            )?.use { cursor ->
                if (cursor.moveToFirst()) {
                    val nameIdx = cursor.getColumnIndex(OpenableColumns.DISPLAY_NAME)
                    if (nameIdx >= 0 && !cursor.isNull(nameIdx)) {
                        fileName = cursor.getString(nameIdx) ?: fileName
                    }
                    val sizeIdx = cursor.getColumnIndex(OpenableColumns.SIZE)
                    if (sizeIdx >= 0 && !cursor.isNull(sizeIdx)) {
                        reportedSize = cursor.getLong(sizeIdx)
                    }
                }
            }
            if (reportedSize > MAX_EDITOR_IMAGE_BYTES) {
                return@runCatching EditorPickedImage(
                    bytes = ByteArray(MAX_EDITOR_IMAGE_BYTES + 1),
                    fileName = fileName,
                    mimeType = mimeType,
                )
            }
            val bytes = resolver.openInputStream(uri)?.use { input ->
                val buffer = ByteArray(16 * 1024)
                val out = ByteArrayOutputStream()
                var total = 0
                while (true) {
                    val read = input.read(buffer)
                    if (read <= 0) break
                    total += read
                    if (total > MAX_EDITOR_IMAGE_BYTES) {
                        return@use ByteArray(MAX_EDITOR_IMAGE_BYTES + 1)
                    }
                    out.write(buffer, 0, read)
                }
                out.toByteArray()
            } ?: return@runCatching null
            EditorPickedImage(bytes = bytes, fileName = fileName, mimeType = mimeType)
        }.getOrNull()
    }
