package com.example.calendarlite.alarm

import android.annotation.SuppressLint
import android.app.AlarmManager
import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import android.os.Build
import com.example.calendarlite.data.AppDatabase
import com.example.calendarlite.data.EventEntity
import com.example.calendarlite.data.ReminderEntity
import com.example.calendarlite.data.ReminderOffsetType
import com.example.calendarlite.recurrence.RecurrenceRule
import com.example.calendarlite.recurrence.RecurrenceRuleMapper
import com.example.calendarlite.recurrence.expandRecurrence
import java.time.LocalDate
import java.time.LocalDateTime
import java.time.ZoneId

/**
 * 闹钟 / 提醒调度器。
 *
 * 需求文档硬性要求(第6节):以下情况必须重排闹钟——事件改时间、系统时间变化、
 * 时区变化、App 升级、开机。本类提供的 [rescheduleAll] 就是给这几个触发点统一调用的入口;
 * 调用方(各个 BroadcastReceiver)只负责"触发重排",具体怎么算、怎么下发 AlarmManager
 * 全部收在这里,保证行为一致。
 *
 * "稍后5分钟"产生的提醒不走这里的批量重排(见 [AlarmRequestCode.forSnooze] 的注释),
 * 避免被重排逻辑误取消。
 *
 * 同行审查修复记录:
 * - 补上了原来缺失的 `RecurrenceRuleMapper` import(这个方法之前在 rescheduleAll 里
 *   用到了这个类但没 import,是一处会直接编译失败的疏漏)。
 * - B5:`ZoneId.of(event.timeZoneId)` 遇到解析不了的 TZID(比如 Windows 风格时区名)
 *   会直接抛异常,原来 [rescheduleAll] 一条坏数据会中断整批重排——现在每条事件单独
 *   try/catch,解析不了的时区回退到 Asia/Shanghai 并继续处理其余事件。
 * - B5:下精确闹钟前检查 `AlarmManager.canScheduleExactAlarms()`(Android 12+),
 *   没有这个权限时退化为普通的 `set()`(不保证精确触发,但至少不会直接抛
 *   SecurityException 让整个保存/重排流程失败)。
 * - D4:新增公开的 [cancelForEvent],供同步模块在物理删除一个事件前取消它的闹钟,
 *   避免 AlarmManager 里留下孤儿注册(之前只有私有的 cancelAllForEvent,同步模块
 *   删除事件时完全没调用它)。
 */
