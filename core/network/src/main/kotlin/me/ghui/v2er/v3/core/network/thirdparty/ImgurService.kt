package me.ghui.v2er.v3.core.network.thirdparty

import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json
import me.ghui.v2er.v3.core.model.ImgurUploadItem
import me.ghui.v2er.v3.core.network.client.UploadClient
import me.ghui.v2er.v3.core.network.client.awaitBodyString
import okhttp3.MediaType.Companion.toMediaTypeOrNull
import okhttp3.MultipartBody
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.asRequestBody
import okhttp3.RequestBody.Companion.toRequestBody
import java.io.File
import java.io.IOException

class FileTooLargeException(message: String) : IOException(message)

class ImgurService(
    private val uploadClient: OkHttpClient,
    private val json: Json,
    private val uploadEndpoint: String = UPLOAD_ENDPOINT,
) {
    suspend fun uploadImage(
        file: File,
        customClientId: String = "",
    ): ImgurUploadItem {
        if (file.length() > MAX_FILE_SIZE_BYTES) {
            throw FileTooLargeException("Image exceeds 10MB Imgur limit (${file.length()} bytes)")
        }
        val requestBody = file.asRequestBody("image/*".toMediaTypeOrNull())
        val multipart = MultipartBody.Builder()
            .setType(MultipartBody.FORM)
            .addFormDataPart("image", file.name, requestBody)
            .build()
        return executeUpload(multipart, customClientId)
    }

    suspend fun uploadImage(
        bytes: ByteArray,
        fileName: String = "upload.jpg",
        mimeType: String = "image/*",
        customClientId: String = "",
    ): ImgurUploadItem {
        if (bytes.size.toLong() > MAX_FILE_SIZE_BYTES) {
            throw FileTooLargeException("Image exceeds 10MB Imgur limit (${bytes.size} bytes)")
        }
        val requestBody = bytes.toRequestBody(mimeType.toMediaTypeOrNull())
        val multipart = MultipartBody.Builder()
            .setType(MultipartBody.FORM)
            .addFormDataPart("image", fileName, requestBody)
            .build()
        return executeUpload(multipart, customClientId)
    }

    private suspend fun executeUpload(
        multipart: MultipartBody,
        customClientId: String,
    ): ImgurUploadItem {
        val clientId = customClientId.trim().ifEmpty { DEFAULT_CLIENT_ID }
        val request = Request.Builder()
            .url(uploadEndpoint)
            .header("Authorization", "Client-ID $clientId")
            .header("Accept", "application/json")
            .post(multipart)
            .build()

        val (body, _) = uploadClient.newCall(request).awaitBodyString()
        val response = json.decodeFromString<ImgurResponseDto>(body)
        if (!response.success || response.data == null || response.data.link.isBlank()) {
            throw IOException("Imgur upload failed (status=${response.status})")
        }
        val data = response.data
        return ImgurUploadItem(
            id = data.id,
            link = data.link,
            thumbnailLink = buildThumbnailLink(data.link),
            deleteHash = data.deleteHash,
            width = data.width,
            height = data.height,
            size = data.size,
            mimeType = data.type,
            uploadedAtEpochSeconds = data.datetime,
        )
    }

    @Serializable
    private data class ImgurResponseDto(
        val success: Boolean = false,
        val status: Int = 0,
        val data: ImgurDataDto? = null,
    )

    @Serializable
    private data class ImgurDataDto(
        val id: String = "",
        val link: String = "",
        @SerialName("deletehash") val deleteHash: String = "",
        val width: Int = 0,
        val height: Int = 0,
        val size: Long = 0L,
        val type: String = "",
        val datetime: Long = 0L,
    )

    companion object {
        const val UPLOAD_ENDPOINT = "https://api.imgur.com/3/image"
        const val DEFAULT_CLIENT_ID = "546c25a59c58ad7"
        const val MAX_FILE_SIZE_BYTES = 10L * 1024 * 1024
        const val MAX_UPLOAD_HISTORY = 100

        fun buildThumbnailLink(link: String): String {
            val dotIndex = link.lastIndexOf('.')
            return if (dotIndex > 0) {
                link.substring(0, dotIndex) + "s" + link.substring(dotIndex)
            } else {
                link
            }
        }
    }
}
