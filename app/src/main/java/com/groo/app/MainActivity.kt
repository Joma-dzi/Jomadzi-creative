package com.groo.app

import android.os.Bundle
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.ui.platform.LocalContext
import androidx.fragment.app.FragmentActivity
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewmodel.compose.viewModel
import com.groo.app.navigation.GrooNavigation
import com.groo.app.ui.settings.SettingsViewModel
import com.groo.app.ui.theme.GrooTheme

class MainActivity : FragmentActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge()
        setContent {
            GrooApp()
        }
    }

    override fun onStop() {
        super.onStop()
        // Automatically re-lock protected note sessions when the app leaves the foreground.
        if (!isChangingConfigurations) {
            (application as? GrooApplication)?.container?.unlockedNoteSessionManager?.lockAll()
        }
    }
}

@Composable
fun GrooApp(
    appContainer: AppContainer = (LocalContext.current.applicationContext as GrooApplication).container,
) {
    val settingsViewModel: SettingsViewModel = viewModel(
        factory = SettingsViewModel.provideFactory(appContainer.settingsRepository),
    )
    val settings by settingsViewModel.settings.collectAsStateWithLifecycle()

    GrooTheme(
        appearanceMode = settings.appearanceMode,
    ) {
        GrooNavigation(
            container = appContainer,
            settingsViewModel = settingsViewModel,
        )
    }
}
