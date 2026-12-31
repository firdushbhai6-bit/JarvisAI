package com.jarvis.ai

import androidx.room.testing.MigrationTestHelper
import androidx.sqlite.db.SupportSQLiteDatabase
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import com.jarvis.ai.data.db.JarvisDatabase
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith

/**
 * On-device v1 -> v2 migration verification (requires an emulator/device;
 * CI only compiles this via assembleDebugAndroidTest).
 *
 * Seeds v1-shaped data, applies MIGRATION_1_2 via MigrationTestHelper, then
 * asserts every legacy record survives, persona/scope backfill to JARVIS,
 * and persona isolation of post-migration rows. Assets: schemas/.../1.json
 * (hand-written from the v1 entities) and 2.json (Room-exported).
 */
@RunWith(AndroidJUnit4::class)
class MigrationTest {

    @get:Rule
    val helper = MigrationTestHelper(
        InstrumentationRegistry.getInstrumentation(),
        JarvisDatabase::class.java
    )

    private fun queryStrings(db: SupportSQLiteDatabase, sql: String): List<String> {
        val out = mutableListOf<String>()
        db.query(sql).use { cursor ->
            while (cursor.moveToNext()) {
                out.add(cursor.getString(0))
            }
        }
        return out
    }

    @Test
    fun migrate1To2_preservesAllRecordsAndBackfillsJarvis() {
        val db = helper.createDatabase(TEST_DB, 1)
        db.execSQL("INSERT INTO chat_messages (role, content, toolName, timestamp) VALUES ('user','hello jarvis',NULL,1000)")
        db.execSQL("INSERT INTO chat_messages (role, content, toolName, timestamp) VALUES ('assistant','yes sir',NULL,1001)")
        db.execSQL("INSERT INTO memory_facts (category, fact, createdAt) VALUES ('preference','likes dark mode',2000)")
        db.execSQL("INSERT INTO app_usage (packageName, appName, launchCount, lastUsedAt) VALUES ('com.example','Example',3,3000)")
        db.execSQL("INSERT INTO research_reports (query, summary, sourcesJson, createdAt) VALUES ('weather','sunny','[]',4000)")
        db.close()

        val migrated = helper.runMigrationsAndValidate(
            TEST_DB, 2, true, JarvisDatabase.MIGRATION_1_2
        )

        // Content preserved verbatim
        assertEquals(
            listOf("hello jarvis", "yes sir"),
            queryStrings(migrated, "SELECT content FROM chat_messages ORDER BY id")
        )
        assertEquals(
            listOf("likes dark mode"),
            queryStrings(migrated, "SELECT fact FROM memory_facts ORDER BY id")
        )
        // Backfill to JARVIS
        assertTrue(
            queryStrings(migrated, "SELECT DISTINCT persona FROM chat_messages") == listOf("JARVIS")
        )
        assertTrue(
            queryStrings(migrated, "SELECT DISTINCT scope FROM memory_facts") == listOf("JARVIS")
        )
        assertTrue(
            queryStrings(migrated, "SELECT DISTINCT persona FROM app_usage") == listOf("JARVIS")
        )
        assertTrue(
            queryStrings(migrated, "SELECT DISTINCT persona FROM research_reports") == listOf("JARVIS")
        )
    }

    @Test
    fun migrate1To2_personaIsolationAfterMigration() {
        val db = helper.createDatabase(TEST_DB, 1)
        db.execSQL("INSERT INTO memory_facts (category, fact, createdAt) VALUES ('preference','jarvis private fact',2000)")
        db.close()

        val migrated = helper.runMigrationsAndValidate(
            TEST_DB, 2, true, JarvisDatabase.MIGRATION_1_2
        )

        migrated.execSQL(
            "INSERT INTO memory_facts (category, fact, createdAt, scope) VALUES ('preference','maya private fact',2001,'MAYA')"
        )
        migrated.execSQL(
            "INSERT INTO memory_facts (category, fact, createdAt, scope) VALUES ('context','shared fact',2002,'COMMON')"
        )

        val jarvisVisible = queryStrings(
            migrated,
            "SELECT fact FROM memory_facts WHERE scope='JARVIS' OR scope='COMMON' ORDER BY createdAt"
        ).toSet()
        assertEquals(setOf("jarvis private fact", "shared fact"), jarvisVisible)

        val mayaVisible = queryStrings(
            migrated,
            "SELECT fact FROM memory_facts WHERE scope='MAYA' OR scope='COMMON' ORDER BY createdAt"
        ).toSet()
        assertEquals(setOf("maya private fact", "shared fact"), mayaVisible)
    }

    companion object {
        private const val TEST_DB = "migration-test"
    }
}
