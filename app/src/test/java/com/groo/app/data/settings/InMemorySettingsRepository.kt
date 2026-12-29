package com.groo.app.data.settings

import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update

class InMemorySettingsRepository(
    initialSettings: AppSettings = AppSettings(),
) : SettingsRepository {
    private val _settings = MutableStateFlow(initialSettings)
    override val settings: Flow<AppSettings> = _settings.asStateFlow()

    override suspend fun setAppearanceMode(mode: AppearanceMode) {
        _settings.update { it.copy(appearanceMode = mode) }
    }
}
