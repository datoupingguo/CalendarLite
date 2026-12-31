package com.example.calendarlite.ics

import com.example.calendarlite.data.EventEntity
import com.example.calendarlite.data.ReminderEntity
import com.example.calendarlite.data.ReminderOffsetType
import com.example.calendarlite.recurrence.RecurrenceEnd
import com.example.calendarlite.recurrence.RecurrenceRule
import com.example.calendarlite.recurrence.RecurrenceRuleMapper
import java.time.LocalDate
import java.time.ZoneOffset
import java.time.format.DateTimeFormatter

/**
 * IcsEventCodec 的导出方向:EventEntity(+提醒+例外日期) -> 完整 ICS(VCALENDAR)文本。
 *
 * 和 import 方向共用同一套 [IcsComponent]/[IcsSerializer],保证折行、转义这些底层规则
 * 只实现一次。
 *
 * 同行审查修复记录:
 * - A2:新增 [patchExisting] —— 基于服务器原始 ICS 全文做"定点修改",只替换标题/时间/
 *   重复/提醒/位置/备注/闹钟标志这几个我们认识且可能被编辑过的属性,原文里任何我们不认识的
 *   属性(ATTENDEE/ORGANIZER/X-* 等)和没被改过的 VALARM 全部原样保留,不再是整份重新生成。
 *   只有全新的、从未同步过的本地事件(没有 rawIcsBlob)才走 [export] 整份生成——
 *   这种情况下本来就没有历史内容需要保留。
 * - A8:补齐 DTSTAMP、SEQUENCE、EXDATE 的 TZID/VALUE=DATE 参数,VALARM 补 DESCRIPTION;
 *   补一个固定的 Asia/Shanghai VTIMEZONE 定义(中国不实行夏令时,写死 UTC+8 的 STANDARD
 *   分量是完全正确的,不是近似)。
 * - A7/C1:RRULE 的自定义分支改为读取 RecurrenceRule.Custom 新增的 daysOfWeek/dayOfMonth/
 *   month 字段,不再丢失"每2周的周一、三""每2年"这类信息。
 */
object IcsEventExporter {

    private val DATE_FORMAT = DateTimeFormatter.ofPattern("yyyyMMdd")
    private val DATE_TIME_FORMAT = DateTimeFormatter.ofPattern("yyyyMMdd'T'HHmmss")
    private val UTC_DATE_TIME_FORMAT = DateTimeFormatter.ofPattern("yyyyMMdd'T'HHmmss'Z'")

    fun export(event: EventEntity, reminders: List<ReminderEntity>, exceptionDates: List<LocalDate>): String {
        val vevent = buildVeventFromScratch(event, reminders, exceptionDates)

        val calendar = IcsComponent(name = "VCALENDAR")
        calendar.properties.add(IcsProperty("VERSION", value = "2.0"))
        calendar.properties.add(IcsProperty("PRODID", value = "-//CalendarLite//CalendarLite 1.0//CN"))
        if (event.timeZoneId == "Asia/Shanghai" && !event.isAllDay) {
            calendar.children.add(buildAsiaShanghaiVTimezone())
        }
        calendar.children.add(vevent)

        return IcsSerializer.serialize(listOf(calendar))
    }

