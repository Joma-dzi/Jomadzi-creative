package com.groo.app

import android.app.Application
import android.content.Context
import com.groo.app.data.db.GrooDatabase
import com.groo.app.data.notes.NotesRepository
import com.groo.app.data.notes.RoomNotesRepository
import com.groo.app.data.settings.DataStoreSettingsRepository
import com.groo.app.data.settings.SettingsRepository
import com.groo.app.data.tasks.RoomTasksRepository
import com.groo.app.data.tasks.TasksRepository
import com.groo.app.security.AndroidKeystoreNoteCryptoManager
import com.groo.app.security.NoteCryptoManager
import com.groo.app.security.UnlockedNoteSessionManager

interface AppContainer {
    val notesRepository: NotesRepository
    val tasksRepository: TasksRepository
    val settingsRepository: SettingsRepository
    val noteCryptoManager: NoteCryptoManager
    val unlockedNoteSessionManager: UnlockedNoteSessionManager
}

class DefaultAppContainer(
    context: Context,
) : AppContainer {
    private val database: GrooDatabase by lazy { GrooDatabase.getInstance(context) }

    override val noteCryptoManager: NoteCryptoManager by lazy {
        AndroidKeystoreNoteCryptoManager()
    }

    override val unlockedNoteSessionManager: UnlockedNoteSessionManager by lazy {
        UnlockedNoteSessionManager()
    }

    override val notesRepository: NotesRepository by lazy {
        RoomNotesRepository(
            database = database,
            cryptoManager = noteCryptoManager,
        )
    }

    override val tasksRepository: TasksRepository by lazy {
        RoomTasksRepository(database = database)
    }

    override val settingsRepository: SettingsRepository by lazy {
        DataStoreSettingsRepository(context = context)
    }
}

class GrooApplication : Application() {
    lateinit var container: AppContainer
        private set

    override fun onCreate() {
        super.onCreate()
        container = DefaultAppContainer(this)
    }
}
