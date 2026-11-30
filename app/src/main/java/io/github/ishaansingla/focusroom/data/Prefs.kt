package io.github.ishaansingla.focusroom.data

import android.content.Context
import androidx.datastore.preferences.core.edit
import androidx.datastore.preferences.core.stringPreferencesKey
import androidx.datastore.preferences.preferencesDataStore
import io.github.ishaansingla.focusroom.BuildConfig
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.map
import java.util.UUID

private val Context.dataStore by preferencesDataStore("focusroom")

class Prefs(private val context: Context) {
    private object Keys {
        val deviceId = stringPreferencesKey("device_id")
        val name = stringPreferencesKey("name")
        val server = stringPreferencesKey("server_url")
    }

    val name: Flow<String> = context.dataStore.data.map { it[Keys.name].orEmpty() }
    val serverUrl: Flow<String> = context.dataStore.data.map { it[Keys.server] ?: BuildConfig.DEFAULT_SERVER }

    /** Random per-install id. Lets the server recognise you when you reconnect. */
    suspend fun deviceId(): String {
        context.dataStore.data.first()[Keys.deviceId]?.let { return it }
        val fresh = UUID.randomUUID().toString()
        context.dataStore.edit { if (it[Keys.deviceId] == null) it[Keys.deviceId] = fresh }
        return context.dataStore.data.first()[Keys.deviceId]!!
    }

    suspend fun setName(value: String) = context.dataStore.edit { it[Keys.name] = value }

    suspend fun setServerUrl(value: String?) = context.dataStore.edit {
        if (value == null) it.remove(Keys.server) else it[Keys.server] = value
    }
}
