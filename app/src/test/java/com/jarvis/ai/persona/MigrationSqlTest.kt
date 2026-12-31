package com.jarvis.ai.persona

import androidx.sqlite.db.SupportSQLiteDatabase
import com.jarvis.ai.data.db.JarvisDatabase
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import java.lang.reflect.InvocationHandler
import java.lang.reflect.Method
import java.lang.reflect.Proxy

/**
 * Verifies MIGRATION_1_2 issues exactly the expected non-destructive SQL:
 * persona/scope columns added with a JARVIS default (backfilling existing
 * rows to JARVIS) plus indexes — no DROP/DELETE anywhere.
 *
 * A recording fake SupportSQLiteDatabase is used because unit tests run on
 * the JVM without Android/SQLite. Full on-device migration behaviour should
 * additionally be covered by an instrumented MigrationTestHelper test once
 * the exported v1/v2 schema JSON assets are committed (see README).
 */
class MigrationSqlTest {

    private class RecordingHandler : InvocationHandler {
        val sql = mutableListOf<String>()

        override fun invoke(proxy: Any, method: Method, args: Array<out Any?>?): Any? {
            if (method.name == "execSQL" && args != null && args.isNotEmpty()) {
                sql.add(args[0].toString())
            }
            return when (method.returnType) {
                java.lang.Boolean.TYPE -> false
                java.lang.Integer.TYPE -> 0
                java.lang.Long.TYPE -> 0L
                java.lang.Double.TYPE -> 0.0
                java.lang.Float.TYPE -> 0f
                java.lang.Short.TYPE -> 0.toShort()
                java.lang.Byte.TYPE -> 0.toByte()
                else -> null
            }
        }
    }

    private fun recordingDb(): Pair<SupportSQLiteDatabase, RecordingHandler> {
        val handler = RecordingHandler()
        val db = Proxy.newProxyInstance(
            SupportSQLiteDatabase::class.java.classLoader,
            arrayOf(SupportSQLiteDatabase::class.java),
            handler
        ) as SupportSQLiteDatabase
        return db to handler
    }

    @Test
    fun `migration is version 1 to 2`() {
        assertEquals(1, JarvisDatabase.MIGRATION_1_2.startVersion)
        assertEquals(2, JarvisDatabase.MIGRATION_1_2.endVersion)
    }

    @Test
    fun `migration adds persona and scope columns with jarvis default`() {
        val (db, recorder) = recordingDb()
        JarvisDatabase.MIGRATION_1_2.migrate(db)

        assertEquals(6, recorder.sql.size)
        val joined = recorder.sql.joinToString("\n")
        assertTrue(joined.contains("ALTER TABLE chat_messages ADD COLUMN persona TEXT NOT NULL DEFAULT 'JARVIS'"))
        assertTrue(joined.contains("ALTER TABLE memory_facts ADD COLUMN scope TEXT NOT NULL DEFAULT 'JARVIS'"))
        assertTrue(joined.contains("ALTER TABLE app_usage ADD COLUMN persona TEXT NOT NULL DEFAULT 'JARVIS'"))
        assertTrue(joined.contains("ALTER TABLE research_reports ADD COLUMN persona TEXT NOT NULL DEFAULT 'JARVIS'"))
        assertTrue(joined.contains("index_chat_messages_persona_timestamp"))
        assertTrue(joined.contains("index_memory_facts_scope_createdAt"))
    }

    @Test
    fun `migration never drops or deletes data`() {
        val (db, recorder) = recordingDb()
        JarvisDatabase.MIGRATION_1_2.migrate(db)
        recorder.sql.forEach { stmt ->
            val upper = stmt.uppercase()
            assertTrue("destructive SQL in migration: $stmt", !upper.contains("DROP"))
            assertTrue("destructive SQL in migration: $stmt", !upper.contains("DELETE"))
            assertTrue("destructive SQL in migration: $stmt", !upper.contains("TRUNCATE"))
        }
    }
}
