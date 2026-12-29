package com.groo.app.data.settings

import android.content.Context
import androidx.datastore.core.DataStore
import androidx.datastore.preferences.core.Preferences
import androidx.datastore.preferences.core.edit
import androidx.datastore.preferences.core.emptyPreferences
import androidx.datastore.preferences.core.stringPreferencesKey
import androidx.datastore.preferences.preferencesDataStore
import java.io.IOException
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.catch
import kotlinx.coroutines.flow.map

private val Context.grooSettingsDataStore: DataStore<Preferences> by preferencesDataStore(
    name = "groo_settings",
)

interface SettingsRepository {
    val settings: Flow<AppSettings>

    suspend fun setAppearanceMode(mode: AppearanceMode)
}

class DataStoreSettingsRepository(
    context: Context,
) : SettingsRepository {
    private val dataStore = context.applicationContext.grooSettingsDataStore

    override val settings: Flow<AppSettings> = dataStore.data
        .catch { exception ->
            if (exception is IOException) {
                emit(emptyPreferences())
            } else {
                throw exception
            }
        }
        .map { prefs ->
            val appearanceName = prefs[KEY_APPEARANCE_MODE]
            AppSettings(
                appearanceMode = AppearanceMode.entries.firstOrNull { it.name == appearanceName }
                    ?: AppearanceMode.AUTOMATIC,
            )
        }

    override suspend fun setAppearanceMode(mode: AppearanceMode) {
        dataStore.edit { prefs -> prefs[KEY_APPEARANCE_MODE] = mode.name }
    }

    companion object {
        private val KEY_APPEARANCE_MODE = stringPreferencesKey("appearance_mode")
    }
}
