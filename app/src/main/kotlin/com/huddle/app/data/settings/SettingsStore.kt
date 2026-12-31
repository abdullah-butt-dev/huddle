package com.huddle.app.data.settings

import android.content.Context
import androidx.datastore.preferences.core.MutablePreferences
import androidx.datastore.preferences.core.booleanPreferencesKey
import androidx.datastore.preferences.core.edit
import androidx.datastore.preferences.core.intPreferencesKey
import androidx.datastore.preferences.core.stringPreferencesKey
import androidx.datastore.preferences.preferencesDataStore
import java.util.UUID
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.map

private val Context.dataStore by preferencesDataStore("settings")

data class Settings(
    val name: String = "",
    val autoApproveWithCode: Boolean = false,
    val anonymousByDefault: Boolean = false,
    val sessionHours: Int = 3,
)

class SettingsStore(context: Context) {
    private val store = context.applicationContext.dataStore

    val settings: Flow<Settings> = store.data.map {
        Settings(
            name = it[NAME].orEmpty(),
            autoApproveWithCode = it[AUTO_APPROVE] ?: false,
            anonymousByDefault = it[ANONYMOUS] ?: false,
            sessionHours = it[HOURS] ?: 3,
        )
    }

    suspend fun setName(value: String) = put { it[NAME] = value }
    suspend fun setAutoApprove(value: Boolean) = put { it[AUTO_APPROVE] = value }
    suspend fun setAnonymousByDefault(value: Boolean) = put { it[ANONYMOUS] = value }
    suspend fun setSessionHours(value: Int) = put { it[HOURS] = value }

    /** A random id made by Huddle on first use. Not tied to any hardware identifier. */
    suspend fun deviceId(): String {
        store.data.first()[DEVICE_ID]?.let { return it }
        return store.edit { if (it[DEVICE_ID] == null) it[DEVICE_ID] = UUID.randomUUID().toString() }[DEVICE_ID]
            .orEmpty()
    }

    private suspend fun put(change: (MutablePreferences) -> Unit) {
        store.edit { change(it) }
    }

    companion object {
        val HOUR_OPTIONS = listOf(1, 3, 6, 12)
        private val NAME = stringPreferencesKey("name")
        private val AUTO_APPROVE = booleanPreferencesKey("auto_approve_with_code")
        private val ANONYMOUS = booleanPreferencesKey("anonymous_by_default")
        private val HOURS = intPreferencesKey("session_hours")
        private val DEVICE_ID = stringPreferencesKey("device_id")
    }
}
