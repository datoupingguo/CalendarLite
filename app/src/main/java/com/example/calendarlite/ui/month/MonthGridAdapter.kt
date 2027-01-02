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
 * 颜色已按对照截图实测的数值对齐(见 colors.xml):选中日期格背景用 `clite_accent_blue`
 * (#4078EF,01-main-month.png 实测),法定节假日格背景用 `clite_holiday_navy`
 * (#0C1830,同一张截图实测)。圆角矩形背景是自己画的(drawable/shape_selected_date_bg.xml),
 * 不是扒小米的图片素材。
 */
class MonthGridAdapter(
    private val onDayClick: (DayCellModel) -> Unit
) : RecyclerView.Adapter<MonthGridAdapter.DayViewHolder>() {

    private var isExpanded: Boolean = true
    private var days: List<DayCellModel> = emptyList()
    // 设置页还原新增:对照"显示跨月日期"开关(28-settings-top.png),关闭后上下月补位格
    // 不再显示数字,只留空白占位,保持网格行数不变(不是把格子整个拿掉导致布局跳动)。
    private var hideOtherMonthDays: Boolean = false

    fun submitDays(newDays: List<DayCellModel>, expanded: Boolean, hideOtherMonthDays: Boolean = false) {
        days = newDays
        isExpanded = expanded
        this.hideOtherMonthDays = hideOtherMonthDays
        notifyDataSetChanged() // 第一版先用全量刷新,后续批次可以换成 DiffUtil 优化翻页动画
    }

    override fun onCreateViewHolder(parent: ViewGroup, viewType: Int): DayViewHolder {
        val view = LayoutInflater.from(parent.context).inflate(R.layout.item_month_day_cell, parent, false)
        return DayViewHolder(view)
    }

    override fun onBindViewHolder(holder: DayViewHolder, position: Int) {
        holder.bind(days[position], isExpanded, hideOtherMonthDays, onDayClick)
    }

    override fun getItemCount(): Int = days.size

    class DayViewHolder(itemView: View) : RecyclerView.ViewHolder(itemView) {
        private val dateText: TextView = itemView.findViewById(R.id.text_date)
        private val subText: TextView = itemView.findViewById(R.id.text_lunar_or_holiday)
        private val dot: View = itemView.findViewById(R.id.view_event_dot)
        private val cellContainer: View = itemView.findViewById(R.id.container_cell)
        private val tagsContainer: ViewGroup = itemView.findViewById(R.id.container_event_tags)

        fun bind(model: DayCellModel, isExpanded: Boolean, hideOtherMonthDays: Boolean, onDayClick: (DayCellModel) -> Unit) {
            // 设置页还原新增:关闭"显示跨月日期"时,非本月格子整体清空并禁用点击,
            // 但仍然占着网格里的那个位置,不然会导致本月日期的行数/对齐跟着变。
            if (!model.isCurrentMonth && hideOtherMonthDays) {
                dateText.text = ""
                subText.text = ""
                tagsContainer.removeAllViews()
                dot.visibility = View.GONE
                cellContainer.setBackgroundResource(0)
                itemView.setOnClickListener(null)
                itemView.isClickable = false
                return
            }
            dateText.text = model.date.dayOfMonth.toString()
            dateText.alpha = if (model.isCurrentMonth) 1f else 0.35f // 非本月日期(上下月补位格)弱化显示

            subText.text = model.holidayBadgeText ?: model.lunarOrSolarTermText ?: ""

            // UI还原修复:对照 01-main-month.png 和 11-main-current.png——
            // "选中的刚好是今天"才是实心蓝底;"选中了别的日期"是蓝色描边;
            // "今天但没被选中"只是数字文字变蓝、没有背景。之前这三种状态只做了第一种。
            cellContainer.setBackgroundResource(
                when {
                    model.isSelected && model.isToday -> R.drawable.shape_selected_date_bg
                    model.isSelected -> R.drawable.shape_selected_date_ring
                    model.isHoliday -> R.drawable.shape_holiday_date_bg
                    else -> 0
                }
            )
            dateText.setTextColor(
                when {
                    model.isSelected && model.isToday -> itemView.context.getColor(R.color.clite_text_primary)
                    model.isToday -> itemView.context.getColor(R.color.clite_accent_blue)
                    else -> itemView.context.getColor(R.color.clite_text_primary)
                }
            )

            dot.visibility = if (!isExpanded && model.hasEvents) View.VISIBLE else View.GONE

            tagsContainer.removeAllViews()
            if (isExpanded && model.eventTitles.isNotEmpty()) {
                val maxTagsToShow = 3 // 按截图"叠多条+N更多"的大致观察,具体上限数值未经过精确测量确认
                val shown = model.eventTitles.take(maxTagsToShow)
                val density = itemView.resources.displayMetrics.density
                for ((index, title) in shown.withIndex()) {
                    val tag = TextView(itemView.context).apply {
                        text = title
                        textSize = 9f
                        setTextColor(Color.WHITE)
                        // UI还原修复:之前是裸文字、没有背景,和截图里"彩色小胶囊"完全不一样。
                        // 真正按事件分类区分胶囊颜色需要先有"事件颜色标签"这个数据字段
                        // (当前数据模型没有),这里先统一用一个颜色把"胶囊"形状还原对。
                        setBackgroundResource(R.drawable.shape_month_tag_pill)
                        setPadding((6 * density).toInt(), (1 * density).toInt(), (6 * density).toInt(), (1 * density).toInt())
                        maxLines = 1
                        // 真机测试报告修复:容器太窄时系统会直接把文字硬切掉(如"TestEvent"
                        // 被切成"TestEven"),看起来像乱码。显式加上省略号,至少显式表示截断。
                        ellipsize = android.text.TextUtils.TruncateAt.END
                    }
                    // 注意:tagsContainer 是 LinearLayout,这里必须用 LinearLayout.LayoutParams,
                    // 不能用裸的 ViewGroup.MarginLayoutParams——后者在 LinearLayout 测量时
                    // 做强制类型转换会直接抛 ClassCastException 崩溃。
                    val params = android.widget.LinearLayout.LayoutParams(
                        android.widget.LinearLayout.LayoutParams.MATCH_PARENT,
                        android.widget.LinearLayout.LayoutParams.WRAP_CONTENT
                    )
                    if (index > 0) params.topMargin = (2 * density).toInt()
                    tagsContainer.addView(tag, params)
                }
                if (model.eventTitles.size > maxTagsToShow) {
                    val more = TextView(itemView.context).apply {
                        text = "+${model.eventTitles.size - maxTagsToShow}"
                        textSize = 9f
                        // UI还原修复:之前用默认文字颜色(跟随主题,可能不可见),截图里这个
                        // "+N"是强调色文字,改用已实测的强调蓝。
                        setTextColor(itemView.context.getColor(R.color.clite_accent_blue))
                    }
                    val params = android.widget.LinearLayout.LayoutParams(
                        android.widget.LinearLayout.LayoutParams.WRAP_CONTENT,
                        android.widget.LinearLayout.LayoutParams.WRAP_CONTENT
                    )
                    params.topMargin = (2 * density).toInt()
                    tagsContainer.addView(more, params)
                }
            }

            itemView.isSelected = model.isSelected
            itemView.setOnClickListener { onDayClick(model) }
        }
    }
}
