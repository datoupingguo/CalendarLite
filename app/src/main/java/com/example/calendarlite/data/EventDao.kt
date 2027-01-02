package com.example.calendarlite.data

import androidx.room.Dao
import androidx.room.Delete
import androidx.room.Insert
import androidx.room.OnConflictStrategy
import androidx.room.Query
import androidx.room.Transaction
import androidx.room.Update
import kotlinx.coroutines.flow.Flow
import java.time.LocalDate

@Dao
interface EventDao {

    // ---- 基本 CRUD ----

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun insertEvent(event: EventEntity)

    @Update
    suspend fun updateEvent(event: EventEntity)

    /**
     * 第二轮复审 P1-5 修复:编辑已有事件时必须用这个,不能用 insertEvent(REPLACE)。
     * SQLite 的 `INSERT OR REPLACE` 遇到主键冲突时是"先删除旧行、再插入新行",
     * 而 RecurrenceExceptionEntity/ReminderEntity 对 events 表都是 `onDelete=CASCADE`——
     * 那一下"删除旧行"会把这条事件的全部 EXDATE 和提醒都级联删掉,虽然提醒后面
     * 会被 replaceReminders 补回来,但 EXDATE 从来没人补,等于编辑一次已有的重复事件
     * 就会把它的全部例外日期清空。`@Update` 生成的是 SQL UPDATE 语句,不会删除行,
     * 不会触发级联删除,EXDATE 不受影响。
     */
    @Update
    suspend fun updateEventKeepingRelations(event: EventEntity)

    /** 软删除:只打标记,不物理删除。真正的物理删除见 [hardDeleteEvent],由同步流程在推送成功后调用。 */
    @Query("UPDATE events SET isDeleted = 1, deletedAt = :deletedAt WHERE id = :eventId")
    suspend fun softDeleteEvent(eventId: String, deletedAt: java.time.LocalDateTime = java.time.LocalDateTime.now())

    @Query("DELETE FROM events WHERE id = :eventId")
    suspend fun hardDeleteEvent(eventId: String)

    @Query("SELECT * FROM events WHERE id = :eventId")
    suspend fun getEventById(eventId: String): EventEntity?

    /** 未被软删除的事件,按日历视图常用的时间范围查询(具体重复展开在仓库层做,见 EventRepository)。 */
    @Query(
        """
        SELECT * FROM events
        WHERE isDeleted = 0
        AND startDateTime <= :rangeEndExclusive
        AND (recurrenceType != 'NONE' OR endDateTime >= :rangeStartInclusive)
        """
    )
    fun observeEventsOverlapping(
        rangeStartInclusive: java.time.LocalDateTime,
        rangeEndExclusive: java.time.LocalDateTime
    ): Flow<List<EventEntity>>

    /** 只读导入来源的事件,用于校验"导入隔离"——这些永远不应该出现在待推送队列里。 */
    @Query("SELECT * FROM events WHERE source = 'IMPORTED_READONLY' AND isDeleted = 0")
    suspend fun getImportedReadonlyEvents(): List<EventEntity>

    /** 待推送到 Radicale 的事件:本机新建、尚未同步过,或已同步但本地有修改。 */
    @Query(
        """
        SELECT * FROM events
        WHERE source != 'IMPORTED_READONLY'
        AND isDeleted = 0
        """
    )
    suspend fun getSyncableEvents(): List<EventEntity>

    /**
     * 真正要推送的事件:只挑 localDirty=1 的(同行审查 A2 修复)——
     * 之前的版本把全部 getSyncableEvents() 都拿去推送,导致刚从服务器拉下来、
     * 用户一个字都没改过的事件也被重新导出、覆盖式 PUT 回服务器,
     * 不但没必要,还会把服务器原文里我们解析不到的字段冲掉。
     */
    @Query(
        """
        SELECT * FROM events
        WHERE source != 'IMPORTED_READONLY'
        AND isDeleted = 0
        AND localDirty = 1
        """
    )
    suspend fun getDirtySyncableEvents(): List<EventEntity>

    /** 按 syncHref 精确查一条事件,同步模块用来判断"这个 href 本地是不是已经有对应记录"。 */
    @Query("SELECT * FROM events WHERE syncHref = :href LIMIT 1")
    suspend fun getEventByHref(href: String): EventEntity?

    /** 按 UID 精确查一条事件(第六轮复审修复:一个资源里可能有多个 UID 的 VEVENT,需要逐个匹配本地记录)。 */
    @Query("SELECT * FROM events WHERE uid = :uid LIMIT 1")
    suspend fun getEventByUid(uid: String): EventEntity?



    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun insertExceptionDate(exception: RecurrenceExceptionEntity)

