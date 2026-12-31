package com.example.calendarlite.recurrence

import com.example.calendarlite.data.EventEntity
import com.example.calendarlite.data.RecurrenceEndType
import com.example.calendarlite.data.RecurrenceType
import java.time.DayOfWeek
import java.time.LocalDateTime

/**
 * EventEntity 里拍平存储的重复规则字段 <-> recurrence.RecurrenceRule 密封类 之间的互转。
 * 拆成单独文件是因为两边分别属于 data 层和 recurrence 层,避免这两层互相持有对方的持久化细节。
 *
 * 同行审查(A1/A7/C1)修复记录:
 * - [toEntityFields] 原来是 EditEventViewModel 里的私有函数,只有编辑页在用;
 *   CalDAV 拉取落库时完全没调用任何反向映射,导致服务器的重复规则被拉取后直接丢失
 *   (A1)。现在把它提到这里做成公开函数,编辑页和同步模块共用同一套转换逻辑。
 * - CUSTOM_WEEKLY/CUSTOM_MONTHLY/CUSTOM_YEARLY 原来只存 frequency+interval,
 *   现在把 recurrenceDaysOfWeek/recurrenceDayOfMonth/recurrenceMonth 也接上,
 *   配合 RecurrenceRule.Custom 新增的字段,不再丢失"每2周的周一、三"
 *   "每2月15日""每2年"这类规则里的具体日期信息。
 */
object RecurrenceRuleMapper {

    fun fromEntity(event: EventEntity): RecurrenceRule {
        val end = when (event.recurrenceEndType) {
            RecurrenceEndType.NEVER -> RecurrenceEnd.Never
            RecurrenceEndType.UNTIL_DATE -> RecurrenceEnd.Until(
                event.recurrenceEndDate?.toLocalDate()
                    ?: error("recurrenceEndType=UNTIL_DATE 但 recurrenceEndDate 为空,数据不一致")
            )
            RecurrenceEndType.COUNT -> RecurrenceEnd.Count(
                event.recurrenceEndCount ?: error("recurrenceEndType=COUNT 但 recurrenceEndCount 为空,数据不一致")
            )
        }

        return when (event.recurrenceType) {
            RecurrenceType.NONE -> RecurrenceRule.None
            RecurrenceType.DAILY -> RecurrenceRule.Daily(end)
            RecurrenceType.WEEKDAYS -> RecurrenceRule.Weekdays(end)
            RecurrenceType.WEEKLY -> RecurrenceRule.Weekly(parseDaysOfWeek(event.recurrenceDaysOfWeek), end)
            RecurrenceType.MONTHLY_LAST_WEEKDAY -> RecurrenceRule.MonthlyLastWeekday(
                dayOfWeek = parseDaysOfWeek(event.recurrenceDaysOfWeek).firstOrNull()
                    ?: error("MONTHLY_LAST_WEEKDAY 缺少 recurrenceDaysOfWeek"),
                end = end
            )
            RecurrenceType.MONTHLY_BY_DAY -> RecurrenceRule.MonthlyByDayOfMonth(
                day = event.recurrenceDayOfMonth ?: event.startDateTime.dayOfMonth,
                end = end
            )
            RecurrenceType.YEARLY -> RecurrenceRule.Yearly(
                month = event.recurrenceMonth ?: event.startDateTime.monthValue,
                day = event.recurrenceDayOfMonth ?: event.startDateTime.dayOfMonth,
                end = end
            )
            RecurrenceType.CUSTOM_DAILY -> RecurrenceRule.Custom(
                RecurrenceRule.Frequency.DAILY, event.recurrenceInterval, end
            )
            RecurrenceType.CUSTOM_WEEKLY -> RecurrenceRule.Custom(
                frequency = RecurrenceRule.Frequency.WEEKLY,
                interval = event.recurrenceInterval,
                end = end,
                daysOfWeek = parseDaysOfWeek(event.recurrenceDaysOfWeek)
            )
            RecurrenceType.CUSTOM_MONTHLY -> RecurrenceRule.Custom(
                frequency = RecurrenceRule.Frequency.MONTHLY,
                interval = event.recurrenceInterval,
                end = end,
                dayOfMonth = event.recurrenceDayOfMonth
            )
            RecurrenceType.CUSTOM_YEARLY -> RecurrenceRule.Custom(
                frequency = RecurrenceRule.Frequency.YEARLY,
                interval = event.recurrenceInterval,
                end = end,
                dayOfMonth = event.recurrenceDayOfMonth,
                month = event.recurrenceMonth
            )
        }
    }

