package com.example.calendarlite.ui.threeday

import android.content.Context
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.util.AttributeSet
import android.view.View
import com.example.calendarlite.ui.main.CalendarViewModel
import java.time.LocalDate
import java.time.LocalTime

/**
 * 三日视图的小时网格,自绘 View。
 *
 * 【依据截图】三列(每天一列)+ 小时横线 + 当前时间红线 + 事件色块;顶部全天事件横条
 * 没有在这个 View 里画,留给外层布局单独一行处理(因为全天事件数量不固定,
 * 用 RecyclerView 横向排列比在自绘 View 里画更合适)。
 *
 * 【未验证】具体的颜色数值、字号、间距都是估算,不是对照截图量出来的精确值;
 * 事件色块的圆角、阴影这类细节视觉也没有还原。颜色本身已经按 09-three-day.png 实测替换
 * (当前时间红线 #D33F2F、事件色块基准色 #3E3222),不再是随手写的占位色值。
 */
class ThreeDayGridView @JvmOverloads constructor(
    context: Context,
    attrs: AttributeSet? = null
) : View(context, attrs) {

    private var dates: List<LocalDate> = emptyList()
    private var occurrencesByDate: Map<LocalDate, List<CalendarViewModel.DayOccurrence>> = emptyMap()

    private val hourHeight = 120f // px,先用固定值,实际应该用 dp 换算,这里简化
    private val startHour = 0
    private val endHour = 24

    private val linePaint = Paint().apply { color = Color.LTGRAY; strokeWidth = 1f }
    private val textPaint = Paint().apply { color = Color.GRAY; textSize = 24f }
    private val eventPaint = Paint().apply { color = Color.parseColor("#3E3222") } // 09-three-day.png 实测的事件色块颜色
    private val nowLinePaint = Paint().apply { color = Color.parseColor("#D33F2F"); strokeWidth = 3f } // 同一张截图实测的当前时间线颜色

    fun submit(dates: List<LocalDate>, occurrencesByDate: Map<LocalDate, List<CalendarViewModel.DayOccurrence>>) {
        this.dates = dates
        this.occurrencesByDate = occurrencesByDate
        invalidate()
    }

    override fun onDraw(canvas: Canvas) {
        super.onDraw(canvas)
        if (dates.isEmpty()) return

        val hourLabelWidth = 80f
        val columnWidth = (width - hourLabelWidth) / dates.size

        // 画小时横线 + 小时数字
        for (hour in startHour..endHour) {
            val y = hour * hourHeight
            canvas.drawLine(hourLabelWidth, y, width.toFloat(), y, linePaint)
            if (hour < endHour) {
                canvas.drawText(String.format("%02d:00", hour), 8f, y + 24f, textPaint)
            }
        }

        // 画每列的事件色块
        dates.forEachIndexed { columnIndex, date ->
            val columnLeft = hourLabelWidth + columnIndex * columnWidth
            val dayEvents = occurrencesByDate[date].orEmpty().filter { !it.event.isAllDay }
            for (occurrence in dayEvents) {
                val startMinutes = occurrence.occurrenceStart.toLocalTime().toSecondOfDay() / 60f
                val durationMinutes = java.time.Duration.between(
                    occurrence.event.startDateTime, occurrence.event.endDateTime
                ).toMinutes().toFloat()
                val top = startMinutes / 60f * hourHeight
                val bottom = top + (durationMinutes / 60f * hourHeight)
                canvas.drawRect(columnLeft + 4, top, columnLeft + columnWidth - 4, bottom, eventPaint)
            }

            // 当前时间红线只画在"今天"那一列所在的整个宽度上
            if (date == LocalDate.now()) {
                val nowMinutes = LocalTime.now().toSecondOfDay() / 60f
                val y = nowMinutes / 60f * hourHeight
                canvas.drawLine(columnLeft, y, columnLeft + columnWidth, y, nowLinePaint)
            }
        }
    }

    override fun onMeasure(widthMeasureSpec: Int, heightMeasureSpec: Int) {
        val height = ((endHour - startHour) * hourHeight).toInt()
        setMeasuredDimension(MeasureSpec.getSize(widthMeasureSpec), height)
    }
}
