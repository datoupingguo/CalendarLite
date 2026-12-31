package com.example.calendarlite.ui.month

import android.view.LayoutInflater
import android.view.View
import android.view.ViewGroup
import android.widget.TextView
import androidx.recyclerview.widget.RecyclerView
import com.example.calendarlite.R
import com.example.calendarlite.ui.main.CalendarViewModel
import java.time.format.DateTimeFormatter

/**
 * 当日事件列表(月历下半屏可拖拽展开的面板)。
 * 【依据截图】卡片式:标题 + 时间段 + 右侧彩色圆点。
 */
class EventListAdapter(
    private val onItemClick: (CalendarViewModel.DayOccurrence) -> Unit
) : RecyclerView.Adapter<EventListAdapter.EventViewHolder>() {

    private var items: List<CalendarViewModel.DayOccurrence> = emptyList()
    private val timeFormatter = DateTimeFormatter.ofPattern("HH:mm")

    fun submitList(newItems: List<CalendarViewModel.DayOccurrence>) {
        items = newItems
        notifyDataSetChanged()
    }

    override fun onCreateViewHolder(parent: ViewGroup, viewType: Int): EventViewHolder {
        val view = LayoutInflater.from(parent.context).inflate(R.layout.item_event_list_card, parent, false)
        return EventViewHolder(view)
    }

    override fun onBindViewHolder(holder: EventViewHolder, position: Int) {
        val item = items[position]
        holder.title.text = item.event.title
        holder.timeRange.text = if (item.event.isAllDay) {
            "全天"
        } else {
            // P1 修复:之前用 LocalTime 做加法,跨午夜的事件会回绕显示成"更早"的时间
            // (比如 23:00 开始、跨到次日1:00 结束,错误显示成"23:00 - 01:00"看起来像结束早于开始,
            // 这个结果本身没变,但下面改用 LocalDateTime 计算,语义更清楚、不依赖"刚好不跨天"的假设)。
            val endDateTime = item.occurrenceStart.plusMinutes(
                java.time.Duration.between(item.event.startDateTime, item.event.endDateTime).toMinutes()
            )
            "${item.occurrenceStart.toLocalTime().format(timeFormatter)} - " +
                endDateTime.toLocalTime().format(timeFormatter) +
                (if (endDateTime.toLocalDate() != item.occurrenceStart.toLocalDate()) "(次日)" else "")
        }
        holder.itemView.setOnClickListener { onItemClick(item) }
    }

    override fun getItemCount(): Int = items.size

    class EventViewHolder(itemView: View) : RecyclerView.ViewHolder(itemView) {
        val title: TextView = itemView.findViewById(R.id.text_event_title)
        val timeRange: TextView = itemView.findViewById(R.id.text_event_time_range)
    }
}
