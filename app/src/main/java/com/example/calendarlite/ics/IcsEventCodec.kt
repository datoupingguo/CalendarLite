package com.example.calendarlite.ics

import com.example.calendarlite.recurrence.RecurrenceEnd
import com.example.calendarlite.recurrence.RecurrenceRule
import java.time.DayOfWeek
import java.time.LocalDate
import java.time.LocalDateTime
import java.time.ZoneId
import java.time.ZoneOffset
import java.time.format.DateTimeFormatter

/**
 * 从一组顶层组件(通常是一个 VCALENDAR)里按 UID 分组 VEVENT,
 * 并区分"可以安全映射成结构化数据、可编辑"和"包含我们目前模型支持不了的东西、
 * 只能原样保留、禁止通过界面编辑"两类。
 *
 * 硬性要求对应(需求文档第5.1节):
 * "做不到完整保留的字段,要么原样保留原始 ICS,要么明确拒绝编辑并告知用户,不许静默丢弃。"
 *
 * 转入"原样保留、禁止编辑"分支的情况:
 * - 同一个 UID 下出现 RECURRENCE-ID 覆盖实例。
 * - RRULE 里出现本解析器识别不了的 FREQ 或组合。
 * - VALARM 的 TRIGGER 解析不出来,或是我们不支持的"事件之后"触发(同行审查 A7 修复:
 *   之前这种情况会静默丢掉这一条提醒而不是拒绝整条事件,违反"不许静默丢数据")。
 *
 * 同行审查 A7 修复记录:
 * - [parseDateTime] 原来统一 removeSuffix("Z") 再按本地时间解析,UTC 时间被错误当成
 *   Asia/Shanghai 本地时间,偏差正好是8小时。现在正确区分 UTC(Z 后缀)、带 TZID、
 *   浮动时间(都没有)三种情况。
 * - UNTIL 原来固定按纯日期格式解析,遇到 `UNTIL=20261231T235959Z` 这种标准形式会直接
 *   抛异常导致整条事件被跳过。现在 [parseUntilToLocalDate] 同时支持两种格式。
 * - INTERVAL>1 的 WEEKLY/MONTHLY/YEARLY 规则以前会丢失具体星期/日期/月份信息,
 *   现在用 RecurrenceRule.Custom 新增的 daysOfWeek/dayOfMonth/month 字段承载。
 * - DAILY 规则里出现 BYDAY(用来限制"每天"规则只在特定星期几发生)以前被直接忽略,
 *   现在按策略转入"不支持,原样保留",不假装支持。
 */
object IcsEventCodec {

    data class ImportedEvent(
        val uid: String,
        val title: String,
        val isAllDay: Boolean,
        val start: LocalDateTime,
        val end: LocalDateTime,
        val timeZoneId: String,
        val location: String,
        val note: String,
        val recurrenceRule: RecurrenceRule,
        val exceptionDates: Set<LocalDate>,
        val alarmReminderEnabled: Boolean,
        val reminderOffsetsMinutes: List<Int>,
        /** 保留这个事件对应的原始 IcsComponent,导出时没被改过的属性可以原样复用。 */
        val sourceComponent: IcsComponent
    )

    data class RawPreservedGroup(
        val uid: String,
        val components: List<IcsComponent>,
        val reason: String
    )

    data class ImportResult(
        val editableEvents: List<ImportedEvent>,
        val rawPreservedGroups: List<RawPreservedGroup>
    )

    private val DATE_FORMAT = DateTimeFormatter.ofPattern("yyyyMMdd")
    private val DATE_TIME_FORMAT = DateTimeFormatter.ofPattern("yyyyMMdd'T'HHmmss")

    /** 本项目目前只正式支持 Asia/Shanghai 作为具名时区;没有 TZID 且不是 UTC 的"浮动时间"默认按这个时区处理。 */
    private const val DEFAULT_ZONE_ID = "Asia/Shanghai"

