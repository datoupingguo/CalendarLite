package com.example.calendarlite.ui.month

import android.view.LayoutInflater
import android.view.View
import android.view.ViewGroup
import androidx.recyclerview.widget.GridLayoutManager
import androidx.recyclerview.widget.RecyclerView
import com.example.calendarlite.R
import java.time.YearMonth
import java.time.temporal.ChronoUnit

/**
 * UI还原修复:之前月历完全没有翻月功能,当前月写死 YearMonth.now()。
 * 这里用 ViewPager2 + 这个 Adapter 实现左右滑动切月。
 *
 * 用一个足够大、但有限的虚拟 position 区间(以 ANCHOR_POSITION 为中心对应 anchorMonth),
 * position -> YearMonth 的映射靠 anchorMonth.plusMonths(position - ANCHOR_POSITION) 算出来。
 * 前后各约 500 年,对日历 App 的实际使用范围来说足够,不需要真正做成无限分页。
 *
 * 已知限制:相邻(预加载)页面用的是当前页加载范围内的事件数据,真正翻到那一页才会
 * 触发它自己的数据加载——也就是说快速连续滑动时,下一页短暂显示"无事件"是正常的,
 * 松手停在那一页后会立刻刷新成正确数据。这是当前 CalendarViewModel 一次只服务一个
 * 活跃查询范围的架构决定的,不是漏写判断。
 */
class MonthPagerAdapter(
    private val anchorMonth: YearMonth,
    private val onDayClick: (DayCellModel) -> Unit,
    private val bindMonth: (YearMonth, MonthGridAdapter) -> Unit
) : RecyclerView.Adapter<MonthPagerAdapter.PageViewHolder>() {

    companion object {
        const val ANCHOR_POSITION = 6000
        const val PAGE_COUNT = ANCHOR_POSITION * 2
    }

    fun monthForPosition(position: Int): YearMonth =
        anchorMonth.plusMonths((position - ANCHOR_POSITION).toLong())

    fun positionForMonth(month: YearMonth): Int {
        val diff = ChronoUnit.MONTHS.between(anchorMonth, month)
        return (ANCHOR_POSITION + diff).toInt()
    }

    override fun onCreateViewHolder(parent: ViewGroup, viewType: Int): PageViewHolder {
        val view = LayoutInflater.from(parent.context).inflate(R.layout.item_month_grid_page, parent, false)
        return PageViewHolder(view, onDayClick)
    }

    override fun onBindViewHolder(holder: PageViewHolder, position: Int) {
        bindMonth(monthForPosition(position), holder.gridAdapter)
    }

    override fun getItemCount(): Int = PAGE_COUNT

    class PageViewHolder(itemView: View, onDayClick: (DayCellModel) -> Unit) : RecyclerView.ViewHolder(itemView) {
        val gridAdapter = MonthGridAdapter(onDayClick)

        init {
            val recycler = itemView.findViewById<RecyclerView>(R.id.recycler_month_grid_page)
            recycler.layoutManager = GridLayoutManager(itemView.context, 7)
            recycler.adapter = gridAdapter
            recycler.isNestedScrollingEnabled = false
        }
    }
}
