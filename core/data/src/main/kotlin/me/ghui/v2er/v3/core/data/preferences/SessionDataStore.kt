package me.ghui.v2er.v3.core.data.preferences

import androidx.datastore.core.DataStore
import androidx.datastore.preferences.core.Preferences
import androidx.datastore.preferences.core.edit
import androidx.datastore.preferences.core.stringPreferencesKey
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.map
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json
import me.ghui.v2er.v3.core.model.UserSession

class SessionDataStore(
    private val dataStore: DataStore<Preferences>,
    private val json: Json,
) {
    val session: Flow<UserSession?> = dataStore.data.map { prefs ->
        val raw = prefs[KEY_USER_SESSION_JSON]
        if (raw.isNullOrBlank()) {
            null
        } else {
            runCatching { json.decodeFromString<UserSession>(raw) }.getOrNull()
        }
    }

    suspend fun saveSession(session: UserSession) {
        val encoded = json.encodeToString(session)
        dataStore.edit { prefs ->
            prefs[KEY_USER_SESSION_JSON] = encoded
        }
    }

    suspend fun clearSession() {
        dataStore.edit { prefs ->
            prefs.remove(KEY_USER_SESSION_JSON)
        }
    }

    private companion object {
        val KEY_USER_SESSION_JSON = stringPreferencesKey("user_session_json")
    }
}