    fun import(icsText: String): ImportResult {
        val topLevel = IcsParser.parse(icsText)
        val calendar = topLevel.firstOrNull { it.name == "VCALENDAR" }
            ?: error("ICS 内容里没有找到 VCALENDAR,无法导入")

        val eventsByUid = calendar.childrenNamed("VEVENT").groupBy {
            it.firstProperty("UID")?.value ?: error("VEVENT 缺少 UID,无法按事件分组")
        }

        val editable = mutableListOf<ImportedEvent>()
        val rawPreserved = mutableListOf<RawPreservedGroup>()

        for ((uid, components) in eventsByUid) {
            val hasOverride = components.any { it.firstProperty("RECURRENCE-ID") != null }
            if (hasOverride) {
                rawPreserved.add(
                    RawPreservedGroup(
                        uid = uid,
                        components = components,
                        reason = "包含 RECURRENCE-ID 覆盖实例,当前数据模型不支持单次修改重复事件,原样保留不可编辑"
                    )
                )
                continue
            }

            val component = components.single() // 走到这里说明没有 RECURRENCE-ID,一个 UID 应该只有一个 VEVENT
            try {
                editable.add(mapComponentToImportedEvent(uid, component))
            } catch (e: UnsupportedIcsFeatureException) {
                rawPreserved.add(RawPreservedGroup(uid, components, e.message ?: "存在当前不支持解析的字段"))
            }
        }

        return ImportResult(editable, rawPreserved)
    }

    private fun mapComponentToImportedEvent(uid: String, component: IcsComponent): ImportedEvent {
        val summary = component.firstProperty("SUMMARY")?.value ?: ""
        val dtStartProp = component.firstProperty("DTSTART")
            ?: throw UnsupportedIcsFeatureException("缺少 DTSTART")
        val dtEndProp = component.firstProperty("DTEND")

        val isAllDay = dtStartProp.params["VALUE"] == "DATE"
        val (start, resolvedZoneId) = parseDateTimeWithZone(dtStartProp.value, dtStartProp.params["TZID"], isAllDay)
        val end = dtEndProp?.let { parseDateTimeWithZone(it.value, it.params["TZID"], isAllDay).first } ?: start.plusHours(1)

        val location = component.firstProperty("LOCATION")?.value ?: ""
        val note = component.firstProperty("DESCRIPTION")?.value ?: ""

        val exceptionDates = component.allProperties("EXDATE").flatMap { prop ->
            prop.value.split(",").map { parseDateTimeWithZone(it.trim(), prop.params["TZID"], isAllDay).first.toLocalDate() }
        }.toSet()

        val rrule = component.firstProperty("RRULE")
        val recurrenceRule = if (rrule != null) {
            parseRRule(rrule.value)
        } else {
            RecurrenceRule.None
        }

        val alarmReminderEnabled = component.firstProperty(IcsConstants.X_ALARM_REMINDER)
            ?.value?.equals("TRUE", ignoreCase = true) ?: false

        // A7:不再用 mapNotNull 静默丢弃解析不了的提醒——任何一条 VALARM 解析不出来,
        // 整个事件都转入"原样保留"分支,不许丢数据。
        val reminderOffsets = component.childrenNamed("VALARM").map { valarm ->
            parseTriggerToMinutesStrict(valarm.firstProperty("TRIGGER")?.value)
                ?: throw UnsupportedIcsFeatureException(
                    "VALARM 的 TRIGGER 无法解析或是当前不支持的类型(比如事件之后触发): " +
                        "${valarm.firstProperty("TRIGGER")?.value}"
                )
        }

        return ImportedEvent(
            uid = uid,
            title = summary,
            isAllDay = isAllDay,
            start = start,
            end = end,
            timeZoneId = resolvedZoneId,
            location = location,
            note = note,
            recurrenceRule = recurrenceRule,
            exceptionDates = exceptionDates,
            alarmReminderEnabled = alarmReminderEnabled,
            reminderOffsetsMinutes = reminderOffsets,
            sourceComponent = component
        )
    }

