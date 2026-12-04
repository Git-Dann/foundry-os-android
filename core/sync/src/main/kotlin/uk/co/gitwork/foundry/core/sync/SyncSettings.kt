package uk.co.gitwork.foundry.core.sync

import android.content.Context
import androidx.datastore.preferences.core.booleanPreferencesKey
import androidx.datastore.preferences.core.edit
import androidx.datastore.preferences.core.stringPreferencesKey
import androidx.datastore.preferences.preferencesDataStore
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.map

private val Context.syncStore by preferencesDataStore("sync_settings")

data class SyncConfig(
    /** Base URL of the processing destination, e.g. http://192.168.1.20:8787 for the dev server. */
    val endpoint: String,
    val destinationName: String,
    val wifiOnly: Boolean,
    val hasToken: Boolean,
) {
    val isConfigured: Boolean get() = endpoint.isNotBlank() && hasToken
}

/**
 * Where queued work goes. Nothing is preconfigured: until the user sets an endpoint and
 * token, recordings stay QUEUED and the UI says why. There is no hidden default backend.
 */
class SyncSettings(private val context: Context, private val secrets: SecretStore) {
    private val endpointKey = stringPreferencesKey("endpoint")
    private val nameKey = stringPreferencesKey("destination_name")
    private val wifiKey = booleanPreferencesKey("wifi_only")

    val config: Flow<SyncConfig> = context.syncStore.data.map {
        SyncConfig(
            endpoint = it[endpointKey].orEmpty(),
            destinationName = it[nameKey] ?: "Dev ingest server",
            wifiOnly = it[wifiKey] ?: false,
            hasToken = secrets.get(TOKEN) != null,
        )
    }

    suspend fun current(): SyncConfig = config.first()

    suspend fun update(endpoint: String, destinationName: String, wifiOnly: Boolean, token: String?) {
        context.syncStore.edit {
            it[endpointKey] = endpoint.trim()
            it[nameKey] = destinationName.trim().ifEmpty { "Dev ingest server" }
            it[wifiKey] = wifiOnly
        }
        if (token != null) secrets.put(TOKEN, token.trim())
    }

    fun token(): String? = secrets.get(TOKEN)

    private companion object { const val TOKEN = "ingest_token" }
}
