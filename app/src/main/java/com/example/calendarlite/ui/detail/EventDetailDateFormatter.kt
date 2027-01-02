package com.example.calendarlite.ui.detail

import java.time.LocalDate
import java.time.LocalDateTime
import java.time.format.DateTimeFormatter

/**
 * 事件详情弹层顶部的相对日期+时间文案,对应截图里"明天 上午8:59至9:20"这种格式。
 *
 * 【未验证】"今天/明天/后天"之外更远的日期具体怎么表述(比如直接显示"12月5日"还是
 * "周五"),截图样本没有覆盖到那么远的日期,这里按常见做法猜了一个合理默认,
 * 不是对照过截图的确定结论。
 */
object EventDetailDateFormatter {

    private val timeFormatter = DateTimeFormatter.ofPattern("ahh:mm", java.util.Locale.CHINA)
    private val monthDayFormatter = DateTimeFormatter.ofPattern("M月d日")

    fun formatRelativeDateTimeRange(occurrenceStart: LocalDateTime, occurrenceEnd: LocalDateTime, isAllDay: Boolean): String {
        val dayLabel = relativeDayLabel(occurrenceStart.toLocalDate())
        if (isAllDay) return dayLabel

        val startTime = occurrenceStart.toLocalTime().format(timeFormatter).replace("AM", "上午").replace("PM", "下午")
        val endTime = occurrenceEnd.toLocalTime().format(timeFormatter).replace("AM", "上午").replace("PM", "下午")
        return "$dayLabel ${startTime}至${endTime}"
    }

    private fun relativeDayLabel(date: LocalDate): String {
        val today = LocalDate.now()
        return when (date) {
            today -> "今天"
            today.plusDays(1) -> "明天"
            today.plusDays(2) -> "后天"
            today.minusDays(1) -> "昨天"
            else -> date.format(monthDayFormatter)
        }
    }
}
