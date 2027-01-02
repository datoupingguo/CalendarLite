package com.example.calendarlite.data

import androidx.room.Entity
import androidx.room.PrimaryKey
import java.time.LocalDateTime
import java.util.UUID

/**
 * 日程/生日/纪念日/倒数日的主表。
 *
 * 重复规则没有单独拆表存展开结果——展开计算交给
 * [com.example.calendarlite.recurrence.expandRecurrence] 在查询时动态算,
 * 避免"存了一份展开结果,规则改了却忘记重算"这类数据不一致问题。
 * EXDATE 例外日期放在 [RecurrenceExceptionEntity] 单独一张表。
 */
@Entity(tableName = "events")
data class EventEntity(
    @PrimaryKey val id: String = UUID.randomUUID().toString(),

    /** 对应 ICS 的 UID,导入/导出往返时必须保持不变,否则会被服务器当成新事件。 */
    val uid: String = UUID.randomUUID().toString(),

    val type: EventType = EventType.SCHEDULE,
    val title: String,
    val isAllDay: Boolean = false,

    /** 本地墙钟时间,不带时区偏移,时区单独存在 [timeZoneId]。 */
    val startDateTime: LocalDateTime,
    val endDateTime: LocalDateTime,

    /** IANA 时区 ID,如 "Asia/Shanghai"。事件的提醒/闹钟计算都要基于这个时区,不能写死本地时区。 */
    val timeZoneId: String = "Asia/Shanghai",

    val location: String = "",
    val note: String = "",

    /** 所属日历账户 ID;null 表示纯本地事件,尚未挂到任何 Radicale 账户(界面仍显示"Muse提醒")。
     *  真机测试报告修复:之前这个字段是非空的,导致用户必须先在设置里配置好 Radicale
     *  账户才能保存任何日程,App 不能单独当本地日历用。现在改成可空——本地新建时如果
     *  还没配置账户就先存 null,等用户之后在设置里配置账户时,再把这些"孤儿事件"一次性
     *  批量挂到新账户上(见 EventDao.attachOrphanEventsToAccount)。 */
    val calendarAccountId: String?,

    // ---- 重复规则(持久化字段,运行时会转换成 recurrence.RecurrenceRule) ----
    val recurrenceType: RecurrenceType = RecurrenceType.NONE,
    /** 自定义规则的间隔 N(每 N 天/周/月/年),非自定义规则时忽略。 */
    val recurrenceInterval: Int = 1,
    /** MONTHLY_BY_DAY 用:每月第几日。 */
    val recurrenceDayOfMonth: Int? = null,
    /** YEARLY 用:月份(1-12)。 */
    val recurrenceMonth: Int? = null,
    /** WEEKLY / MONTHLY_LAST_WEEKDAY 用:星期几,存 java.time.DayOfWeek 的 value(1=周一..7=周日)。
     *  WEEKLY 允许多选,用逗号分隔存成字符串,比如 "2,4" 表示周二、周四。 */
    val recurrenceDaysOfWeek: String? = null,

    val recurrenceEndType: RecurrenceEndType = RecurrenceEndType.NEVER,
    val recurrenceEndDate: LocalDateTime? = null,
    val recurrenceEndCount: Int? = null,

    // ---- 提醒开关 ----
    /** 闹钟提醒(全屏强提醒)开关。新建日程时默认 true —— 这是用户的有意偏差要求,不是bug。 */
    val alarmReminderEnabled: Boolean = true,

    // ---- 数据来源与同步 ----
    val source: EventSource = EventSource.LOCAL_NEW,
    /** Radicale 上的资源路径(href),未同步过为 null。 */
    val syncHref: String? = null,
    /** 上一次同步到的 ETag,用于同步/删除时的乐观并发校验,避免覆盖服务器上更新的版本。 */
    val syncEtag: String? = null,

    /**
     * 本地是否有尚未推送到服务器的修改(同行审查 A2/A5 修复新增)。
     * 新建事件默认 true;从服务器拉取覆盖后置 false;本地编辑保存时置 true;
     * 成功推送后置 false。同步模块据此只推送真正变更过的事件,
     * 并在拉取时保护"本地有未推送修改"的事件不被服务器内容静默覆盖。
     */
    val localDirty: Boolean = true,

    /** ICS 的 SEQUENCE,每次内容变化递增,导出时写入,供其他 CalDAV 客户端判断版本新旧。 */
    val sequence: Int = 0,

    /**
     * 从服务器拉取时的原始完整 ICS 文本(含 VCALENDAR/VTIMEZONE 等外层结构)。
     * 本地新建、从未同步过的事件为 null。导出/推送时如果有这个字段,优先基于它做
     * 定点修改(只替换我们认识并且用户确实改过的属性),而不是整份重新生成,
     * 这样服务器原文里我们不认识的字段(ATTENDEE/ORGANIZER/X-* 等)不会被覆盖丢失(A2 修复)。
     */
    val rawIcsBlob: String? = null,

    /** 本地软删除标记 + 删除时间,用于"墓碑机制"——删除先打标记,下次同步时再真正清理并通知服务器删除。 */
    val isDeleted: Boolean = false,
    val deletedAt: LocalDateTime? = null,

    val createdAt: LocalDateTime = LocalDateTime.now(),
    val updatedAt: LocalDateTime = LocalDateTime.now()
)
