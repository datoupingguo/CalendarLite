package com.example.calendarlite.sync

import androidx.room.Dao
import androidx.room.Entity
import androidx.room.Insert
import androidx.room.OnConflictStrategy
import androidx.room.PrimaryKey
import androidx.room.Query

/**
 * 含 RECURRENCE-ID 覆盖实例、或 RRULE 里有我们解析不了的组合的服务器事件,
 * 原始 ICS 原文存在这里,供"只读展示"界面读取(同行审查 A6 修复)。
 *
 * 之前的版本只在 SyncConflictLogEntity 里记一条"已跳过"的提示,原文完全没有持久化,
 * 用户在 App 里永远看不到这条事件长什么样——这张表就是补上的"看得到"的那一步。
 * 用 uid 做主键(REPLACE 策略),同一个 uid 反复同步到同样的原因不会无限增长出很多行,
 * 只会更新这一条的内容和时间。
 */
@Entity(tableName = "raw_preserved_events")
data class RawPreservedEventEntity(
    @PrimaryKey val uid: String,
    val href: String,
    val rawIcsText: String,
    val reason: String,
    val updatedAt: java.time.LocalDateTime = java.time.LocalDateTime.now()
)

@Dao
interface RawPreservedEventDao {
    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun upsert(entry: RawPreservedEventEntity)

    @Query("SELECT * FROM raw_preserved_events ORDER BY updatedAt DESC")
    suspend fun getAll(): List<RawPreservedEventEntity>

    @Query("DELETE FROM raw_preserved_events WHERE uid = :uid")
    suspend fun delete(uid: String)
}
