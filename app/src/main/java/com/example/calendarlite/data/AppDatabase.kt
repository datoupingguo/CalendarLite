package com.example.calendarlite.data

import android.content.Context
import androidx.room.Database
import androidx.room.Room
import androidx.room.RoomDatabase
import androidx.room.TypeConverters
import com.example.calendarlite.alarm.ScheduledAlarmDao
import com.example.calendarlite.alarm.ScheduledAlarmEntity
import com.example.calendarlite.sync.SyncConflictLogDao
import com.example.calendarlite.sync.SyncConflictLogEntity
import com.example.calendarlite.sync.RawPreservedEventDao
import com.example.calendarlite.sync.RawPreservedEventEntity

@Database(
    entities = [
        EventEntity::class,
        RecurrenceExceptionEntity::class,
        ReminderEntity::class,
        CalendarAccountEntity::class,
        SyncTombstoneEntity::class,
        ScheduledAlarmEntity::class,
        SyncConflictLogEntity::class,
        RawPreservedEventEntity::class
    ],
    version = 3, // 真机测试报告修复:EventEntity.calendarAccountId 从 NOT NULL 改成可空
                 // (允许纯本地使用、不强制先配账户),这也是表结构变化,必须继续升版本号,
                 // 仍然走 fallbackToDestructiveMigration(),这是已知未解决的缺口,见 README。
                 // (第二轮复审修复留下的说明:表结构在 version=1 发布之后又加了字段/新表,必须升版本号,
                 // 否则已经装过旧版 APK 的设备覆盖安装会因为 schema identity hash 不匹配直接崩溃。)
    exportSchema = true
)
@TypeConverters(Converters::class)
abstract class AppDatabase : RoomDatabase() {
    abstract fun eventDao(): EventDao
    abstract fun calendarAccountDao(): CalendarAccountDao
    abstract fun scheduledAlarmDao(): ScheduledAlarmDao
    abstract fun syncConflictLogDao(): SyncConflictLogDao
    abstract fun rawPreservedEventDao(): RawPreservedEventDao

    companion object {
        @Volatile
        private var INSTANCE: AppDatabase? = null

        fun getInstance(context: Context): AppDatabase {
            return INSTANCE ?: synchronized(this) {
                INSTANCE ?: Room.databaseBuilder(
                    context.applicationContext,
                    AppDatabase::class.java,
                    "calendarlite.db"
                )
                    // 【已知缺口,如实说明】项目目前没有写真正的 Migration(1->2)。
                    // fallbackToDestructiveMigration 意味着:任何装过第一批早期版本的设备,
                    // 升级到这个版本会导致本地数据库被整个重建、原有日程/账户配置全部清空。
                    // 这是"升级崩溃"和"升级丢数据"之间两害相权取其轻的临时方案——
                    // 正式发布前必须换成写好字段级 Migration,而不是停留在这个状态。
                    .fallbackToDestructiveMigration()
                    .build()
                    .also { INSTANCE = it }
            }
        }
    }
}