    /**
     * 解析日期时间并正确区分三种情况,返回 (本地墙钟时间, 对应的时区ID)。
     * - 以 "Z" 结尾:UTC 绝对时间,转换成 Asia/Shanghai 的墙钟时间存储(项目当前只正式支持
     *   这一个时区,统一换算成它而不是引入"UTC"这个额外的时区标识,减少后续处理分支)。
     * - 带 TZID 参数:按字面值做墙钟时间,时区就是 TZID 给的那个。
     * - 都没有(浮动时间):没有强制的时区语义,按项目默认时区 Asia/Shanghai 处理
     *   (这是一个记录在案的简化决定,不是疏漏)。
     */
    private fun parseDateTimeWithZone(value: String, tzid: String?, isAllDay: Boolean): Pair<LocalDateTime, String> {
        if (isAllDay) {
            return LocalDate.parse(value, DATE_FORMAT).atStartOfDay() to (tzid ?: DEFAULT_ZONE_ID)
        }
        return when {
            value.endsWith("Z") -> {
                val utc = LocalDateTime.parse(value.removeSuffix("Z"), DATE_TIME_FORMAT)
                val instant = utc.toInstant(ZoneOffset.UTC)
                val shanghaiLocal = LocalDateTime.ofInstant(instant, ZoneId.of(DEFAULT_ZONE_ID))
                shanghaiLocal to DEFAULT_ZONE_ID
            }
            tzid != null -> LocalDateTime.parse(value, DATE_TIME_FORMAT) to tzid
            else -> LocalDateTime.parse(value, DATE_TIME_FORMAT) to DEFAULT_ZONE_ID
        }
    }

    /** 保留旧签名给内部少数只需要日期部分、且明确按本地墙钟语义处理的调用点(如 UNTIL)使用。 */
    private fun parseDateTime(value: String, isAllDay: Boolean): LocalDateTime {
        val clean = value.removeSuffix("Z")
        return if (isAllDay) {
            LocalDate.parse(clean, DATE_FORMAT).atStartOfDay()
        } else {
            LocalDateTime.parse(clean, DATE_TIME_FORMAT)
        }
    }

    /**
     * UNTIL 既可能是纯日期(yyyyMMdd),也可能是日期时间(yyyyMMdd'T'HHmmss,通常带 Z)。
     * 我们的 RecurrenceEnd.Until 只存到"日"的粒度,所以两种格式都解析出来后只取日期部分,
     * 不是精确到秒的截止时刻——这是记录在案的简化,不是 bug,因为重复规则展开本来就是
     * 按天为粒度判断"是否命中"。
     */
    private fun parseUntilToLocalDate(value: String): LocalDate {
        val clean = value.removeSuffix("Z")
        return if (clean.contains("T")) {
            LocalDateTime.parse(clean, DATE_TIME_FORMAT).toLocalDate()
        } else {
            LocalDate.parse(clean, DATE_FORMAT)
        }
    }

    /**
     * 解析 TRIGGER 为"提前多少分钟"。支持 ISO-8601 的多单位复合时长(比如 "-P1DT2H30M"),
     * 不再只支持单一单位。正数(事件发生之后触发,无前导"-")不是我们模型能表达的
     * "提前提醒",返回 null 让调用方把整条事件转入"原样保留"分支,而不是悄悄丢弃这条提醒
     * (A7 修复:原来的单一单位正则遇到复合时长或正数直接返回 null 并被 mapNotNull 吞掉)。
     */
    internal fun parseTriggerToMinutesStrict(trigger: String?): Int? {
        if (trigger == null) return null
        val upper = trigger.uppercase()
        val regex = Regex("""^([+-]?)P(?:(\d+)W)?(?:(\d+)D)?(?:T(?:(\d+)H)?(?:(\d+)M)?(?:(\d+)S)?)?$""")
        val match = regex.find(upper) ?: return null

        val sign = match.groupValues[1]
        val weeks = match.groupValues[2].toLongOrNull() ?: 0
        val days = match.groupValues[3].toLongOrNull() ?: 0
        val hours = match.groupValues[4].toLongOrNull() ?: 0
        val minutesPart = match.groupValues[5].toLongOrNull() ?: 0
        val seconds = match.groupValues[6].toLongOrNull() ?: 0

        // 第六轮复审修复:之前用 seconds / 60 整除直接截断非整分钟的秒数,
        // 比如 "-PT90S"(提前90秒)会被静默算成提前1分钟(90/60=1,余下的30秒丢了),
        // 看起来"能用"但其实偷偷改变了提醒时间。现在只要秒数不能整除60,
        // 就视为我们的分钟粒度模型表达不了,转入"不支持、原样保留",不再悄悄近似。
        if (seconds % 60 != 0L) return null

        val totalMinutes = weeks * 7 * 24 * 60 + days * 24 * 60 + hours * 60 + minutesPart + seconds / 60

        if (totalMinutes == 0L) return 0 // PT0S 等价于"开始时"
        if (sign != "-") return null // 没有负号 = 事件之后触发,我们的模型不支持,交给调用方按"不支持"处理
        return totalMinutes.toInt()
    }

