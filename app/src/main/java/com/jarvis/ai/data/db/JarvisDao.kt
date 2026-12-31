package com.jarvis.ai.data.db

import androidx.room.Dao
import androidx.room.Insert
import androidx.room.OnConflictStrategy
import androidx.room.Query
import kotlinx.coroutines.flow.Flow

@Dao
interface JarvisDao {

    // ---- Chat history (persona-scoped) ----

    /**
     * Newest-first feed. NOTE: this fixes the v1 bug where the HUD feed was
     * `ORDER BY timestamp ASC LIMIT 200`, freezing it on the oldest 200
     * rows forever. Callers reverse() for display order.
     */
    @Query(
        "SELECT * FROM chat_messages WHERE persona = :persona " +
            "ORDER BY timestamp DESC, id DESC LIMIT :limit"
    )
    suspend fun getRecentMessages(persona: String, limit: Int): List<ChatMessageEntity>

    @Query("SELECT * FROM chat_messages WHERE persona = :persona ORDER BY timestamp DESC, id DESC")
    fun observeMessages(persona: String): Flow<List<ChatMessageEntity>>

    /** All rows newest-first (used only by the explicit "clear all" action). */
    @Query("SELECT * FROM chat_messages ORDER BY timestamp DESC, id DESC")
    fun observeAllMessages(): Flow<List<ChatMessageEntity>>

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun insertMessage(message: ChatMessageEntity): Long

    @Query("DELETE FROM chat_messages WHERE persona = :persona")
    suspend fun clearMessages(persona: String)

    @Query("DELETE FROM chat_messages")
    suspend fun clearAllMessages()

    // ---- Memories (persona scope + explicit COMMON) ----

    /** Memories visible to a persona: its own scope plus explicitly shared COMMON. */
    @Query(
        "SELECT * FROM memory_facts WHERE scope = :scope OR scope = 'COMMON' " +
            "ORDER BY createdAt DESC LIMIT :limit"
    )
    suspend fun getMemoriesForScope(scope: String, limit: Int): List<MemoryFactEntity>

    @Query(
        "SELECT * FROM memory_facts WHERE (scope = :scope OR scope = 'COMMON') " +
            "AND (fact LIKE '%' || :query || '%' OR category LIKE '%' || :query || '%') " +
            "ORDER BY createdAt DESC LIMIT 20"
    )
    suspend fun searchMemoriesForScope(scope: String, query: String): List<MemoryFactEntity>

    /** Exact-scope flow (Memory screen lists each namespace separately). */
    @Query("SELECT * FROM memory_facts WHERE scope = :scope ORDER BY createdAt DESC")
    fun observeMemories(scope: String): Flow<List<MemoryFactEntity>>

    @Query("SELECT * FROM memory_facts WHERE scope = 'COMMON' ORDER BY createdAt DESC")
    fun observeCommonMemories(): Flow<List<MemoryFactEntity>>

    /** Exact-scope lookup (duplicate detection stays inside one namespace). */
    @Query("SELECT * FROM memory_facts WHERE scope = :scope AND fact = :fact LIMIT 1")
    suspend fun findMemory(scope: String, fact: String): MemoryFactEntity?

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun insertMemory(memory: MemoryFactEntity): Long

    @Query("DELETE FROM memory_facts WHERE id = :id")
    suspend fun deleteMemoryById(id: Long)

    @Query("DELETE FROM memory_facts WHERE scope = :scope")
    suspend fun clearMemories(scope: String)

    // ---- App usage (persona-associated; PK remains packageName) ----

    @Query(
        "SELECT * FROM app_usage WHERE persona = :persona " +
            "ORDER BY launchCount DESC, lastUsedAt DESC LIMIT 15"
    )
    fun observeTopApps(persona: String): Flow<List<AppUsageEntity>>

    @Query("SELECT * FROM app_usage WHERE packageName = :packageName LIMIT 1")
    suspend fun getAppUsage(packageName: String): AppUsageEntity?

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun upsertAppUsage(appUsage: AppUsageEntity)

    // ---- Research reports (persona-associated) ----

    @Query(
        "SELECT * FROM research_reports WHERE persona = :persona " +
            "ORDER BY createdAt DESC LIMIT 30"
    )
    fun observeResearchReports(persona: String): Flow<List<ResearchReportEntity>>

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun insertResearchReport(report: ResearchReportEntity): Long

    @Query("DELETE FROM research_reports WHERE id = :id")
    suspend fun deleteResearchReport(id: Long)
}
