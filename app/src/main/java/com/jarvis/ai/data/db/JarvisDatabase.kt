package com.jarvis.ai.data.db

import android.content.Context
import androidx.room.Database
import androidx.room.Room
import androidx.room.RoomDatabase
import androidx.room.migration.Migration
import androidx.sqlite.db.SupportSQLiteDatabase

/**
 * JARVIS + MAYA database, schema v2.
 *
 * v1 -> v2 (explicit, non-destructive MIGRATION_1_2):
 *  - chat_messages.persona  TEXT NOT NULL DEFAULT 'JARVIS'  (existing rows backfill to JARVIS)
 *  - memory_facts.scope     TEXT NOT NULL DEFAULT 'JARVIS'  (existing rows backfill to JARVIS)
 *  - app_usage.persona / research_reports.persona likewise
 *  - indexes on (persona, timestamp) / (scope, createdAt)
 * No rows are deleted or altered in content by the migration.
 *
 * Downgrade: Room's default behaviour throws on a downgrade with no
 * migration path, which would crash rather than silently erase data.
 * We intentionally do NOT register fallbackToDestructiveMigrationOnDowngrade:
 * before downgrading, export/backup the database file first (see README).
 */
@Database(
    entities = [
        ChatMessageEntity::class,
        MemoryFactEntity::class,
        AppUsageEntity::class,
        ResearchReportEntity::class
    ],
    version = 2,
    exportSchema = true
)
abstract class JarvisDatabase : RoomDatabase() {
    abstract fun jarvisDao(): JarvisDao

    companion object {
        @Volatile
        private var INSTANCE: JarvisDatabase? = null

        /**
         * v1 -> v2: persona scoping for JARVIS + MAYA.
         * Existing rows default to JARVIS; MAYA starts with an empty,
         * independent history/memory namespace.
         */
        val MIGRATION_1_2: Migration = object : Migration(1, 2) {
            override fun migrate(db: SupportSQLiteDatabase) {
                db.execSQL(
                    "ALTER TABLE chat_messages ADD COLUMN persona TEXT NOT NULL DEFAULT 'JARVIS'"
                )
                db.execSQL(
                    "CREATE INDEX IF NOT EXISTS index_chat_messages_persona_timestamp " +
                        "ON chat_messages (persona, timestamp)"
                )
                db.execSQL(
                    "ALTER TABLE memory_facts ADD COLUMN scope TEXT NOT NULL DEFAULT 'JARVIS'"
                )
                db.execSQL(
                    "CREATE INDEX IF NOT EXISTS index_memory_facts_scope_createdAt " +
                        "ON memory_facts (scope, createdAt)"
                )
                db.execSQL(
                    "ALTER TABLE app_usage ADD COLUMN persona TEXT NOT NULL DEFAULT 'JARVIS'"
                )
                db.execSQL(
                    "ALTER TABLE research_reports ADD COLUMN persona TEXT NOT NULL DEFAULT 'JARVIS'"
                )
            }
        }

        fun getInstance(context: Context): JarvisDatabase {
            return INSTANCE ?: synchronized(this) {
                val instance = Room.databaseBuilder(
                    context.applicationContext,
                    JarvisDatabase::class.java,
                    "jarvis_ai_db"
                )
                    .addMigrations(MIGRATION_1_2)
                    // NOTE: no destructive fallback on upgrade. A downgrade
                    // without a migration path fails loudly instead of
                    // erasing the user's chat history/memories. Back up
                    // "jarvis_ai_db" before downgrading app versions.
                    .build()
                INSTANCE = instance
                instance
            }
        }
    }
}