    /**
     * 解析 RRULE 的一个常用子集:
     * FREQ=DAILY / WEEKLY(含 BYDAY) / MONTHLY(含 BYMONTHDAY 或 BYDAY+BYSETPOS=-1) / YEARLY(含 BYMONTH+BYMONTHDAY)。
     * 加上 INTERVAL / UNTIL / COUNT。INTERVAL>1 时用 RecurrenceRule.Custom 承载,
     * 并把 BYDAY/BYMONTHDAY/BYMONTH 这些具体信息也带进 Custom,不再丢失(A7 修复)。
     * 遇到不认识的组合(BYWEEKNO、BYYEARDAY 等少见字段,或 DAILY 配 BYDAY)抛
     * [UnsupportedIcsFeatureException],调用方据此把整个事件转入"原样保留"分支。
     */
    internal fun parseRRule(rruleValue: String): RecurrenceRule {
        val parts = rruleValue.split(";").associate {
            val kv = it.split("=", limit = 2)
            kv[0].uppercase() to kv.getOrElse(1) { "" }
        }

        val freq = parts["FREQ"] ?: throw UnsupportedIcsFeatureException("RRULE 缺少 FREQ")
        val interval = parts["INTERVAL"]?.toIntOrNull() ?: 1
        val end = when {
            parts.containsKey("UNTIL") -> RecurrenceEnd.Until(parseUntilToLocalDate(parts["UNTIL"]!!))
            parts.containsKey("COUNT") -> RecurrenceEnd.Count(parts["COUNT"]!!.toInt())
            else -> RecurrenceEnd.Never
        }

        // 第六轮复审修复:RFC 5545 里"每周从哪天算起"这个键的正确名字是 WKST,不是 BYWEEKSTART——
        // 之前写错了键名,等于这个检查从来没真正生效过(现实里的 ICS 文件不会出现
        // "BYWEEKSTART"这个不存在的键,所以永远不会命中拒绝分支)。
        val unsupportedKeys = setOf("BYWEEKNO", "BYYEARDAY", "BYSECOND", "BYMINUTE", "BYHOUR", "WKST")
        if (parts.keys.any { it in unsupportedKeys }) {
            throw UnsupportedIcsFeatureException("RRULE 包含暂不支持解析的字段: $rruleValue")
        }

        return when (freq) {
            "DAILY" -> {
                // A7:DAILY 配 BYDAY(用来限制只在特定星期几发生)不是我们模型能表达的,
                // 以前直接忽略 BYDAY、当成普通每天处理,现在明确拒绝、原样保留。
                if (parts.containsKey("BYDAY")) {
                    throw UnsupportedIcsFeatureException("DAILY 规则带 BYDAY 暂不支持: $rruleValue")
                }
                if (interval == 1) RecurrenceRule.Daily(end)
                else RecurrenceRule.Custom(RecurrenceRule.Frequency.DAILY, interval, end)
            }
            "WEEKLY" -> {
                // 第六轮复审修复:之前用 mapNotNull,BYDAY 里任何一个解析不出来的 token
                // 会被静默丢弃(比如 "MO,XX" 会悄悄变成只有周一),规则被悄悄改错而不自知。
                // 现在只要有一个 token 解析不出来,整条规则就拒绝、转入原样保留。
                val byDayTokens = parts["BYDAY"]?.split(",")
                val byDay = byDayTokens?.map {
                    icsDayToDayOfWeek(it) ?: throw UnsupportedIcsFeatureException("BYDAY 包含无法识别的星期: $it ($rruleValue)")
                }?.toSet()
                when {
                    byDay != null && byDay == setOf(DayOfWeek.MONDAY, DayOfWeek.TUESDAY, DayOfWeek.WEDNESDAY, DayOfWeek.THURSDAY, DayOfWeek.FRIDAY) && interval == 1 ->
                        RecurrenceRule.Weekdays(end)
                    byDay != null && interval == 1 -> RecurrenceRule.Weekly(byDay, end)
                    byDay != null -> RecurrenceRule.Custom(RecurrenceRule.Frequency.WEEKLY, interval, end, daysOfWeek = byDay)
                    else -> throw UnsupportedIcsFeatureException("WEEKLY 规则缺少 BYDAY: $rruleValue")
                }
            }
            "MONTHLY" -> {
                val byMonthDay = parts["BYMONTHDAY"]?.toIntOrNull()
                val bySetPos = parts["BYSETPOS"]
                val byDay = parts["BYDAY"]?.let {
                    icsDayToDayOfWeek(it.removePrefix("-1")) ?: throw UnsupportedIcsFeatureException("BYDAY 包含无法识别的星期: $it ($rruleValue)")
                }
                when {
                    byMonthDay != null && interval == 1 -> RecurrenceRule.MonthlyByDayOfMonth(byMonthDay, end)
                    byMonthDay != null -> RecurrenceRule.Custom(RecurrenceRule.Frequency.MONTHLY, interval, end, dayOfMonth = byMonthDay)
                    // 第六轮复审修复:之前这个分支没检查 interval,"每2个月的最后一个周一"
                    // (INTERVAL=2;BYDAY=-1MO;BYSETPOS=-1)会被悄悄当成"每月"处理,
                    // 规则被改错成更频繁的版本。interval>1 时转入 Custom 分支
                    // (目前 Custom 还没有"每月最后一个周X"这种组合的专门展开逻辑,
                    // 所以这里先拒绝、原样保留,不假装支持)。
                    bySetPos == "-1" && byDay != null && interval == 1 -> RecurrenceRule.MonthlyLastWeekday(byDay, end)
                    else -> throw UnsupportedIcsFeatureException("MONTHLY 规则组合暂不支持: $rruleValue")
                }
            }
            "YEARLY" -> {
                val month = parts["BYMONTH"]?.toIntOrNull()
                val day = parts["BYMONTHDAY"]?.toIntOrNull()
                when {
                    month != null && day != null && interval == 1 -> RecurrenceRule.Yearly(month, day, end)
                    month != null && day != null -> RecurrenceRule.Custom(RecurrenceRule.Frequency.YEARLY, interval, end, dayOfMonth = day, month = month)
                    else -> throw UnsupportedIcsFeatureException("YEARLY 规则缺少 BYMONTH/BYMONTHDAY: $rruleValue")
                }
            }
            else -> throw UnsupportedIcsFeatureException("不支持的 FREQ: $freq")
        }
    }

    private fun icsDayToDayOfWeek(code: String): DayOfWeek? = when (code.takeLast(2)) {
        "MO" -> DayOfWeek.MONDAY
        "TU" -> DayOfWeek.TUESDAY
        "WE" -> DayOfWeek.WEDNESDAY
        "TH" -> DayOfWeek.THURSDAY
        "FR" -> DayOfWeek.FRIDAY
        "SA" -> DayOfWeek.SATURDAY
        "SU" -> DayOfWeek.SUNDAY
        else -> null
    }
}

/** 遇到当前解析器/数据模型支持不了的 ICS 特性时抛出,调用方据此转入"原样保留、禁止编辑"分支。 */
class UnsupportedIcsFeatureException(message: String) : Exception(message)
