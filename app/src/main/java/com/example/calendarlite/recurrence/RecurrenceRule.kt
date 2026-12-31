package com.example.calendarlite.recurrence

import java.time.DayOfWeek
import java.time.LocalDate
import java.time.YearMonth

/**
 * 重复规则展开引擎。
 *
 * 硬性正确性要求(来自需求文档第5节):
 * 1. 每月 31 日这类规则跨小月不漂移 —— 当月没有这一天就跳过该次发生,
 *    不允许顺移到下个月初(例:1月31日 -> 2月不发生 -> 3月31日)。
 * 2. 每年 2月29日同理,非闰年跳过,不漂移到3月1日。
 * 3. EXDATE 例外日期必须生效(从展开结果里剔除)。
 *
 * 本文件不依赖任何第三方日历库,只用 java.time 标准库,
 * 保证行为完全在我们自己的控制之下、可单元测试。
 */

/** 重复的结束条件。 */
sealed class RecurrenceEnd {
    /** 永不结束。 */
    object Never : RecurrenceEnd()

    /** 到某个日期为止(含当天)。 */
    data class Until(val date: LocalDate) : RecurrenceEnd()

    /** 重复指定次数后结束(第一次发生也算一次)。 */
    data class Count(val times: Int) : RecurrenceEnd()
}

/** 重复规则。 */
sealed class RecurrenceRule {

    /** 一次性活动,不重复。 */
    object None : RecurrenceRule()

    /** 每天。 */
    data class Daily(val end: RecurrenceEnd = RecurrenceEnd.Never) : RecurrenceRule()

    /** 周一至周五。 */
    data class Weekdays(val end: RecurrenceEnd = RecurrenceEnd.Never) : RecurrenceRule()

    /** 每周的某一天(可多选,比如每周二、四)。 */
    data class Weekly(
        val daysOfWeek: Set<DayOfWeek>,
        val end: RecurrenceEnd = RecurrenceEnd.Never
    ) : RecurrenceRule()

    /** 每月的"当月最后一个周 X"(例:每月最后一个周三)。 */
    data class MonthlyLastWeekday(
        val dayOfWeek: DayOfWeek,
        val end: RecurrenceEnd = RecurrenceEnd.Never
    ) : RecurrenceRule()

    /**
     * 每月的固定日期(例:每月30日)。
     * 当月没有这一天(如2月没有30日)则该月跳过,不漂移。
     */
    data class MonthlyByDayOfMonth(
        val day: Int,
        val end: RecurrenceEnd = RecurrenceEnd.Never
    ) : RecurrenceRule()

    /**
     * 每年的固定月日(例:每年12月30日,或每年2月29日)。
     * 当年没有这个日期(非闰年的2月29日)则该年跳过,不漂移。
     */
    data class Yearly(
        val month: Int,
        val day: Int,
        val end: RecurrenceEnd = RecurrenceEnd.Never
    ) : RecurrenceRule()

    /**
     * 自定义:频率(天/周/月/年) + 间隔 N。
     * 月/年频率同样遵守"当期没有这一天就跳过,不漂移"的规则。
     *
     * 同行审查(C1/A7)指出:原版本只有 frequency+interval,导致
     * "WEEKLY;INTERVAL=2;BYDAY=MO,WE"丢失具体星期、"MONTHLY;INTERVAL=2;BYMONTHDAY=15"
     * 丢失具体日期、"YEARLY;INTERVAL=2"直接不支持。这里补上可选的
     * daysOfWeek(自定义每周用)、dayOfMonth+month(自定义每月/每年用),
     * 不设置时保持原来"仅按频率+间隔步进"的简单行为,不强制要求全部场景都填。
     */
    data class Custom(
        val frequency: Frequency,
        val interval: Int,
        val end: RecurrenceEnd = RecurrenceEnd.Never,
        val daysOfWeek: Set<DayOfWeek> = emptySet(),
        val dayOfMonth: Int? = null,
        val month: Int? = null
    ) : RecurrenceRule()