class AlarmScheduler(
    private val context: Context,
    private val db: AppDatabase = AppDatabase.getInstance(context)
) {
    private val alarmManager: AlarmManager
        get() = context.getSystemService(Context.ALARM_SERVICE) as AlarmManager

    /** 向前展开多少天用来注册闹钟。闹钟不能无限注册到未来,系统对 exact alarm 数量有限制,
     *  所以只保证"近期"(比如30天)有准确的 AlarmManager 调度,更远的在每次重排/每天定时任务时滚动补齐。 */
    private val scheduleHorizonDays = 30L

    /**
     * 重排某一个事件的全部提醒。新建/编辑/删除日程后调这个;
     * 全量重排(开机/时区变化等)则对每个事件都调一次,见 [rescheduleAll]。
     */
    suspend fun rescheduleForEvent(event: EventEntity, rule: RecurrenceRule) {
        cancelAllForEvent(event.id)
        if (event.isDeleted) return

        val reminders = db.eventDao().getRemindersForEvent(event.id)
        val exceptions = db.eventDao().getExceptionDates(event.id).toSet()

        val zone = resolveZoneOrFallback(event.timeZoneId)
        val today = LocalDate.now(zone)
        val horizon = today.plusDays(scheduleHorizonDays)

        val occurrenceDates = expandRecurrence(
            rule = rule,
            startDate = event.startDateTime.toLocalDate(),
            rangeStart = today,
            rangeEnd = horizon,
            exceptions = exceptions
        )

        for (occurrenceDate in occurrenceDates) {
            val occurrenceStart = LocalDateTime.of(occurrenceDate, event.startDateTime.toLocalTime())
            for (reminder in reminders) {
                val triggerAt = resolveTriggerTime(occurrenceStart, reminder) ?: continue
                if (triggerAt.isBefore(LocalDateTime.now(zone))) continue // 已经过去的不再注册
                scheduleOne(event, reminder, occurrenceStart, triggerAt, zone)
            }
        }
    }

    /** 时区 ID 解析不了(比如 Windows 风格名称、拼写错误)时回退到项目默认时区,不让整条事件/整批重排崩掉。 */
    private fun resolveZoneOrFallback(timeZoneId: String): ZoneId {
        return try {
            ZoneId.of(timeZoneId)
        } catch (e: Exception) {
            ZoneId.of("Asia/Shanghai")
        }
    }

    /**
     * "稍后5分钟"按钮触发:注册一次性的二次提醒,固定走闹钟(全屏强提醒)类型,
     * 用独立的 requestCode 空间([AlarmRequestCode.forSnooze]),不记入常规的
     * scheduled_alarms 台账表——这样 [rescheduleForEvent] 做批量重排时不会扫到它、
     * 更不会把它取消掉,满足"稍后5分钟中的闹钟不得被同步或重排误取消"的硬性要求。
     *
     * 第二轮复审 P0-1(4) 修复:之前直接调 setAlarmClock,没检查精确闹钟权限、
     * 也没 try/catch,被收回权限的机型上会直接 SecurityException 崩溃并丢失这次"稍后"。
     * 现在和 scheduleOne 保持一致的降级逻辑。
     *
     * 第六轮复审修复:之前这里固定写死 `IS_ALARM_REMINDER=true`,不管这次"稍后"
     * 原本对应的是闹钟提醒还是普通提醒,统一升级成全屏闹钟——如果调用方传入的是
     * 一条普通提醒的"稍后",会被意外改成更强的全屏强提醒。现在改成接收调用方传入的
     * 原始类型,原样保留,不擅自升级。
     */
    fun scheduleSnooze(
        eventId: String, reminderId: String, eventTitle: String,
        isAlarmReminder: Boolean = true, delayMinutes: Long = 5
    ) {
        val fireAt = System.currentTimeMillis() + delayMinutes * 60_000
        val requestCode = AlarmRequestCode.forSnooze(eventId, reminderId, fireAt / 60_000)

        val intent = Intent(context, ReminderAlarmReceiver::class.java).apply {
            putExtra(AlarmExtras.EVENT_ID, eventId)
            putExtra(AlarmExtras.REMINDER_ID, reminderId)
            putExtra(AlarmExtras.EVENT_TITLE, eventTitle)
            putExtra(AlarmExtras.IS_ALARM_REMINDER, isAlarmReminder)
            putExtra(AlarmExtras.IS_SNOOZE, true)
        }
        val pendingIntent = PendingIntent.getBroadcast(
            context, requestCode, intent,
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        )
        // showIntent 只是"系统下次响铃时间"展示用的入口(用户点状态栏/锁屏闹钟图标时启动),
        // 不应该直接指向响铃页——否则用户只是想看一眼"下次什么时候响",点进去却被
        // 无条件拉去 startRinging()。改成指向 MainActivity。
        val showIntent = PendingIntent.getActivity(
            context, requestCode,
            Intent(context, com.example.calendarlite.ui.main.MainActivity::class.java),
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        )
        try {
            if (Build.VERSION.SDK_INT < Build.VERSION_CODES.S || alarmManager.canScheduleExactAlarms()) {
                alarmManager.setAlarmClock(AlarmManager.AlarmClockInfo(fireAt, showIntent), pendingIntent)
            } else {
                alarmManager.set(AlarmManager.RTC_WAKEUP, fireAt, pendingIntent)
            }
        } catch (e: SecurityException) {
            // 精确闹钟权限被系统收回导致抛异常时,退化成不精确调度,总比"稍后"这个动作
            // 完全失效、用户点了却什么都不会发生要好。
            alarmManager.set(AlarmManager.RTC_WAKEUP, fireAt, pendingIntent)
        }
        // 故意不写入 scheduledAlarmDao:这条记录只属于这一次稍后提醒,
        // 响铃后自然消耗完,不需要、也不应该被常规重排台账管理。
    }

    /**
     * 开机 / 系统时间变化 / 时区变化 / App 升级后,对数据库里所有未删除事件做一次全量重排。
     * B5 修复:每条事件独立 try/catch,一条事件的数据异常(比如前面提到的时区解析失败,
     * 或任何其他未预料的问题)不会中断其余事件的重排。
     */
    suspend fun rescheduleAll() {
        val events = db.eventDao().getSyncableEvents() + run {
            // getSyncableEvents 排除了 IMPORTED_READONLY,但只读导入的事件(如节假日)
            // 本身大多没有提醒,这里显式说明:如果后续批次要给只读导入事件也支持提醒,
            // 需要在这里补上对应查询,目前第一批不包含该场景。
            emptyList()
        }
        for (event in events) {
            try {
                val rule = RecurrenceRuleMapper.fromEntity(event)
                rescheduleForEvent(event, rule)
            } catch (e: Exception) {
                // 这一条事件重排失败不应该拖累其余事件——继续处理下一条。
                // 【已知缺口】这里暂时没有把异常记到任何用户可见的地方,只是不让它中断循环;
                // 如果需要让用户知道"某条日程的闹钟没排上",还需要接到 SyncConflictLogEntity
                // 或类似的可见记录里,目前没有做。
            }
        }
    }

    /** D4:供同步模块在物理删除一个事件前调用,取消它已经注册的全部闹钟,避免孤儿注册。 */
    suspend fun cancelForEvent(eventId: String) {
        cancelAllForEvent(eventId)
    }

    private fun resolveTriggerTime(occurrenceStart: LocalDateTime, reminder: ReminderEntity): LocalDateTime? {
        val offsetMinutes = when (reminder.offsetType) {
            ReminderOffsetType.AT_START -> 0
            ReminderOffsetType.BEFORE_5_MIN -> 5
            ReminderOffsetType.BEFORE_10_MIN -> 10
            ReminderOffsetType.BEFORE_15_MIN -> 15
            ReminderOffsetType.BEFORE_30_MIN -> 30
            ReminderOffsetType.BEFORE_1_HOUR -> 60
            ReminderOffsetType.BEFORE_1_DAY -> 24 * 60
            ReminderOffsetType.BEFORE_2_DAY -> 2 * 24 * 60
            ReminderOffsetType.BEFORE_1_WEEK -> 7 * 24 * 60
            ReminderOffsetType.CUSTOM -> reminder.customOffsetMinutes ?: return null
        }
        return occurrenceStart.minusMinutes(offsetMinutes.toLong())
    }

    @SuppressLint("ScheduleExactAlarm")
    private suspend fun scheduleOne(
        event: EventEntity,
        reminder: ReminderEntity,
        occurrenceStart: LocalDateTime,
        triggerAt: LocalDateTime,
        zone: ZoneId
    ) {
        val epochMinute = triggerAt.atZone(zone).toEpochSecond() / 60
        val requestCode = AlarmRequestCode.forOccurrence(event.id, reminder.id, epochMinute)

        // B4:通知/PendingIntent 的 requestCode 用"事件+提醒+发生时间"派生,不能只用 eventId,
        // 否则同一事件的"双提醒"(提前5分钟+开始时)两条 PendingIntent 会互相覆盖——
        // 见 ReminderAlarmReceiver 里通知 ID 的对应修复。

        val intent = Intent(context, ReminderAlarmReceiver::class.java).apply {
            putExtra(AlarmExtras.EVENT_ID, event.id)
            putExtra(AlarmExtras.REMINDER_ID, reminder.id)
            putExtra(AlarmExtras.OCCURRENCE_DATE_TIME, occurrenceStart.toString())
            putExtra(AlarmExtras.IS_ALARM_REMINDER, event.alarmReminderEnabled)
            putExtra(AlarmExtras.EVENT_TITLE, event.title)
        }
        val pendingIntent = PendingIntent.getBroadcast(
            context, requestCode, intent,
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        )

        val triggerAtMillis = triggerAt.atZone(zone).toInstant().toEpochMilli()
        val canScheduleExact = Build.VERSION.SDK_INT < Build.VERSION_CODES.S || alarmManager.canScheduleExactAlarms()

        // 闹钟提醒(全屏强提醒)用 setAlarmClock,保证 Doze 模式下也精确触发、且在系统 UI
        // 里会像闹钟一样展示;普通提醒用 setExactAndAllowWhileIdle 足够。
        // B5:没有精确闹钟权限时退化为不保证精确的 set(),不直接抛 SecurityException。
        //
        // 第二轮复审 P0-1(3) 修复:这里的 showIntent(AlarmClockInfo 的第二个参数,
        // 对应"状态栏/锁屏点下次闹钟图标"打开的页面)之前直接指向 FullScreenAlarmActivity
        // 且不带任何 extra——用户点开"下次闹钟"预览时,会打开一个标题为空、却仍然
        // 无条件开始响铃震动的页面。改成指向 MainActivity,真正的响铃只应该由
        // AlarmManager 在触发时刻广播 pendingIntent 发起,不应该由这个"预览入口"触发。
        if (event.alarmReminderEnabled) {
            val previewIntent = PendingIntent.getActivity(
                context, requestCode,
                Intent(context, com.example.calendarlite.ui.main.MainActivity::class.java),
                PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
            )
            if (canScheduleExact) {
                alarmManager.setAlarmClock(
                    AlarmManager.AlarmClockInfo(triggerAtMillis, previewIntent),
                    pendingIntent
                )
            } else {
                alarmManager.set(AlarmManager.RTC_WAKEUP, triggerAtMillis, pendingIntent)
            }
        } else {
            if (!canScheduleExact) {
                alarmManager.set(AlarmManager.RTC_WAKEUP, triggerAtMillis, pendingIntent)
            } else if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.M) {
                alarmManager.setExactAndAllowWhileIdle(AlarmManager.RTC_WAKEUP, triggerAtMillis, pendingIntent)
            } else {
                alarmManager.setExact(AlarmManager.RTC_WAKEUP, triggerAtMillis, pendingIntent)
            }
        }

        // 记入台账,取消时要用同样的 requestCode 才能精确撤销这条 AlarmManager 注册。
        db.scheduledAlarmDao().insert(
            ScheduledAlarmEntity(
                requestCode = requestCode,
                eventId = event.id,
                reminderId = reminder.id,
                occurrenceEpochMinute = epochMinute,
                isAlarmReminder = event.alarmReminderEnabled
            )
        )
    }

    private suspend fun cancelAllForEvent(eventId: String) {
        val existing = db.scheduledAlarmDao().getForEvent(eventId)
        for (entry in existing) {
            // 重新构造和注册时完全一样的 Intent + requestCode,这样系统才认为是"同一个"
            // PendingIntent,才能真正取消,而不是又注册了一个新的。
            val intent = Intent(context, ReminderAlarmReceiver::class.java)
            val pendingIntent = PendingIntent.getBroadcast(
                context, entry.requestCode, intent,
                PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
            )
            alarmManager.cancel(pendingIntent)
        }
        db.scheduledAlarmDao().deleteForEvent(eventId)
    }
}
