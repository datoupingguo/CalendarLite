package com.example.calendarlite.alarm

import androidx.room.Dao
import androidx.room.Entity
import androidx.room.Insert
import androidx.room.OnConflictStrategy
import androidx.room.PrimaryKey
import androidx.room.Query

/**
 * 已注册闹钟的台账表。
 *
 * AlarmManager 没有"按事件批量取消"的 API,取消一个 PendingIntent 必须用当初注册时
 * 完全相同的 requestCode 重新构造一个"一样"的 PendingIntent 再调用 cancel。
 * 所以每次调度闹钟都要把 requestCode 记下来,重排/删除事件时先查这张表拿到所有
 * requestCode 逐个取消,再清空这张表里对应的记录。
 */
@Entity(tableName = "scheduled_alarms")
data class ScheduledAlarmEntity(
    @PrimaryKey val requestCode: Int,
    val eventId: String,
    val reminderId: String,
    val occurrenceEpochMinute: Long,
    val isAlarmReminder: Boolean
)

@Dao
interface ScheduledAlarmDao {
    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun insert(entry: ScheduledAlarmEntity)

    @Query("SELECT * FROM scheduled_alarms WHERE eventId = :eventId")
    suspend fun getForEvent(eventId: String): List<ScheduledAlarmEntity>

    @Query("DELETE FROM scheduled_alarms WHERE eventId = :eventId")
    suspend fun deleteForEvent(eventId: String)

    @Query("SELECT * FROM scheduled_alarms")
    suspend fun getAll(): List<ScheduledAlarmEntity>
}