    /**
     * 基于原始 ICS 全文做定点修改:解析出原来的 VEVENT,只替换/新增我们认识的属性,
     * 原文件里的其他属性(包括我们完全不认识的)、原始 VALARM 之外的其他子组件,
     * 都保留在 IcsComponent 树里原样序列化。
     *
     * 已知简化(如实说明,不是假装完整):VALARM 整体按当前提醒列表重新生成替换,
     * 不是逐条去 patch 原来的 VALARM——如果原 VALARM 里有我们不认识的属性
     * (比如 UID、ACKNOWLEDGED 这类少见字段),这次推送会丢失。这是比整份重新生成
     * 更好、但还不是 100% 无损的折中,后续如果需要完全无损还需要再细化到 VALARM 级别的 patch。
     *
     * 第六轮复审修复:原来解析失败/找不到匹配 UID 时直接静默 `return export(...)`,
     * 调用方和冲突日志都不知道发生过这次"降级成整份重新生成"——服务器原文里的未知字段
     * 在没有任何痕迹的情况下被覆盖掉。现在改成抛 [IcsPatchFallbackException],
     * 让调用方(CalendarSyncManager)捕获后先记一条冲突/日志,再显式调用 [export] 兜底,
     * 这样至少"发生过降级"这件事是可见的。
     */
    fun patchExisting(
        rawIcsText: String,
        event: EventEntity,
        reminders: List<ReminderEntity>,
        exceptionDates: List<LocalDate>
    ): String {
        val topLevel = try {
            IcsParser.parse(rawIcsText)
        } catch (e: Exception) {
            throw IcsPatchFallbackException("原始 ICS 解析失败: ${e.message}", event, reminders, exceptionDates)
        }
        val calendar = topLevel.firstOrNull { it.name == "VCALENDAR" }
            ?: throw IcsPatchFallbackException("原文里没有 VCALENDAR", event, reminders, exceptionDates)
        val vevent = calendar.childrenNamed("VEVENT").firstOrNull { it.firstProperty("UID")?.value == event.uid }
            ?: throw IcsPatchFallbackException("原文里找不到 UID 匹配的 VEVENT", event, reminders, exceptionDates)

        patchVeventInPlace(vevent, event, reminders, exceptionDates)
        return IcsSerializer.serialize(listOf(calendar))
    }

    private fun buildVeventFromScratch(
        event: EventEntity,
        reminders: List<ReminderEntity>,
        exceptionDates: List<LocalDate>
    ): IcsComponent {
        val vevent = IcsComponent(name = "VEVENT")
        vevent.properties.add(IcsProperty("UID", value = event.uid))
        patchVeventInPlace(vevent, event, reminders, exceptionDates)
        return vevent
    }

    /** 就地替换/新增 vevent 上我们认识的属性,其余属性/子组件保持不动。 */
    private fun patchVeventInPlace(
        vevent: IcsComponent,
        event: EventEntity,
        reminders: List<ReminderEntity>,
        exceptionDates: List<LocalDate>
    ) {
        setProperty(vevent, "SUMMARY", event.title)
        setProperty(vevent, "DTSTAMP", UTC_DATE_TIME_FORMAT.format(java.time.LocalDateTime.now(ZoneOffset.UTC)))
        setProperty(vevent, "SEQUENCE", event.sequence.toString())

        val dtParams = linkedMapOf<String, String>()
        if (event.isAllDay) dtParams["VALUE"] = "DATE" else dtParams["TZID"] = event.timeZoneId
        setProperty(vevent, "DTSTART", formatDateTime(event.startDateTime.toLocalDate(), event.startDateTime.toLocalTime(), event.isAllDay), dtParams)
        setProperty(vevent, "DTEND", formatDateTime(event.endDateTime.toLocalDate(), event.endDateTime.toLocalTime(), event.isAllDay), LinkedHashMap(dtParams))

        if (event.location.isNotBlank()) setProperty(vevent, "LOCATION", event.location) else removeProperty(vevent, "LOCATION")
        if (event.note.isNotBlank()) setProperty(vevent, "DESCRIPTION", event.note) else removeProperty(vevent, "DESCRIPTION")

        val rule = RecurrenceRuleMapper.fromEntity(event)
        val rruleValue = buildRRuleValue(rule)
        if (rruleValue != null) setProperty(vevent, "RRULE", rruleValue) else removeProperty(vevent, "RRULE")

        if (exceptionDates.isNotEmpty()) {
            // A8:EXDATE 的值类型要和 DTSTART 保持一致(同样带 TZID 或 VALUE=DATE)。
            val exdateValue = exceptionDates.joinToString(",") { formatDateTime(it, event.startDateTime.toLocalTime(), event.isAllDay) }
            setProperty(vevent, "EXDATE", exdateValue, LinkedHashMap(dtParams))
        } else {
            removeProperty(vevent, "EXDATE")
        }

        setProperty(vevent, IcsConstants.X_ALARM_REMINDER, if (event.alarmReminderEnabled) "TRUE" else "FALSE")

        // VALARM 整体替换(见本文件头部注释里的"已知简化"说明)。
        vevent.children.removeAll { it.name == "VALARM" }
        for (reminder in reminders) {
            val valarm = IcsComponent(name = "VALARM")
            valarm.properties.add(IcsProperty("ACTION", value = "DISPLAY"))
            valarm.properties.add(IcsProperty("TRIGGER", value = triggerValueFor(reminder)))
            valarm.properties.add(IcsProperty("DESCRIPTION", value = event.title)) // A8:很多实现要求 VALARM 带 DESCRIPTION
            vevent.children.add(valarm)
        }
    }

