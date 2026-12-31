package com.example.calendarlite.ui.month

import android.graphics.Color
import android.view.LayoutInflater
import android.view.View
import android.view.ViewGroup
import android.widget.FrameLayout
import android.widget.TextView
import androidx.recyclerview.widget.RecyclerView
import com.example.calendarlite.R

/**
 * 月历网格的 RecyclerView Adapter,配合 GridLayoutManager(spanCount=7)使用。
 *
 * 【未验证布局】这里只搭了逻辑骨架(格子按月份/节假日/事件状态决定展示什么),
 * 具体间距还没有按截图精确量过,但颜色已经换成对照截图实测的数值(见 colors.xml):
 * 选中日期格背景用 `clite_accent_blue`(#4078EF,01-main-month.png 实测),
 * 法定节假日格背景用 `clite_holiday_navy`(#0C1830,同一张截图实测)。
 * 圆角矩形背景是自己画的(drawable/shape_selected_date_bg.xml),不是抠小米的图片素材。
 */
class MonthGridAdapter(
    private val onDayClick: (DayCellModel) -> Unit
) : RecyclerView.Adapter<MonthGridAdapter.DayViewHolder>() {

    private var isExpanded: Boolean = true
    private var days: List<DayCellModel> = emptyList()

    fun submitDays(newDays: List<DayCellModel>, expanded: Boolean) {
        days = newDays
        isExpanded = expanded
        notifyDataSetChanged() // 第一版先用全量刷新,后续批次可以换成 DiffUtil 优化翻页动画
    }

    override fun onCreateViewHolder(parent: ViewGroup, viewType: Int): DayViewHolder {
        val view = LayoutInflater.from(parent.context).inflate(R.layout.item_month_day_cell, parent, false)
        return DayViewHolder(view)
    }

    override fun onBindViewHolder(holder: DayViewHolder, position: Int) {
        holder.bind(days[position], isExpanded, onDayClick)
    }

    override fun getItemCount(): Int = days.size

    class DayViewHolder(itemView: View) : RecyclerView.ViewHolder(itemView) {
        private val dateText: TextView = itemView.findViewById(R.id.text_date)
        private val subText: TextView = itemView.findViewById(R.id.text_lunar_or_holiday)
        private val dot: View = itemView.findViewById(R.id.view_event_dot)
        private val cellContainer: View = itemView.findViewById(R.id.container_cell)
        private val tagsContainer: ViewGroup = itemView.findViewById(R.id.container_event_tags)

        fun bind(model: DayCellModel, isExpanded: Boolean, onDayClick: (DayCellModel) -> Unit) {
            dateText.text = model.date.dayOfMonth.toString()
            dateText.alpha = if (model.isCurrentMonth) 1f else 0.35f // 非本月日期(上下月补位格)弱化显示

            subText.text = model.holidayBadgeText ?: model.lunarOrSolarTermText ?: ""

            // 按截图实测颜色还原选中态/节假日态背景(节假日数据源属于后续批次,
            // isHoliday 目前恒为 false,这里先把样式通路打通,数据接上后直接生效)。
            cellContainer.setBackgroundResource(
                when {
                    model.isSelected -> R.drawable.shape_selected_date_bg
                    model.isHoliday -> R.drawable.shape_holiday_date_bg
                    else -> 0
                }
            )

            dot.visibility = if (!isExpanded && model.hasEvents) View.VISIBLE else View.GONE

            tagsContainer.removeAllViews()
            if (isExpanded && model.eventTitles.isNotEmpty()) {
                val maxTagsToShow = 3 // 按截图"叠多条+N更多"的大致观察,具体上限数值未经过精确测量确认
                val shown = model.eventTitles.take(maxTagsToShow)
                for (title in shown) {
                    val tag = TextView(itemView.context).apply {
                        text = title
                        textSize = 9f
                        setPadding(8, 2, 8, 2)
                        maxLines = 1
                    }
                    tagsContainer.addView(tag)
                }
                if (model.eventTitles.size > maxTagsToShow) {
                    val more = TextView(itemView.context).apply {
                        text = "+${model.eventTitles.size - maxTagsToShow}"
                        textSize = 9f
                    }
                    tagsContainer.addView(more)
                }
            }

            itemView.isSelected = model.isSelected
            itemView.setOnClickListener { onDayClick(model) }
        }
    }
}
