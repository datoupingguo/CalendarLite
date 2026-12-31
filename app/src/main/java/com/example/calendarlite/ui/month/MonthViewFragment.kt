package com.example.calendarlite.ui.month

import android.os.Bundle
import android.view.LayoutInflater
import android.view.View
import android.view.ViewGroup
import androidx.fragment.app.Fragment
import androidx.fragment.app.viewModels
import androidx.recyclerview.widget.GridLayoutManager
import androidx.recyclerview.widget.RecyclerView
import com.example.calendarlite.R
import com.example.calendarlite.data.AppDatabase
import com.example.calendarlite.ui.detail.EventDetailPagerBottomSheet
import com.example.calendarlite.ui.edit.EditEventActivity
import com.example.calendarlite.ui.main.CalendarViewModel
import java.time.DayOfWeek
import java.time.LocalDate
import java.time.YearMonth

/**
 * 月历视图页:上半屏月历网格 + 下半屏当日事件列表。
 *
 * 【依据截图】展开/收起两种状态——本文件先只接了"展开"状态的数据流,
 * 下半屏面板的拖拽展开/收起交互(BottomSheetBehavior 或自定义手势)还没接,
 * 列为下一步要做的部分,不是本文件已经完整实现了两种状态的切换。
 */
class MonthViewFragment : Fragment() {

    private val viewModel: CalendarViewModel by viewModels {
        object : androidx.lifecycle.ViewModelProvider.Factory {
            override fun <T : androidx.lifecycle.ViewModel> create(modelClass: Class<T>): T {
                @Suppress("UNCHECKED_CAST")
                return CalendarViewModel(AppDatabase.getInstance(requireContext())) as T
            }
        }
    }

    private lateinit var monthGridAdapter: MonthGridAdapter
    private lateinit var eventListAdapter: EventListAdapter
    private var currentMonth: YearMonth = YearMonth.now()

    override fun onCreateView(inflater: LayoutInflater, container: ViewGroup?, savedInstanceState: Bundle?): View {
        return inflater.inflate(R.layout.fragment_month_view, container, false)
    }

    override fun onViewCreated(view: View, savedInstanceState: Bundle?) {
        super.onViewCreated(view, savedInstanceState)

        val monthGrid = view.findViewById<RecyclerView>(R.id.recycler_month_grid)
        val eventList = view.findViewById<RecyclerView>(R.id.recycler_event_list)

        monthGridAdapter = MonthGridAdapter(onDayClick = { day -> viewModel.selectDate(day.date) })
        monthGrid.layoutManager = GridLayoutManager(requireContext(), 7)
        monthGrid.adapter = monthGridAdapter

        eventListAdapter = EventListAdapter(onItemClick = { occurrence ->
            openEventDetail(occurrence)
        })
        eventList.layoutManager = androidx.recyclerview.widget.LinearLayoutManager(requireContext())
        eventList.adapter = eventListAdapter

        viewModel.visibleRangeOccurrences.observe(viewLifecycleOwner) { occurrencesByDate ->
            refreshMonthGrid(occurrencesByDate)
            refreshEventList(occurrencesByDate)
        }
        viewModel.selectedDate.observe(viewLifecycleOwner) {
            viewModel.visibleRangeOccurrences.value?.let { refreshMonthGrid(it); refreshEventList(it) }
        }

        loadCurrentMonth()
    }

    /**
     * 打开事件详情弹层,支持跨天滑动切换。
     * 把当前已加载范围内的全部"某天的事件"按日期+时间展平排序成一个列表,
     * 找到被点击的那一条在列表里的位置作为初始页 —— 这样左右滑动才能切到
     * 前一天/后一天的事件,而不是只能看被点的这一条。
     */
    private fun openEventDetail(clicked: CalendarViewModel.DayOccurrence) {
        val occurrencesByDate = viewModel.visibleRangeOccurrences.value ?: return
        val flattened = occurrencesByDate.toSortedMap().values.flatten()
        val refs = flattened.map { EventDetailPagerBottomSheet.OccurrenceRef(it.event.id, it.occurrenceStart) }
        val initialIndex = flattened.indexOfFirst {
            it.event.id == clicked.event.id && it.occurrenceStart == clicked.occurrenceStart
        }.coerceAtLeast(0)
        EventDetailPagerBottomSheet.show(childFragmentManager, refs, initialIndex)
    }

    private fun loadCurrentMonth() {
        // 多加载前后各一周的补位日期,保证月历网格第一行/最后一行能显示上下月的补位格子
        val rangeStart = currentMonth.atDay(1).minusDays(7)
        val rangeEnd = currentMonth.atEndOfMonth().plusDays(7)
        viewModel.loadRange(rangeStart, rangeEnd)
    }

    private fun refreshMonthGrid(occurrencesByDate: Map<LocalDate, List<CalendarViewModel.DayOccurrence>>) {
        val selected = viewModel.selectedDate.value ?: LocalDate.now()
        val today = LocalDate.now()

        // 从本月1号往前补到周一(按小米日历习惯周一为一周第一天;实际以周起始日设置为准,
        // 这个设置项属于后续批次"周起始日选择"功能,这里先写死周一,不是忘了,是先给个默认值)。
        val firstOfMonth = currentMonth.atDay(1)
        val leadingDays = (firstOfMonth.dayOfWeek.value - DayOfWeek.MONDAY.value + 7) % 7
        val gridStart = firstOfMonth.minusDays(leadingDays.toLong())
        val totalCells = ((currentMonth.lengthOfMonth() + leadingDays + 6) / 7) * 7

        val cells = (0 until totalCells).map { offset ->
            val date = gridStart.plusDays(offset.toLong())
            val dayOccurrences = occurrencesByDate[date].orEmpty()
            DayCellModel(
                date = date,
                isCurrentMonth = YearMonth.from(date) == currentMonth,
                isToday = date == today,
                isSelected = date == selected,
                isHoliday = false, // 法定节假日数据源属于后续批次,这里先占位 false
                holidayBadgeText = null,
                lunarOrSolarTermText = null, // 农历计算属于后续批次,先占位
                eventTitles = dayOccurrences.map { it.event.title },
                hasEvents = dayOccurrences.isNotEmpty()
            )
        }
        monthGridAdapter.submitDays(cells, isExpanded = true)
    }

    private fun refreshEventList(occurrencesByDate: Map<LocalDate, List<CalendarViewModel.DayOccurrence>>) {
        val selected = viewModel.selectedDate.value ?: LocalDate.now()
        eventListAdapter.submitList(occurrencesByDate[selected].orEmpty())
    }
}
