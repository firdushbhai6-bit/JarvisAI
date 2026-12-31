package com.jarvis.ai.data.db

import androidx.room.ColumnInfo
import androidx.room.Entity
import androidx.room.Index
import androidx.room.PrimaryKey

/**
 * Chat rows are persona-scoped. `persona` stores a PersonaId name
 * ("JARVIS"/"MAYA") and defaults to JARVIS so v1 rows backfill to JARVIS
 * via the explicit MIGRATION_1_2 (existing data is preserved verbatim).
 * The SQL DEFAULT matches the migration's ALTER TABLE default so Room's
 * post-migration schema validation passes.
 */
@Entity(
    tableName = "chat_messages",
    indices = [Index(value = ["persona", "timestamp"])]
)
data class ChatMessageEntity(
    @PrimaryKey(autoGenerate = true) val id: Long = 0,
    val role: String, // "user", "assistant", "tool"
    val content: String,
    val toolName: String? = null,
    val timestamp: Long = System.currentTimeMillis(),
    @ColumnInfo(defaultValue = "JARVIS") val persona: String = "JARVIS"
)

/**
 * Memories are scoped to JARVIS, MAYA or COMMON (explicitly shared).
 * Persona-private memories are never visible to the other persona;
 * COMMON memories are visible to both and are only created when the
 * user/model explicitly marks a memory as shared.
 */
@Entity(
    tableName = "memory_facts",
    indices = [Index(value = ["scope", "createdAt"])]
)
data class MemoryFactEntity(
    @PrimaryKey(autoGenerate = true) val id: Long = 0,
    val category: String, // "preference", "context", "contact_alias", "general"
    val fact: String,
    val createdAt: Long = System.currentTimeMillis(),
    @ColumnInfo(defaultValue = "JARVIS") val scope: String = "JARVIS"
)

@Entity(tableName = "app_usage")
data class AppUsageEntity(
    @PrimaryKey val packageName: String,
    val appName: String,
    val launchCount: Int = 1,
    val lastUsedAt: Long = System.currentTimeMillis(),
    @ColumnInfo(defaultValue = "JARVIS") val persona: String = "JARVIS"
)

@Entity(tableName = "research_reports")
data class ResearchReportEntity(
    @PrimaryKey(autoGenerate = true) val id: Long = 0,
    val query: String,
    val summary: String,
    val sourcesJson: String,
    val createdAt: Long = System.currentTimeMillis(),
    @ColumnInfo(defaultValue = "JARVIS") val persona: String = "JARVIS"
)
