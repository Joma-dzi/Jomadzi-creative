package com.groo.app.data.db

import android.content.Context
import androidx.room.Database
import androidx.room.Room
import androidx.room.RoomDatabase
import androidx.room.migration.Migration
import androidx.sqlite.db.SupportSQLiteDatabase

@Database(
    entities = [
        NoteFolderEntity::class,
        TaskFolderEntity::class,
        NoteEntity::class,
        TaskEntity::class,
    ],
    version = 2,
    exportSchema = false,
)
abstract class GrooDatabase : RoomDatabase() {
    abstract fun noteFolderDao(): NoteFolderDao
    abstract fun taskFolderDao(): TaskFolderDao
    abstract fun noteDao(): NoteDao
    abstract fun taskDao(): TaskDao

    companion object {
        const val DATABASE_NAME = "groo_database"
        const val DEFAULT_NOTES_FOLDER_ID = "default_notes_folder"
        const val DEFAULT_TASKS_FOLDER_ID = "default_tasks_folder"
        const val DEFAULT_FOLDER_NAME = "General"

        /**
         * Non-destructive migration from v1 (flat notes & tasks with descriptions,
         * no folders or per-note lock columns) to v2 (independent note/task folders,
         * strict foreign keys, per-note lock metadata, simplified tasks without descriptions).
         */
        val MIGRATION_1_2 = object : Migration(1, 2) {
            override fun migrate(db: SupportSQLiteDatabase) {
                val now = System.currentTimeMillis()

                // 1. Create independent folder tables.
                db.execSQL(
                    """
                    CREATE TABLE IF NOT EXISTS `note_folders` (
                        `id` TEXT NOT NULL,
                        `name` TEXT NOT NULL,
                        `is_default` INTEGER NOT NULL,
                        `created_at` INTEGER NOT NULL,
                        `updated_at` INTEGER NOT NULL,
                        PRIMARY KEY(`id`)
                    )
                    """.trimIndent(),
                )
                db.execSQL("CREATE INDEX IF NOT EXISTS `index_note_folders_is_default` ON `note_folders` (`is_default`)")
                db.execSQL("CREATE INDEX IF NOT EXISTS `index_note_folders_created_at` ON `note_folders` (`created_at`)")

                db.execSQL(
                    """
                    CREATE TABLE IF NOT EXISTS `task_folders` (
                        `id` TEXT NOT NULL,
                        `name` TEXT NOT NULL,
                        `is_default` INTEGER NOT NULL,
                        `created_at` INTEGER NOT NULL,
                        `updated_at` INTEGER NOT NULL,
                        PRIMARY KEY(`id`)
                    )
                    """.trimIndent(),
                )
                db.execSQL("CREATE INDEX IF NOT EXISTS `index_task_folders_is_default` ON `task_folders` (`is_default`)")
                db.execSQL("CREATE INDEX IF NOT EXISTS `index_task_folders_created_at` ON `task_folders` (`created_at`)")

                // 2. Seed default folders idempotently.
                insertDefaultFoldersSql(db, now)

                // 3. Migrate existing notes into default notes folder without losing data.
                db.execSQL(
                    """
                    CREATE TABLE IF NOT EXISTS `notes_new` (
                        `id` TEXT NOT NULL,
                        `folder_id` TEXT NOT NULL,
                        `title` TEXT NOT NULL,
                        `content` TEXT NOT NULL,
                        `is_locked` INTEGER NOT NULL,
                        `encrypted_title` TEXT,
                        `encrypted_content` TEXT,
                        `created_at` INTEGER NOT NULL,
                        `updated_at` INTEGER NOT NULL,
                        PRIMARY KEY(`id`),
                        FOREIGN KEY(`folder_id`) REFERENCES `note_folders`(`id`) ON UPDATE NO ACTION ON DELETE CASCADE
                    )
                    """.trimIndent(),
                )
                if (tableExists(db, "notes")) {
                    db.execSQL(
                        """
                        INSERT INTO `notes_new` (`id`, `folder_id`, `title`, `content`, `is_locked`, `encrypted_title`, `encrypted_content`, `created_at`, `updated_at`)
                        SELECT `id`, '$DEFAULT_NOTES_FOLDER_ID', `title`, `content`, 0, NULL, NULL, `created_at`, `updated_at`
                        FROM `notes`
                        """.trimIndent(),
                    )
                    db.execSQL("DROP TABLE `notes`")
                }
                db.execSQL("ALTER TABLE `notes_new` RENAME TO `notes`")
                db.execSQL("CREATE INDEX IF NOT EXISTS `index_notes_folder_id` ON `notes` (`folder_id`)")
                db.execSQL("CREATE INDEX IF NOT EXISTS `index_notes_updated_at` ON `notes` (`updated_at`)")
                db.execSQL("CREATE INDEX IF NOT EXISTS `index_notes_is_locked` ON `notes` (`is_locked`)")

                // 4. Migrate existing tasks into default tasks folder (preserving title, completion, timestamps; dropping description).
                db.execSQL(
                    """
                    CREATE TABLE IF NOT EXISTS `tasks_new` (
                        `id` TEXT NOT NULL,
                        `folder_id` TEXT NOT NULL,
                        `title` TEXT NOT NULL,
                        `is_completed` INTEGER NOT NULL,
                        `created_at` INTEGER NOT NULL,
                        `updated_at` INTEGER NOT NULL,
                        `completed_at` INTEGER,
                        PRIMARY KEY(`id`),
                        FOREIGN KEY(`folder_id`) REFERENCES `task_folders`(`id`) ON UPDATE NO ACTION ON DELETE CASCADE
                    )
                    """.trimIndent(),
                )
                if (tableExists(db, "tasks")) {
                    db.execSQL(
                        """
                        INSERT INTO `tasks_new` (`id`, `folder_id`, `title`, `is_completed`, `created_at`, `updated_at`, `completed_at`)
                        SELECT `id`, '$DEFAULT_TASKS_FOLDER_ID', `title`, `is_completed`, `created_at`, `updated_at`, `completed_at`
                        FROM `tasks`
                        """.trimIndent(),
                    )
                    db.execSQL("DROP TABLE `tasks`")
                }
                db.execSQL("ALTER TABLE `tasks_new` RENAME TO `tasks`")
                db.execSQL("CREATE INDEX IF NOT EXISTS `index_tasks_folder_id` ON `tasks` (`folder_id`)")
                db.execSQL("CREATE INDEX IF NOT EXISTS `index_tasks_is_completed` ON `tasks` (`is_completed`)")
                db.execSQL("CREATE INDEX IF NOT EXISTS `index_tasks_created_at` ON `tasks` (`created_at`)")
            }
        }

        private fun tableExists(db: SupportSQLiteDatabase, tableName: String): Boolean {
            db.query(
                "SELECT 1 FROM sqlite_master WHERE type = 'table' AND name = ?",
                arrayOf(tableName),
            ).use { cursor ->
                return cursor.moveToFirst()
            }
        }

        private fun insertDefaultFoldersSql(db: SupportSQLiteDatabase, now: Long) {
            db.execSQL(
                "INSERT OR IGNORE INTO `note_folders` (`id`, `name`, `is_default`, `created_at`, `updated_at`) VALUES (?, ?, 1, ?, ?)",
                arrayOf<Any>(DEFAULT_NOTES_FOLDER_ID, DEFAULT_FOLDER_NAME, now, now),
            )
            db.execSQL(
                "INSERT OR IGNORE INTO `task_folders` (`id`, `name`, `is_default`, `created_at`, `updated_at`) VALUES (?, ?, 1, ?, ?)",
                arrayOf<Any>(DEFAULT_TASKS_FOLDER_ID, DEFAULT_FOLDER_NAME, now, now),
            )
        }

        private fun ensureAtLeastOneFolderExists(db: SupportSQLiteDatabase) {
            val now = System.currentTimeMillis()
            db.query("SELECT COUNT(*) FROM `note_folders`").use { cursor ->
                if (cursor.moveToFirst() && cursor.getInt(0) == 0) {
                    db.execSQL(
                        "INSERT OR IGNORE INTO `note_folders` (`id`, `name`, `is_default`, `created_at`, `updated_at`) VALUES (?, ?, 1, ?, ?)",
                        arrayOf<Any>(DEFAULT_NOTES_FOLDER_ID, DEFAULT_FOLDER_NAME, now, now),
                    )
                }
            }
            db.query("SELECT COUNT(*) FROM `task_folders`").use { cursor ->
                if (cursor.moveToFirst() && cursor.getInt(0) == 0) {
                    db.execSQL(
                        "INSERT OR IGNORE INTO `task_folders` (`id`, `name`, `is_default`, `created_at`, `updated_at`) VALUES (?, ?, 1, ?, ?)",
                        arrayOf<Any>(DEFAULT_TASKS_FOLDER_ID, DEFAULT_FOLDER_NAME, now, now),
                    )
                }
            }
        }

        fun createCallback(): Callback = object : Callback() {
            override fun onCreate(db: SupportSQLiteDatabase) {
                super.onCreate(db)
                insertDefaultFoldersSql(db, System.currentTimeMillis())
            }

            override fun onOpen(db: SupportSQLiteDatabase) {
                super.onOpen(db)
                db.execSQL("PRAGMA foreign_keys = ON")
                ensureAtLeastOneFolderExists(db)
            }
        }

        @Volatile
        private var instance: GrooDatabase? = null

        fun getInstance(context: Context): GrooDatabase {
            return instance ?: synchronized(this) {
                instance ?: Room.databaseBuilder(
                    context.applicationContext,
                    GrooDatabase::class.java,
                    DATABASE_NAME,
                )
                    .addMigrations(MIGRATION_1_2)
                    .addCallback(createCallback())
                    .build()
                    .also { instance = it }
            }
        }
    }
}