    enum class Frequency { DAILY, WEEKLY, MONTHLY, YEARLY }
}

/**
 * 展开指定规则在 [rangeStart, rangeEnd] 闭区间内的所有发生日期。
 *
 * @param rule 重复规则
 * @param startDate 事件的起始日期(第一次发生)
 * @param rangeStart 查询范围开始(含)
 * @param rangeEnd 查询范围结束(含)
 * @param exceptions 例外日期集合(对应 ICS 的 EXDATE),这些日期即使命中规则也不展开
 */
fun expandRecurrence(
    rule: RecurrenceRule,
    startDate: LocalDate,
    rangeStart: LocalDate,
    rangeEnd: LocalDate,
    exceptions: Set<LocalDate> = emptySet()
): List<LocalDate> {
    if (rangeEnd.isBefore(rangeStart)) return emptyList()

    val raw: List<LocalDate> = when (rule) {
        is RecurrenceRule.None -> listOf(startDate).filter { it in rangeStart..rangeEnd }

        is RecurrenceRule.Daily ->
            expandByCount(startDate, rangeStart, rangeEnd, rule.end) { d, _ -> d.plusDays(1) }

        is RecurrenceRule.Weekdays ->
            expandByPredicateDaily(startDate, rangeStart, rangeEnd, rule.end) { d ->
                d.dayOfWeek != DayOfWeek.SATURDAY && d.dayOfWeek != DayOfWeek.SUNDAY
            }

        is RecurrenceRule.Weekly ->
            expandByPredicateDaily(startDate, rangeStart, rangeEnd, rule.end) { d ->
                d.dayOfWeek in rule.daysOfWeek
            }

        is RecurrenceRule.MonthlyLastWeekday ->
            expandMonthly(startDate, rangeStart, rangeEnd, rule.end) { ym ->
                lastWeekdayOfMonth(ym, rule.dayOfWeek)
            }

        is RecurrenceRule.MonthlyByDayOfMonth ->
            expandMonthly(startDate, rangeStart, rangeEnd, rule.end) { ym ->
                monthlyDayNoRollover(ym, rule.day)
            }

        is RecurrenceRule.Yearly ->
            expandYearly(startDate, rangeStart, rangeEnd, rule.end) { year ->
                yearlyDateNoRollover(year, rule.month, rule.day)
            }

        is RecurrenceRule.Custom -> when (rule.frequency) {
            RecurrenceRule.Frequency.DAILY ->
                expandByCount(startDate, rangeStart, rangeEnd, rule.end) { d, _ ->
                    d.plusDays(rule.interval.toLong())
                }
            RecurrenceRule.Frequency.WEEKLY ->
                if (rule.daysOfWeek.isEmpty()) {
                    expandByCount(startDate, rangeStart, rangeEnd, rule.end) { d, _ ->
                        d.plusWeeks(rule.interval.toLong())
                    }
                } else {
                    expandWeeklyIntervalWithDays(startDate, rangeStart, rangeEnd, rule.end, rule.interval, rule.daysOfWeek)
                }
            RecurrenceRule.Frequency.MONTHLY ->
                expandMonthlyWithInterval(
                    startDate, rangeStart, rangeEnd, rule.end, rule.interval
                ) { ym -> monthlyDayNoRollover(ym, rule.dayOfMonth ?: startDate.dayOfMonth) }
            RecurrenceRule.Frequency.YEARLY ->
                expandYearlyWithInterval(
                    startDate, rangeStart, rangeEnd, rule.end, rule.interval
                ) { year -> yearlyDateNoRollover(year, rule.month ?: startDate.monthValue, rule.dayOfMonth ?: startDate.dayOfMonth) }
        }
    }

    return raw.filter { it !in exceptions }
}

/**
 * 自定义"每 N 周的星期 X、Y..."展开:以 startDate 所在周的周一为第0周基准,
 * 只有"(该日期所在周 - 基准周) 能被 interval 整除"的那些周才生效,
 * 周内再按 daysOfWeek 筛选具体哪几天。
 */
