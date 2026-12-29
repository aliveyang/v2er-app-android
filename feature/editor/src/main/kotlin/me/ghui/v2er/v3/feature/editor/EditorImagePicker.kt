package me.ghui.v2er.v3.feature.editor

import android.content.Context
import android.net.Uri
import android.provider.OpenableColumns
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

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
            val fileName = resolver.query(uri, arrayOf(OpenableColumns.DISPLAY_NAME), null, null, null)
                ?.use { cursor ->
                    if (cursor.moveToFirst()) cursor.getString(0) else null
                }
                ?: "upload.jpg"
            val bytes = resolver.openInputStream(uri)?.use { it.readBytes() } ?: return@runCatching null
            EditorPickedImage(bytes = bytes, fileName = fileName, mimeType = mimeType)
        }.getOrNull()
    }
