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
    /** Signed in with Foundry (OAuth): the token comes from [FoundryAuth], not a pasted one. */
    val foundry: Boolean = false,
) {
    val isConfigured: Boolean get() = endpoint.isNotBlank() && (hasToken || foundry)

    /** Why sync can't run, in words for the UI, or null when it can. */
    val notReadyReason: String? get() = when {
        endpoint.isBlank() -> "Sign in with Foundry, or set a dev endpoint, first."
        !hasToken && !foundry -> "Add an access token, or sign in with Foundry."
        else -> null
    }
}

/**
 * Where queued work goes. Nothing is preconfigured: until the user sets an endpoint and
 * token, recordings stay QUEUED and the UI says why. There is no hidden default backend.
 */
class SyncSettings(private val context: Context, private val secrets: SecretStore) {
    private val endpointKey = stringPreferencesKey("endpoint")
    private val nameKey = stringPreferencesKey("destination_name")
    private val wifiKey = booleanPreferencesKey("wifi_only")
    private val foundryKey = booleanPreferencesKey("foundry")

    val config: Flow<SyncConfig> = context.syncStore.data.map {
        SyncConfig(
            endpoint = it[endpointKey].orEmpty(),
            destinationName = it[nameKey] ?: "Dev ingest server",
            wifiOnly = it[wifiKey] ?: false,
            hasToken = secrets.get(TOKEN) != null,
            foundry = it[foundryKey] ?: false,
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

    /** After "Sign in with Foundry" succeeds: sync goes to Foundry with the OAuth token. */
    suspend fun useFoundry(baseUrl: String) {
        context.syncStore.edit {
            it[endpointKey] = baseUrl.trimEnd('/')
            it[nameKey] = "Foundry"
            it[foundryKey] = true
        }
    }

    /** Signed out: back to the dev token, if one is saved. */
    suspend fun leaveFoundry() {
        context.syncStore.edit { it[foundryKey] = false; it[nameKey] = "Dev ingest server" }
    }

    fun token(): String? = secrets.get(TOKEN)

    private companion object { const val TOKEN = "ingest_token" }
}
