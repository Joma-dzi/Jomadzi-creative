package com.groo.app.navigation

import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.slideInHorizontally
import androidx.compose.animation.slideOutHorizontally
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.lifecycle.viewmodel.compose.viewModel
import androidx.navigation.NavHostController
import androidx.navigation.NavType
import androidx.navigation.compose.NavHost
import androidx.navigation.compose.composable
import androidx.navigation.compose.rememberNavController
import androidx.navigation.navArgument
import com.groo.app.AppContainer
import com.groo.app.ui.home.HomeScreen
import com.groo.app.ui.home.HomeViewModel
import com.groo.app.ui.notes.NoteEditorScreen
import com.groo.app.ui.notes.NoteEditorViewModel
import com.groo.app.ui.settings.SettingsScreen
import com.groo.app.ui.settings.SettingsViewModel

@Composable
fun GrooNavigation(
    container: AppContainer,
    settingsViewModel: SettingsViewModel,
    modifier: Modifier = Modifier,
    navController: NavHostController = rememberNavController(),
) {
    val homeViewModel: HomeViewModel = viewModel(
        factory = HomeViewModel.provideFactory(
            notesRepository = container.notesRepository,
            tasksRepository = container.tasksRepository,
            sessionManager = container.unlockedNoteSessionManager,
        ),
    )

    val safePopBackStack: () -> Unit = {
        if (navController.previousBackStackEntry != null) {
            navController.popBackStack()
        }
    }

    NavHost(
        navController = navController,
        startDestination = GrooDestination.Home.route,
        modifier = modifier,
        enterTransition = {
            fadeIn(tween(180)) + slideInHorizontally(tween(200)) { it / 8 }
        },
        exitTransition = {
            fadeOut(tween(130)) + slideOutHorizontally(tween(170)) { -it / 14 }
        },
        popEnterTransition = {
            fadeIn(tween(180)) + slideInHorizontally(tween(200)) { -it / 14 }
        },
        popExitTransition = {
            fadeOut(tween(130)) + slideOutHorizontally(tween(180)) { it / 8 }
        },
    ) {
        composable(route = GrooDestination.Home.route) {
            HomeScreen(
                viewModel = homeViewModel,
                onCreateNote = { folderId ->
                    navController.navigate(GrooDestination.NoteEditorNew.createRoute(folderId)) {
                        launchSingleTop = true
                    }
                },
                onOpenNote = { noteId ->
                    navController.navigate(GrooDestination.NoteEditorExisting.createRoute(noteId)) {
                        launchSingleTop = true
                    }
                },
                onOpenSettings = {
                    navController.navigate(GrooDestination.Settings.route) {
                        launchSingleTop = true
                    }
                },
            )
        }

        composable(
            route = GrooDestination.NoteEditorNew.route,
            arguments = listOf(
                navArgument(GrooDestination.NoteEditorNew.ARG_FOLDER_ID) {
                    type = NavType.StringType
                    nullable = true
                    defaultValue = null
                },
            ),
        ) { backStackEntry ->
            val folderId = backStackEntry.arguments?.getString(
                GrooDestination.NoteEditorNew.ARG_FOLDER_ID,
            )
            val editorViewModel: NoteEditorViewModel = viewModel(
                factory = NoteEditorViewModel.provideFactory(
                    noteId = null,
                    folderId = folderId,
                    notesRepository = container.notesRepository,
                    sessionManager = container.unlockedNoteSessionManager,
                ),
            )
            NoteEditorScreen(
                viewModel = editorViewModel,
                onNavigateBack = safePopBackStack,
            )
        }

        composable(
            route = GrooDestination.NoteEditorExisting.route,
            arguments = listOf(
                navArgument(GrooDestination.NoteEditorExisting.ARG_NOTE_ID) {
                    type = NavType.StringType
                },
            ),
        ) { backStackEntry ->
            val noteId = backStackEntry.arguments?.getString(
                GrooDestination.NoteEditorExisting.ARG_NOTE_ID,
            )
            val editorViewModel: NoteEditorViewModel = viewModel(
                factory = NoteEditorViewModel.provideFactory(
                    noteId = noteId,
                    folderId = null,
                    notesRepository = container.notesRepository,
                    sessionManager = container.unlockedNoteSessionManager,
                ),
            )
            NoteEditorScreen(
                viewModel = editorViewModel,
                onNavigateBack = safePopBackStack,
            )
        }

        composable(route = GrooDestination.Settings.route) {
            SettingsScreen(
                viewModel = settingsViewModel,
                onNavigateBack = safePopBackStack,
            )
        }
    }
}
