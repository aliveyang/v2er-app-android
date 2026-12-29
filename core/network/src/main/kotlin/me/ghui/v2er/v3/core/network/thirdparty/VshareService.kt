package me.ghui.v2er.v3.core.network.thirdparty

import kotlinx.serialization.json.Json
import me.ghui.v2er.v3.core.model.VshareVersionInfo
import me.ghui.v2er.v3.core.network.client.ApiClient
import me.ghui.v2er.v3.core.network.client.awaitBodyString
import okhttp3.OkHttpClient
import okhttp3.Request

class VshareService(
    private val client: OkHttpClient,
    private val json: Json,
    private val endpointUrl: String = DEFAULT_ENDPOINT,
) {
    suspend fun fetchVersionInfo(): VshareVersionInfo {
        val request = Request.Builder()
            .url(endpointUrl)
            .get()
            .header("Accept", "application/json")
            .build()
        val (body, _) = client.newCall(request).awaitBodyString()
        return json.decodeFromString(body)
    }

    companion object {
        const val DEFAULT_ENDPOINT = "https://v2er.app/api/vshare-version.json"
    }
}
