package com.example.calendarlite.alarm

/**
 * Intent extras 的 key 统一定义在这里,避免各处手写字符串拼错。
 */
object AlarmExtras {
    const val EVENT_ID = "extra_event_id"
    const val REMINDER_ID = "extra_reminder_id"
    /** 本次提醒对应的具体发生时间(重复事件展开后的某一次),ISO-8601 字符串。 */
    const val OCCURRENCE_DATE_TIME = "extra_occurrence_date_time"
    /** true = 闹钟提醒(全屏强提醒),false = 普通提醒(走系统通知栏)。 */
    const val IS_ALARM_REMINDER = "extra_is_alarm_reminder"
    const val EVENT_TITLE = "extra_event_title"
    /** 标记这是一次"稍后5分钟"产生的二次提醒,日志/排查用。 */
    const val IS_SNOOZE = "extra_is_snooze"
}

/**
 * PendingIntent 的 requestCode 必须唯一且可复现(同一个 事件+提醒+发生时间 每次算出来要一样,
 * 这样重排时才能先用同样的 requestCode 取消旧的,再注册新的,不会留下孤儿 PendingIntent)。
 */
object AlarmRequestCode {
    fun forOccurrence(eventId: String, reminderId: String, occurrenceEpochMinute: Long): Int {
        return "$eventId:$reminderId:$occurrenceEpochMinute".hashCode()
    }

    /** 稍后5分钟产生的二次提醒用独立的 requestCode 空间,不与常规重排逻辑的 key 冲突,
     *  这样批量重排扫描到期提醒时不会误删/误改正在倒计时的稍后提醒。 */
    fun forSnooze(eventId: String, reminderId: String, occurrenceEpochMinute: Long): Int {
        return "snooze:$eventId:$reminderId:$occurrenceEpochMinute".hashCode()
    }
}