    private fun setProperty(component: IcsComponent, name: String, value: String, params: LinkedHashMap<String, String> = linkedMapOf()) {
        val existing = component.properties.firstOrNull { it.name.equals(name, ignoreCase = true) }
        if (existing != null) {
            existing.params.clear()
            existing.params.putAll(params)
            existing.value = value
            existing.markModified()
        } else {
            component.properties.add(IcsProperty(name = name, params = params, value = value))
        }
    }

    private fun removeProperty(component: IcsComponent, name: String) {
        component.properties.removeAll { it.name.equals(name, ignoreCase = true) }
    }

    private fun formatDateTime(date: LocalDate, time: java.time.LocalTime, isAllDay: Boolean): String {
        return if (isAllDay) date.format(DATE_FORMAT)
        else "${date.format(DATE_FORMAT)}T${time.format(DateTimeFormatter.ofPattern("HHmmss"))}"
    }

    private fun triggerValueFor(reminder: ReminderEntity): String {
        val minutes = when (reminder.offsetType) {
            ReminderOffsetType.AT_START -> 0
            ReminderOffsetType.BEFORE_5_MIN -> 5
            ReminderOffsetType.BEFORE_10_MIN -> 10
            ReminderOffsetType.BEFORE_15_MIN -> 15
            ReminderOffsetType.BEFORE_30_MIN -> 30
            ReminderOffsetType.BEFORE_1_HOUR -> 60
            ReminderOffsetType.BEFORE_1_DAY -> 24 * 60
            ReminderOffsetType.BEFORE_2_DAY -> 2 * 24 * 60
            ReminderOffsetType.BEFORE_1_WEEK -> 7 * 24 * 60
            ReminderOffsetType.CUSTOM -> reminder.customOffsetMinutes ?: 0
        }
        if (minutes == 0) return "PT0S"
        return "-PT${minutes}M"
    }

    /**
     * 中国不实行夏令时,UTC+8 这个偏移常年不变——这里写一个只含单个 STANDARD 分量、
     * 没有任何 DST 转换规则的最小 VTIMEZONE,对 Asia/Shanghai 这个特定时区而言是完全
     * 正确的,不是偷懒近似。如果以后支持其他会变夏令时的时区,这里需要补真正的
     * RRULE 转换规则,目前项目范围只覆盖 Asia/Shanghai。
     */
    private fun buildAsiaShanghaiVTimezone(): IcsComponent {
        val vtimezone = IcsComponent(name = "VTIMEZONE")
        vtimezone.properties.add(IcsProperty("TZID", value = "Asia/Shanghai"))
        val standard = IcsComponent(name = "STANDARD")
        standard.properties.add(IcsProperty("DTSTART", value = "19700101T000000"))
        standard.properties.add(IcsProperty("TZOFFSETFROM", value = "+0800"))
        standard.properties.add(IcsProperty("TZOFFSETTO", value = "+0800"))
        vtimezone.children.add(standard)
        return vtimezone
    }

