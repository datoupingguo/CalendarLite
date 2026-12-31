package com.example.calendarlite.recurrence

import org.junit.Assert.assertEquals
import org.junit.Test
import java.time.DayOfWeek
import java.time.LocalDate

/**
 * 针对需求文档第5节"硬性正确性"的单元测试:
 * - 每月31日跨小月不漂移
 * - 每年2月29日同理
 * - EXDATE 例外日期生效
 *
 * 这些测试目前只跑过了本文件内的纯 Kotlin 逻辑(用等价的 Python 原型先验证过算法,
 * 见对话记录),尚未在真实 Android Studio / JVM 环境里执行 `./gradlew test`——
 * 这一步需要在接手的开发环境里跑,目前状态是"未测",不代表已经验证通过。
 */
class RecurrenceEngineTest {

    @Test
    fun `每月31日跨小月不漂移`() {
        val rule = RecurrenceRule.MonthlyByDayOfMonth(day = 31)
        val start = LocalDate.of(2026, 1, 31)
        val result = expandRecurrence(
            rule = rule,
            startDate = start,
            rangeStart = LocalDate.of(2026, 1, 1),
            rangeEnd = LocalDate.of(2026, 4, 30)
        )
        // 期望:1月31日、3月31日 两次发生;2月、4月没有31日,跳过,不漂移到月初
        assertEquals(
            listOf(LocalDate.of(2026, 1, 31), LocalDate.of(2026, 3, 31)),
            result
        )
    }

    @Test
    fun `每年2月29日仅闰年发生`() {
        val rule = RecurrenceRule.Yearly(month = 2, day = 29)
        val start = LocalDate.of(2024, 2, 29)
        val result = expandRecurrence(
            rule = rule,
            startDate = start,
            rangeStart = LocalDate.of(2024, 1, 1),
            rangeEnd = LocalDate.of(2029, 12, 31)
        )
        // 期望:只有 2024、2028 这两个闰年发生,2025/2026/2027/2029 跳过
        assertEquals(
            listOf(LocalDate.of(2024, 2, 29), LocalDate.of(2028, 2, 29)),
            result
        )
    }

    @Test
    fun `EXDATE 例外日期必须生效`() {
        val rule = RecurrenceRule.Weekly(daysOfWeek = setOf(DayOfWeek.WEDNESDAY))
        val start = LocalDate.of(2026, 1, 7) // 周三
        val exceptions = setOf(LocalDate.of(2026, 1, 21)) // 排除其中一次
        val result = expandRecurrence(
            rule = rule,
            startDate = start,
            rangeStart = LocalDate.of(2026, 1, 1),
            rangeEnd = LocalDate.of(2026, 1, 31),
            exceptions = exceptions
        )
        assertEquals(
            listOf(
                LocalDate.of(2026, 1, 7),
                LocalDate.of(2026, 1, 14),
                // 1月21日被 EXDATE 排除
                LocalDate.of(2026, 1, 28)
            ),
            result
        )
    }

    @Test
    fun `每月最后一个周三`() {
        val rule = RecurrenceRule.MonthlyLastWeekday(dayOfWeek = DayOfWeek.WEDNESDAY)
        val start = LocalDate.of(2026, 1, 1)
        val result = expandRecurrence(
            rule = rule,
            startDate = start,
            rangeStart = LocalDate.of(2026, 1, 1),
            rangeEnd = LocalDate.of(2026, 3, 31)
        )
        assertEquals(
            listOf(
                LocalDate.of(2026, 1, 28),
                LocalDate.of(2026, 2, 25),
                LocalDate.of(2026, 3, 25)
            ),
            result
        )
    }

    @Test
    fun `自定义每N月按天不漂移`() {
        val rule = RecurrenceRule.Custom(
            frequency = RecurrenceRule.Frequency.MONTHLY,
            interval = 2
        )
        val start = LocalDate.of(2026, 1, 31)
        val result = expandRecurrence(
            rule = rule,
            startDate = start,
            rangeStart = LocalDate.of(2026, 1, 1),
            rangeEnd = LocalDate.of(2026, 12, 31)
        )
        // 每2个月: 1月31日, 3月31日, 5月31日, 7月31日, 9月(无31日,跳过?实际9月有31天)
        // 9月有31天 -> 9月31日不存在? 9月是30天,跳过;11月有30天,跳过
        assertEquals(
            listOf(
                LocalDate.of(2026, 1, 31),
                LocalDate.of(2026, 3, 31),
                LocalDate.of(2026, 5, 31),
                LocalDate.of(2026, 7, 31)
                // 9月、11月没有31日,跳过
            ),
            result
        )
    }
}
