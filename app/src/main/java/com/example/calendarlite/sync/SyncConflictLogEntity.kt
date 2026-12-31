package com.example.calendarlite.sync

import androidx.room.Dao
import androidx.room.Entity
import androidx.room.Insert
import androidx.room.OnConflictStrategy
import androidx.room.PrimaryKey
import androidx.room.Query
import java.time.LocalDateTime

/**
 * 同步冲突的持久化记录。[SyncWorker] 跑在后台,没有界面盯着,冲突如果只存在内存里
 * 跑完就丢了,用户永远看不到"哪条日程同步失败了"——所以必须落库,
 * 配合 [com.example.calendarlite.ui.settings.SyncConflictActivity] 展示给用户,
 * 这是需求文档"冲突有可见提示与处理入口"这条硬性要求的落地方式。
 *
 * 同行审查 A6 修复:id 原来是随机 UUID,每次同步遇到同一条事件的同一种冲突都会
 * 插入新的一行,冲突日志会无限增长。改成按 eventId+message 算确定性 id,
 * 同样的冲突再次发生时走 REPLACE 更新这一行的时间戳,而不是一直新增。
 */
@Entity(tableName = "sync_conflict_logs")
data class SyncConflictLogEntity(
    @PrimaryKey val id: String,
    val eventId: String,
    val message: String,
    val occurredAt: LocalDateTime = LocalDateTime.now(),
    /** 用户看过/处理过之后标记,避免同一条冲突一直反复提醒。 */
    val acknowledged: Boolean = false
) {
    companion object {
        /** 用确定性 id 替代随机 UUID,保证同一条冲突重复发生时是"更新"而不是"新增"。 */
        fun create(eventId: String, message: String): SyncConflictLogEntity {
            val id = java.security.MessageDigest.getInstance("MD5")
                .digest("$eventId::$message".toByteArray())
                .joinToString("") { "%02x".format(it) }
            return SyncConflictLogEntity(id = id, eventId = eventId, message = message)
        }
    }
}

@Dao
interface SyncConflictLogDao {
    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun insert(log: SyncConflictLogEntity)

    /** 按确定性 id 查一条已有记录,写入前用来判断"这条冲突是不是已经被用户确认过了"。 */
    @Query("SELECT * FROM sync_conflict_logs WHERE id = :id LIMIT 1")
    suspend fun getById(id: String): SyncConflictLogEntity?

    @Query("SELECT * FROM sync_conflict_logs WHERE acknowledged = 0 ORDER BY occurredAt DESC")
    suspend fun getUnacknowledged(): List<SyncConflictLogEntity>

    @Query("SELECT * FROM sync_conflict_logs ORDER BY occurredAt DESC")
    suspend fun getAll(): List<SyncConflictLogEntity>

    @Query("UPDATE sync_conflict_logs SET acknowledged = 1 WHERE id = :id")
    suspend fun acknowledge(id: String)

    @Query("DELETE FROM sync_conflict_logs WHERE acknowledged = 1")
    suspend fun clearAcknowledged()
}