private fun expandWeeklyIntervalWithDays(
    startDate: LocalDate,
    rangeStart: LocalDate,
    rangeEnd: LocalDate,
    end: RecurrenceEnd,
    interval: Int,
    daysOfWeek: Set<DayOfWeek>
): List<LocalDate> {
    val results = mutableListOf<LocalDate>()
    val baseWeekMonday = startDate.minusDays((startDate.dayOfWeek.value - 1).toLong())
    var occurrenceIndex = 0
    val hardStop = when (end) {
        is RecurrenceEnd.Until -> minOf(rangeEnd, end.date)
        else -> rangeEnd
    }
    var current = startDate
    while (!current.isAfter(hardStop)) {
        if (current.dayOfWeek in daysOfWeek) {
            val mondayOfCurrentWeek = current.minusDays((current.dayOfWeek.value - 1).toLong())
            val weeksSinceBase = java.time.temporal.ChronoUnit.WEEKS.between(baseWeekMonday, mondayOfCurrentWeek)
            if (weeksSinceBase % interval == 0L) {
                occurrenceIndex++
                if (end is RecurrenceEnd.Count && occurrenceIndex > end.times) break
                if (!current.isBefore(rangeStart) && !current.isBefore(startDate)) {
                    results.add(current)
                }
            }
        }
        current = current.plusDays(1)
    }
    return results
}

// ---- 内部实现 ----

/** 按"上一次发生 -> 下一次发生"的步进函数展开,直到超出范围或达到结束条件。 */
private fun expandByCount(
    startDate: LocalDate,
    rangeStart: LocalDate,
    rangeEnd: LocalDate,
    end: RecurrenceEnd,
    step: (LocalDate, Int) -> LocalDate
): List<LocalDate> {
    val results = mutableListOf<LocalDate>()
    var current = startDate
    var occurrenceIndex = 1 // 第一次发生算第1次
    while (!current.isAfter(rangeEnd)) {
        if (end is RecurrenceEnd.Until && current.isAfter(end.date)) break
        if (end is RecurrenceEnd.Count && occurrenceIndex > end.times) break

        if (!current.isBefore(rangeStart)) results.add(current)

        current = step(current, occurrenceIndex)
        occurrenceIndex++

        // 结束条件已经在下一轮循环头部检查,这里只做保险熔断,避免死循环
        if (occurrenceIndex > 100_000) break
    }
    return results
}

/** 按"每天判断是否命中"的方式展开(用于每周几 / 工作日这种以天为粒度判断的规则)。 */
private fun expandByPredicateDaily(
    startDate: LocalDate,
    rangeStart: LocalDate,
    rangeEnd: LocalDate,
    end: RecurrenceEnd,
    predicate: (LocalDate) -> Boolean
): List<LocalDate> {
    val results = mutableListOf<LocalDate>()
    var occurrenceIndex = 0
    var current = startDate
    val hardStop = when (end) {
        is RecurrenceEnd.Until -> minOf(rangeEnd, end.date)
        else -> rangeEnd
    }
    while (!current.isAfter(hardStop)) {
        if (predicate(current)) {
            occurrenceIndex++
            if (end is RecurrenceEnd.Count && occurrenceIndex > end.times) break
            if (!current.isBefore(rangeStart) && !current.isBefore(startDate)) {
                results.add(current)
            }
        }
        current = current.plusDays(1)
    }
    return results
}

/** 按月展开:对范围内覆盖到的每个月,计算该月是否存在目标日期(不存在则跳过,不漂移)。 */
private fun expandMonthly(
    startDate: LocalDate,
    rangeStart: LocalDate,
    rangeEnd: LocalDate,
    end: RecurrenceEnd,
    resolve: (YearMonth) -> LocalDate?
): List<LocalDate> = expandMonthlyWithInterval(startDate, rangeStart, rangeEnd, end, 1, resolve)