    @Query("SELECT exceptionDate FROM recurrence_exceptions WHERE eventId = :eventId")
    suspend fun getExceptionDates(eventId: String): List<LocalDate>

    @Query("DELETE FROM recurrence_exceptions WHERE eventId = :eventId AND exceptionDate = :date")
    suspend fun removeExceptionDate(eventId: String, date: LocalDate)

    /** 整体覆盖一个事件的 EXDATE 列表(先清空再插入),拉取服务器数据时要用这个,
     *  不能只增不删,否则本地已经失效的旧例外日期永远清不掉(A1 修复)。 */
    @Transaction
    suspend fun replaceExceptionDates(eventId: String, dates: List<LocalDate>) {
        clearExceptionDates(eventId)
        dates.forEach { insertExceptionDate(RecurrenceExceptionEntity(eventId, it)) }
    }

    @Query("DELETE FROM recurrence_exceptions WHERE eventId = :eventId")
    suspend fun clearExceptionDates(eventId: String)

    // ---- 提醒 ----

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun insertReminder(reminder: ReminderEntity)

    @Query("SELECT * FROM reminders WHERE eventId = :eventId")
    suspend fun getRemindersForEvent(eventId: String): List<ReminderEntity>

    @Query("DELETE FROM reminders WHERE eventId = :eventId")
    suspend fun clearRemindersForEvent(eventId: String)

    /** 新建/编辑日程时,整体替换一个事件的全部提醒(先清空再插入,保持和界面上的勾选列表一致)。 */
    @Transaction
    suspend fun replaceReminders(eventId: String, reminders: List<ReminderEntity>) {
        clearRemindersForEvent(eventId)
        reminders.forEach { insertReminder(it) }
    }

    // ---- 同步墓碑 ----

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun insertTombstone(tombstone: SyncTombstoneEntity)

    @Query("SELECT * FROM sync_tombstones")
    suspend fun getAllTombstones(): List<SyncTombstoneEntity>

    @Delete
    suspend fun deleteTombstone(tombstone: SyncTombstoneEntity)

    /**
     * 软删除 + 写墓碑记录,放在一个事务里,保证"标记删除"和"记下同步用的etag"原子发生。
     * 调用方(Repository)在用户点删除时调这个,而不是分别调 softDeleteEvent。
     *
     * 同行审查 A4 修复:原来只有 syncHref 和 syncEtag 都不为空才写墓碑,etag 为空
     * (比如刚推送过程中网络异常、etag 没落地这种边界情况)时直接物理删除——
     * 但 syncHref 不为空已经说明服务器上大概率存在这条资源,直接物理删除等于
     * 本地忘了"这个还需要通知服务器删掉"这件事。现在只要 syncHref 不为空就写墓碑
     * (etagAtDeletion 允许为空,交给 CalDavClient.deleteResource 在没有 etag 时
     * 发不带 If-Match 的删除请求,并在注释里说明这种情况下精度弱于带 etag 的删除)。
     */
    @Transaction
    suspend fun markDeletedWithTombstone(event: EventEntity) {
        softDeleteEvent(event.id)
        if (event.syncHref != null) {
            insertTombstone(
                SyncTombstoneEntity(
                    eventId = event.id,
                    syncHref = event.syncHref,
                    etagAtDeletion = event.syncEtag
                )
            )
        } else {
            // 从没同步过的本地事件,直接物理删除即可,不需要墓碑(服务器上本来就没有它)。
            hardDeleteEvent(event.id)
        }
    }

    /**
     * 真机测试报告修复(P0):用户配置 Radicale 账户之前,本地新建的日程 calendarAccountId
     * 是 null(允许纯本地使用,不强制先配账户)。这些"孤儿事件"在用户之后配置好账户时,
     * 需要一次性批量挂到这个账户上,并重新标记为 localDirty=1,这样下一次同步才会真的把
     * 它们推送上去——不然它们会永远停留在"保存成功但从没同步过"的状态。
     */
    @Query("UPDATE events SET calendarAccountId = :accountId, localDirty = 1 WHERE calendarAccountId IS NULL AND isDeleted = 0")
    suspend fun attachOrphanEventsToAccount(accountId: String)
}

@Dao
interface CalendarAccountDao {
    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun insertAccount(account: CalendarAccountEntity)

    @Query("SELECT * FROM calendar_accounts WHERE id = :id")
    suspend fun getAccountById(id: String): CalendarAccountEntity?

    @Query("SELECT * FROM calendar_accounts LIMIT 1")
    suspend fun getPrimaryAccount(): CalendarAccountEntity?
}
