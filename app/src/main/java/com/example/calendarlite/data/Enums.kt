package com.example.calendarlite.data

/**
 * 事件类型:对应新建日程页顶部四个互斥切换(日程/生日/纪念日/倒数日)。
 */
enum class EventType { SCHEDULE, BIRTHDAY, ANNIVERSARY, COUNTDOWN }

/**
 * 数据来源标记(需求文档第5.3节硬性要求):
 * 必须能区分「本机新建 / CalDAV 同步 / 导入只读」,导入只读的事件(节假日、URL订阅、
 * 联系人生日等)不得被推送到 Radicale。
 */
enum class EventSource {
    /** 本机新建,尚未推送到服务器,或推送后维护在 Radicale 上的普通日程。 */
    LOCAL_NEW,

    /** 通过 CalDAV 与 Radicale 同步得到/维护的事件。 */
    CALDAV_SYNCED,

    /** 只读导入(节假日 / URL 订阅 / 联系人生日等),禁止推送到 Radicale。 */
    IMPORTED_READONLY
}

/**
 * 重复的结束条件类型,配合 RecurrenceRule 的 end 字段持久化。
 * 与 recurrence.RecurrenceEnd 一一对应,这里单独定义枚举是为了方便存库,
 * 具体日期/次数放在 EventEntity 的 recurrenceEndDate / recurrenceEndCount 字段里。
 */
enum class RecurrenceEndType { NEVER, UNTIL_DATE, COUNT }

/**
 * 重复频率类型,持久化用,对应 recurrence.RecurrenceRule 的各个子类。
 */
enum class RecurrenceType {
    NONE,
    DAILY,
    WEEKDAYS,
    WEEKLY,
    MONTHLY_LAST_WEEKDAY,
    MONTHLY_BY_DAY,
    YEARLY,
    CUSTOM_DAILY,
    CUSTOM_WEEKLY,
    CUSTOM_MONTHLY,
    CUSTOM_YEARLY
}

/**
 * 单条提醒的类型(对应"提醒"二级页的选项列表)。
 * 一个事件可以挂多条 ReminderEntity,实现用户习惯的"双提醒"(提前5分钟 + 开始时)。
 */
enum class ReminderOffsetType {
    AT_START,
    BEFORE_5_MIN,
    BEFORE_10_MIN,
    BEFORE_15_MIN,
    BEFORE_30_MIN,
    BEFORE_1_HOUR,
    BEFORE_1_DAY,
    BEFORE_2_DAY,
    BEFORE_1_WEEK,
    CUSTOM
}
