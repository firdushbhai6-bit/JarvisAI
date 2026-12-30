package com.jarvis.ai.data.db

import androidx.room.Dao
import androidx.room.Insert
import androidx.room.OnConflictStrategy
import androidx.room.Query
import kotlinx.coroutines.flow.Flow

@Dao
interface JarvisDao {
    // Chat History
    @Query("SELECT * FROM chat_messages ORDER BY timestamp ASC LIMIT 200")
    fun observeMessages(): Flow<List<ChatMessageEntity>>

    @Query("SELECT * FROM chat_messages ORDER BY timestamp DESC LIMIT :limit")
    suspend fun getRecentMessages(limit: Int = 20): List<ChatMessageEntity>

    @Insert
    suspend fun insertMessage(message: ChatMessageEntity): Long

    @Query("DELETE FROM chat_messages")
    suspend fun clearMessages()

    // Memory Facts
    @Query("SELECT * FROM memory_facts ORDER BY createdAt DESC")
    fun observeMemories(): Flow<List<MemoryFactEntity>>

    @Query("SELECT * FROM memory_facts WHERE fact LIKE '%' || :query || '%' OR category LIKE '%' || :query || '%' ORDER BY createdAt DESC LIMIT 20")
    suspend fun searchMemories(query: String): List<MemoryFactEntity>

    @Query("SELECT * FROM memory_facts ORDER BY createdAt DESC LIMIT :limit")
    suspend fun getRecentMemories(limit: Int = 15): List<MemoryFactEntity>

    @Insert
    suspend fun insertMemory(memory: MemoryFactEntity): Long

    @Query("DELETE FROM memory_facts WHERE id = :id")
    suspend fun deleteMemory(id: Long)

    @Query("DELETE FROM memory_facts")
    suspend fun clearMemories()

    // App Usage
    @Query("SELECT * FROM app_usage ORDER BY launchCount DESC, lastUsedAt DESC LIMIT 15")
    fun observeTopApps(): Flow<List<AppUsageEntity>>

    @Query("SELECT * FROM app_usage WHERE packageName = :packageName LIMIT 1")
    suspend fun getAppUsage(packageName: String): AppUsageEntity?

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun upsertAppUsage(appUsage: AppUsageEntity)

    // Research Reports
    @Query("SELECT * FROM research_reports ORDER BY createdAt DESC LIMIT 30")
    fun observeResearchReports(): Flow<List<ResearchReportEntity>>

    @Insert
    suspend fun insertResearchReport(report: ResearchReportEntity): Long

    @Query("DELETE FROM research_reports WHERE id = :id")
    suspend fun deleteResearchReport(id: Long)
}
