package com.jarvis.ai.persona

import androidx.sqlite.db.SupportSQLiteDatabase
import com.jarvis.ai.data.db.JarvisDatabase
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import java.lang.reflect.InvocationHandler
import java.lang.reflect.Method
import java.lang.reflect.Proxy
import java.sql.Connection
import java.sql.DriverManager

/**
 * Executes the REAL MIGRATION_1_2 SQL against a REAL SQLite database (via
 * sqlite-jdbc on the JVM) seeded with v1-shaped tables and rows, then
 * verifies:
 *  - every pre-existing chat/memory/usage/research record survives verbatim,
 *  - persona/scope backfill to JARVIS for all legacy rows,
 *  - indexes are created,
 *  - persona isolation: DAO-mirror queries return only the owning persona's
 *    rows, plus explicitly COMMON memories — never the other persona's
 *    private rows.
 *
 * This complements MigrationSqlTest (statement shape) and the instrumented
 * MigrationTestHelper test (on-device, androidTest).
 */
class MigrationJdbcTest {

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
                else -> null
            }
        }
    }

    private fun migrationSql(): List<String> {
        val handler = RecordingHandler()
        val db = Proxy.newProxyInstance(
            SupportSQLiteDatabase::class.java.classLoader,
            arrayOf(SupportSQLiteDatabase::class.java),
            handler
        ) as SupportSQLiteDatabase
        JarvisDatabase.MIGRATION_1_2.migrate(db)
        return handler.sql
    }

    private fun createV1Schema(conn: Connection) {
        conn.createStatement().use { st ->
            st.execute(
                "CREATE TABLE chat_messages (id INTEGER PRIMARY KEY AUTOINCREMENT, " +
                    "role TEXT NOT NULL, content TEXT NOT NULL, toolName TEXT, timestamp INTEGER NOT NULL)"
            )
            st.execute(
                "CREATE TABLE memory_facts (id INTEGER PRIMARY KEY AUTOINCREMENT, " +
                    "category TEXT NOT NULL, fact TEXT NOT NULL, createdAt INTEGER NOT NULL)"
            )
            st.execute(
                "CREATE TABLE app_usage (packageName TEXT NOT NULL PRIMARY KEY, appName TEXT NOT NULL, " +
                    "launchCount INTEGER NOT NULL, lastUsedAt INTEGER NOT NULL)"
            )
            st.execute(
                "CREATE TABLE research_reports (id INTEGER PRIMARY KEY AUTOINCREMENT, query TEXT NOT NULL, " +
                    "summary TEXT NOT NULL, sourcesJson TEXT NOT NULL, createdAt INTEGER NOT NULL)"
            )
            st.execute(
                "INSERT INTO chat_messages (role, content, toolName, timestamp) VALUES " +
                    "('user','hello jarvis',NULL,1000),('assistant','yes sir',NULL,1001),('tool','Opened YouTube','open_app',1002)"
            )
            st.execute(
                "INSERT INTO memory_facts (category, fact, createdAt) VALUES " +
                    "('preference','likes dark mode',2000),('contact_alias','papa means father',2001)"
            )
            st.execute(
                "INSERT INTO app_usage (packageName, appName, launchCount, lastUsedAt) VALUES ('com.google.android.youtube','YouTube',7,3000)"
            )
            st.execute(
                "INSERT INTO research_reports (query, summary, sourcesJson, createdAt) VALUES ('weather','sunny','[]',4000)"
            )
        }
    }

    private fun queryStrings(conn: Connection, sql: String): List<String> {
        val out = mutableListOf<String>()
        conn.createStatement().use { st ->
            st.executeQuery(sql).use { rs ->
                while (rs.next()) out.add(rs.getString(1))
            }
        }
        return out
    }

    @Test
    fun `migration preserves every v1 record and backfills JARVIS`() {
        Class.forName("org.sqlite.JDBC")
        DriverManager.getConnection("jdbc:sqlite::memory:").use { conn ->
            createV1Schema(conn)
            conn.createStatement().use { st ->
                migrationSql().forEach { st.execute(it) }
            }

            // Counts preserved
            assertEquals(
                listOf("chat_messages:3", "memory_facts:2", "app_usage:1", "research_reports:1"),
                listOf(
                    "chat_messages:${queryStrings(conn, "SELECT COUNT(*) FROM chat_messages")[0]}",
                    "memory_facts:${queryStrings(conn, "SELECT COUNT(*) FROM memory_facts")[0]}",
                    "app_usage:${queryStrings(conn, "SELECT COUNT(*) FROM app_usage")[0]}",
                    "research_reports:${queryStrings(conn, "SELECT COUNT(*) FROM research_reports")[0]}"
                )
            )

            // Content preserved verbatim
            assertEquals(
                listOf("hello jarvis", "yes sir", "Opened YouTube"),
                queryStrings(conn, "SELECT content FROM chat_messages ORDER BY id")
            )
            assertEquals(
                listOf("likes dark mode", "papa means father"),
                queryStrings(conn, "SELECT fact FROM memory_facts ORDER BY id")
            )

            // Backfill: every legacy row is JARVIS-scoped
            assertTrue(queryStrings(conn, "SELECT DISTINCT persona FROM chat_messages") == listOf("JARVIS"))
            assertTrue(queryStrings(conn, "SELECT DISTINCT scope FROM memory_facts") == listOf("JARVIS"))
            assertTrue(queryStrings(conn, "SELECT DISTINCT persona FROM app_usage") == listOf("JARVIS"))
            assertTrue(queryStrings(conn, "SELECT DISTINCT persona FROM research_reports") == listOf("JARVIS"))

            // Indexes created
            val indexes = queryStrings(
                conn,
                "SELECT name FROM sqlite_master WHERE type='index' AND name LIKE 'index_%'"
            )
            assertTrue(indexes.contains("index_chat_messages_persona_timestamp"))
            assertTrue(indexes.contains("index_memory_facts_scope_createdAt"))
        }
    }

    @Test
    fun `persona isolation holds after migration`() {
        Class.forName("org.sqlite.JDBC")
        DriverManager.getConnection("jdbc:sqlite::memory:").use { conn ->
            createV1Schema(conn)
            conn.createStatement().use { st ->
                migrationSql().forEach { st.execute(it) }
                // New MAYA-private + COMMON rows (post-migration writes)
                st.execute("INSERT INTO chat_messages (role, content, timestamp, persona) VALUES ('user','maya private chat',5000,'MAYA')")
                st.execute("INSERT INTO memory_facts (category, fact, createdAt, scope) VALUES ('preference','maya likes chai',5001,'MAYA')")
                st.execute("INSERT INTO memory_facts (category, fact, createdAt, scope) VALUES ('context','shared home city',5002,'COMMON')")
            }

            // DAO-mirror queries (same WHERE shapes as JarvisDao)
            val jarvisChats = queryStrings(
                conn,
                "SELECT content FROM chat_messages WHERE persona='JARVIS' ORDER BY timestamp DESC, id DESC"
            )
            assertEquals(listOf("Opened YouTube", "yes sir", "hello jarvis"), jarvisChats)

            val mayaChats = queryStrings(
                conn,
                "SELECT content FROM chat_messages WHERE persona='MAYA' ORDER BY timestamp DESC, id DESC"
            )
            assertEquals(listOf("maya private chat"), mayaChats)

            // JARVIS visible memories: own + COMMON, never MAYA-private
            val jarvisMemories = queryStrings(
                conn,
                "SELECT fact FROM memory_facts WHERE scope='JARVIS' OR scope='COMMON' ORDER BY createdAt DESC"
            ).toSet()
            assertEquals(setOf("likes dark mode", "papa means father", "shared home city"), jarvisMemories)

            // MAYA visible memories: own + COMMON, never JARVIS-private
            val mayaMemories = queryStrings(
                conn,
                "SELECT fact FROM memory_facts WHERE scope='MAYA' OR scope='COMMON' ORDER BY createdAt DESC"
            ).toSet()
            assertEquals(setOf("maya likes chai", "shared home city"), mayaMemories)
        }
    }
}
