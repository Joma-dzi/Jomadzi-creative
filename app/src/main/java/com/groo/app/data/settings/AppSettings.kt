package com.groo.app.data.settings

import androidx.compose.runtime.Immutable

enum class AppearanceMode {
    AUTOMATIC,
    LIGHT,
    DARK,
}

@Immutable
data class AppSettings(
    val appearanceMode: AppearanceMode = AppearanceMode.AUTOMATIC,
)
