package me.ghui.v2er.v3.core.data.repository

import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.first
import me.ghui.v2er.v3.core.data.preferences.HistoryDataStore
import me.ghui.v2er.v3.core.data.preferences.SettingsDataStore
import me.ghui.v2er.v3.core.model.ImgurUploadItem
import me.ghui.v2er.v3.core.network.thirdparty.ImgurService
import javax.inject.Inject
import javax.inject.Singleton

interface ImgurRepository {
    val uploadHistory: Flow<List<ImgurUploadItem>>

    suspend fun uploadImage(
        bytes: ByteArray,
        fileName: String = "upload.jpg",
        mimeType: String = "image/*",
    ): ImgurUploadItem

    suspend fun deleteUploadItem(id: String)
    suspend fun clearHistory()
}

@Singleton
class DefaultImgurRepository @Inject constructor(
    private val imgurService: ImgurService,
    private val settingsDataStore: SettingsDataStore,
    private val historyDataStore: HistoryDataStore,
) : ImgurRepository {

    override val uploadHistory: Flow<List<ImgurUploadItem>> = historyDataStore.imgurUploadHistory

    override suspend fun uploadImage(
        bytes: ByteArray,
        fileName: String,
        mimeType: String,
    ): ImgurUploadItem {
        val customClientId = settingsDataStore.settings.first().imgurClientId
        val item = imgurService.uploadImage(
            bytes = bytes,
            fileName = fileName,
            mimeType = mimeType,
            customClientId = customClientId,
        )
        historyDataStore.addImgurUpload(item)
        return item
    }

    override suspend fun deleteUploadItem(id: String) = historyDataStore.removeImgurUpload(id)

    override suspend fun clearHistory() = historyDataStore.clearImgurUploadHistory()
}