    /** 持久化字段的中间结构,[toEntityFields] 的返回值,调用方把这些值 copy 进 EventEntity。 */
    data class RecurrenceEntityFields(
        val type: RecurrenceType,
        val interval: Int,
        val dayOfMonth: Int?,
        val month: Int?,
        val daysOfWeek: String?,
        val endType: RecurrenceEndType,
        val endDate: LocalDateTime?,
        val endCount: Int?
    )

    fun toEntityFields(rule: RecurrenceRule): RecurrenceEntityFields {
        fun endFields(end: RecurrenceEnd): Triple<RecurrenceEndType, LocalDateTime?, Int?> = when (end) {
            is RecurrenceEnd.Never -> Triple(RecurrenceEndType.NEVER, null, null)
            is RecurrenceEnd.Until -> Triple(RecurrenceEndType.UNTIL_DATE, end.date.atStartOfDay(), null)
            is RecurrenceEnd.Count -> Triple(RecurrenceEndType.COUNT, null, end.times)
        }

        return when (rule) {
            is RecurrenceRule.None ->
                RecurrenceEntityFields(RecurrenceType.NONE, 1, null, null, null, RecurrenceEndType.NEVER, null, null)
            is RecurrenceRule.Daily -> endFields(rule.end).let { (t, d, c) ->
                RecurrenceEntityFields(RecurrenceType.DAILY, 1, null, null, null, t, d, c)
            }
            is RecurrenceRule.Weekdays -> endFields(rule.end).let { (t, d, c) ->
                RecurrenceEntityFields(RecurrenceType.WEEKDAYS, 1, null, null, null, t, d, c)
            }
            is RecurrenceRule.Weekly -> endFields(rule.end).let { (t, d, c) ->
                RecurrenceEntityFields(
                    RecurrenceType.WEEKLY, 1, null, null,
                    rule.daysOfWeek.joinToString(",") { it.value.toString() }, t, d, c
                )
            }
            is RecurrenceRule.MonthlyLastWeekday -> endFields(rule.end).let { (t, d, c) ->
                RecurrenceEntityFields(RecurrenceType.MONTHLY_LAST_WEEKDAY, 1, null, null, rule.dayOfWeek.value.toString(), t, d, c)
            }
            is RecurrenceRule.MonthlyByDayOfMonth -> endFields(rule.end).let { (t, d, c) ->
                RecurrenceEntityFields(RecurrenceType.MONTHLY_BY_DAY, 1, rule.day, null, null, t, d, c)
            }
            is RecurrenceRule.Yearly -> endFields(rule.end).let { (t, d, c) ->
                RecurrenceEntityFields(RecurrenceType.YEARLY, 1, rule.day, rule.month, null, t, d, c)
            }
            is RecurrenceRule.Custom -> endFields(rule.end).let { (t, d, c) ->
                val type = when (rule.frequency) {
                    RecurrenceRule.Frequency.DAILY -> RecurrenceType.CUSTOM_DAILY
                    RecurrenceRule.Frequency.WEEKLY -> RecurrenceType.CUSTOM_WEEKLY
                    RecurrenceRule.Frequency.MONTHLY -> RecurrenceType.CUSTOM_MONTHLY
                    RecurrenceRule.Frequency.YEARLY -> RecurrenceType.CUSTOM_YEARLY
                }
                RecurrenceEntityFields(
                    type = type,
                    interval = rule.interval,
                    dayOfMonth = rule.dayOfMonth,
                    month = rule.month,
                    daysOfWeek = rule.daysOfWeek.takeIf { it.isNotEmpty() }?.joinToString(",") { it.value.toString() },
                    endType = t, endDate = d, endCount = c
                )
            }
        }
    }

    private fun parseDaysOfWeek(stored: String?): Set<DayOfWeek> {
        if (stored.isNullOrBlank()) return emptySet()
        return stored.split(",")
            .mapNotNull { it.trim().toIntOrNull() }
            .map { DayOfWeek.of(it) }
            .toSet()
    }
}