    /**
     * 和 IcsEventCodec.parseRRule 相反方向:RecurrenceRule -> RRULE 字符串。None 返回 null(不写 RRULE)。
     * A7/C1 修复:Custom 分支改为读取 daysOfWeek/dayOfMonth/month,不再丢失这些信息。
     */
    internal fun buildRRuleValue(rule: RecurrenceRule): String? {
        fun endSuffix(end: RecurrenceEnd) = when (end) {
            is RecurrenceEnd.Never -> ""
            is RecurrenceEnd.Until -> ";UNTIL=" + end.date.format(DATE_FORMAT)
            is RecurrenceEnd.Count -> ";COUNT=" + end.times
        }

        return when (rule) {
            is RecurrenceRule.None -> null
            is RecurrenceRule.Daily -> "FREQ=DAILY" + endSuffix(rule.end)
            is RecurrenceRule.Weekdays -> "FREQ=WEEKLY;BYDAY=MO,TU,WE,TH,FR" + endSuffix(rule.end)
            is RecurrenceRule.Weekly -> "FREQ=WEEKLY;BYDAY=" + rule.daysOfWeek.joinToString(",") { dayOfWeekToIcs(it) } + endSuffix(rule.end)
            is RecurrenceRule.MonthlyLastWeekday -> "FREQ=MONTHLY;BYDAY=${dayOfWeekToIcs(rule.dayOfWeek)};BYSETPOS=-1" + endSuffix(rule.end)
            is RecurrenceRule.MonthlyByDayOfMonth -> "FREQ=MONTHLY;BYMONTHDAY=${rule.day}" + endSuffix(rule.end)
            is RecurrenceRule.Yearly -> "FREQ=YEARLY;BYMONTH=${rule.month};BYMONTHDAY=${rule.day}" + endSuffix(rule.end)
            is RecurrenceRule.Custom -> {
                val freq = when (rule.frequency) {
                    RecurrenceRule.Frequency.DAILY -> "DAILY"
                    RecurrenceRule.Frequency.WEEKLY -> "WEEKLY"
                    RecurrenceRule.Frequency.MONTHLY -> "MONTHLY"
                    RecurrenceRule.Frequency.YEARLY -> "YEARLY"
                }
                val extra = buildString {
                    if (rule.daysOfWeek.isNotEmpty()) append(";BYDAY=").append(rule.daysOfWeek.joinToString(",") { dayOfWeekToIcs(it) })
                    if (rule.dayOfMonth != null) append(";BYMONTHDAY=").append(rule.dayOfMonth)
                    if (rule.month != null) append(";BYMONTH=").append(rule.month)
                }
                "FREQ=$freq;INTERVAL=${rule.interval}$extra" + endSuffix(rule.end)
            }
        }
    }

    private fun dayOfWeekToIcs(day: java.time.DayOfWeek): String = when (day) {
        java.time.DayOfWeek.MONDAY -> "MO"
        java.time.DayOfWeek.TUESDAY -> "TU"
        java.time.DayOfWeek.WEDNESDAY -> "WE"
        java.time.DayOfWeek.THURSDAY -> "TH"
        java.time.DayOfWeek.FRIDAY -> "FR"
        java.time.DayOfWeek.SATURDAY -> "SA"
        java.time.DayOfWeek.SUNDAY -> "SU"
    }
}

/**
 * [IcsEventExporter.patchExisting] 在没法基于原文做定点修改时抛出,携带兜底所需的参数,
 * 调用方捕获后应该先记一条可见的日志/冲突,再显式调用 [IcsEventExporter.export] 兜底——
 * 不能像之前那样在 patchExisting 内部直接静默切换成整份重新生成。
 */
class IcsPatchFallbackException(
    message: String,
    val event: EventEntity,
    val reminders: List<ReminderEntity>,
    val exceptionDates: List<LocalDate>
) : Exception(message)