private fun expandMonthlyWithInterval(
    startDate: LocalDate,
    rangeStart: LocalDate,
    rangeEnd: LocalDate,
    end: RecurrenceEnd,
    interval: Int,
    resolve: (YearMonth) -> LocalDate? = { ym -> monthlyDayNoRollover(ym, startDate.dayOfMonth) }
): List<LocalDate> {
    val results = mutableListOf<LocalDate>()
    var ym = YearMonth.from(startDate)
    var occurrenceIndex = 0
    var monthCount = 0
    val hardStopYm = YearMonth.from(rangeEnd).plusMonths(1) // 多算一个月兜底,下面逐一过滤
    while (!ym.isAfter(hardStopYm) && monthCount < 100_000) {
        val occurrence = resolve(ym)
        if (occurrence != null && !occurrence.isBefore(startDate)) {
            occurrenceIndex++
            val passesEnd = when (end) {
                is RecurrenceEnd.Never -> true
                is RecurrenceEnd.Until -> !occurrence.isAfter(end.date)
                is RecurrenceEnd.Count -> occurrenceIndex <= end.times
            }
            if (!passesEnd) break
            if (occurrence in rangeStart..rangeEnd) results.add(occurrence)
            if (occurrence.isAfter(rangeEnd)) break
        }
        ym = ym.plusMonths(interval.toLong())
        monthCount++
    }
    return results
}

private fun expandYearly(
    startDate: LocalDate,
    rangeStart: LocalDate,
    rangeEnd: LocalDate,
    end: RecurrenceEnd,
    resolve: (Int) -> LocalDate?
): List<LocalDate> = expandYearlyWithInterval(startDate, rangeStart, rangeEnd, end, 1, resolve)

private fun expandYearlyWithInterval(
    startDate: LocalDate,
    rangeStart: LocalDate,
    rangeEnd: LocalDate,
    end: RecurrenceEnd,
    interval: Int,
    resolve: (Int) -> LocalDate? = { year -> yearlyDateNoRollover(year, startDate.monthValue, startDate.dayOfMonth) }
): List<LocalDate> {
    val results = mutableListOf<LocalDate>()
    var year = startDate.year
    var occurrenceIndex = 0
    var yearCount = 0
    while (year <= rangeEnd.year + 1 && yearCount < 100_000) {
        val occurrence = resolve(year)
        if (occurrence != null && !occurrence.isBefore(startDate)) {
            occurrenceIndex++
            val passesEnd = when (end) {
                is RecurrenceEnd.Never -> true
                is RecurrenceEnd.Until -> !occurrence.isAfter(end.date)
                is RecurrenceEnd.Count -> occurrenceIndex <= end.times
            }
            if (!passesEnd) break
            if (occurrence in rangeStart..rangeEnd) results.add(occurrence)
        }
        year += interval
        yearCount++
    }
    return results
}

/** 当月固定日期,不存在(如2月30日)则返回 null,调用方据此跳过该月,不漂移。 */
internal fun monthlyDayNoRollover(ym: YearMonth, day: Int): LocalDate? {
    if (day < 1 || day > ym.lengthOfMonth()) return null
    return ym.atDay(day)
}

/** 当年固定月日,不存在(如非闰年2月29日)则返回 null,调用方据此跳过该年,不漂移。 */
internal fun yearlyDateNoRollover(year: Int, month: Int, day: Int): LocalDate? {
    val ym = YearMonth.of(year, month)
    if (day < 1 || day > ym.lengthOfMonth()) return null
    return ym.atDay(day)
}

/** 某个月里最后一个指定星期几。 */
internal fun lastWeekdayOfMonth(ym: YearMonth, dayOfWeek: DayOfWeek): LocalDate {
    var d = ym.atEndOfMonth()
    while (d.dayOfWeek != dayOfWeek) {
        d = d.minusDays(1)
    }
    return d
}
