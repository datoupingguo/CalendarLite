package com.example.calendarlite.ui.month

import android.os.Bundle
import android.view.LayoutInflater
import android.view.View
import android.view.ViewGroup
import androidx.fragment.app.Fragment
import androidx.fragment.app.viewModels
import androidx.recyclerview.widget.LinearLayoutManager
import androidx.recyclerview.widget.RecyclerView
import androidx.viewpager2.widget.ViewPager2
import com.example.calendarlite.R
import com.example.calendarlite.data.AppSettings
import com.example.calendarlite.data.AppDatabase
import com.example.calendarlite.ui.detail.EventDetailPagerBottomSheet
import com.example.calendarlite.ui.main.CalendarViewModel
import com.example.calendarlite.ui.main.MainActivity
import java.time.LocalDate
import java.time.YearMonth
import java.time.temporal.ChronoUnit

/**
 * 月历视图页:上半屏 ViewPager2 左右滑动翻月 + 下半屏当日事件列表。
 *
 * UI还原修复(本批次):
 * - 之前月份写死 YearMonth.now(),完全没有翻月功能——现在用 [MonthPagerAdapter] +
 *   ViewPager2 实现真正的左右滑动切月,回到今天/点击其他日期会联动顶栏标题和
 *   "回到今天"悬浮按钮(见 [MainActivity])。
 * - 下半屏面板的拖拽展开/收起手势仍未接,只做了视觉上的手柄(见 fragment_month_view.xml),
 *   这个留给下一步,不是本次已经完整实现了两种状态切换。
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

    private lateinit var pagerAdapter: MonthPagerAdapter
    private lateinit var eventListAdapter: EventListAdapter
    private lateinit var viewPager: ViewPager2

    /** 翻页的锚点月份:App 这次打开时的"当前月",所有 position <-> YearMonth 的换算都以它为基准。 */
    private val anchorMonth: YearMonth = YearMonth.now()
    private var currentMonth: YearMonth = anchorMonth

    /** 最近一次从数据库拿到的"日期 -> 当天事件"结果,翻页时各页面绑定都读这一份。 */
    private var lastOccurrences: Map<LocalDate, List<CalendarViewModel.DayOccurrence>> = emptyMap()

    override fun onCreateView(inflater: LayoutInflater, container: ViewGroup?, savedInstanceState: Bundle?): View {
        return inflater.inflate(R.layout.fragment_month_view, container, false)
    }

    override fun onViewCreated(view: View, savedInstanceState: Bundle?) {
        super.onViewCreated(view, savedInstanceState)

        viewPager = view.findViewById(R.id.pager_month)
        val eventList = view.findViewById<RecyclerView>(R.id.recycler_event_list)

        pagerAdapter = MonthPagerAdapter(
            anchorMonth = anchorMonth,
            onDayClick = { day -> viewModel.selectDate(day.date) },
            bindMonth = { month, gridAdapter -> bindMonthPage(month, gridAdapter) }
        )
        viewPager.adapter = pagerAdapter
        viewPager.setCurrentItem(pagerAdapter.positionForMonth(anchorMonth), false)
        viewPager.registerOnPageChangeCallback(object : ViewPager2.OnPageChangeCallback() {
            override fun onPageSelected(position: Int) {
                currentMonth = pagerAdapter.monthForPosition(position)
                loadCurrentMonthRange()
                updateTitle()
                updateJumpTodayVisibility()
            }
        })

        eventListAdapter = EventListAdapter(onItemClick = { occurrence -> openEventDetail(occurrence) })
        eventList.layoutManager = LinearLayoutManager(requireContext())
        eventList.adapter = eventListAdapter

        viewModel.visibleRangeOccurrences.observe(viewLifecycleOwner) { occurrencesByDate ->
            lastOccurrences = occurrencesByDate
            refreshCurrentPages()
            refreshEventList()
        }
        viewModel.selectedDate.observe(viewLifecycleOwner) {
            refreshCurrentPages()
            refreshEventList()
            updateTitle()
            updateJumpTodayVisibility()
        }

        // 把"回到今天"按钮的点击动作交给 MainActivity 的悬浮按钮调用——按钮本身和它的
        // 显示/隐藏逻辑在顶层 Activity,因为"三日"页签切走时也要能正确隐藏它。
        (requireActivity() as? MainActivity)?.jumpToTodayAction = { jumpToToday() }

        loadCurrentMonthRange()
        updateTitle()
        updateJumpTodayVisibility()
    }

    override fun onDestroyView() {
        super.onDestroyView()
        (activity as? MainActivity)?.jumpToTodayAction = null
    }

    private fun jumpToToday() {
        viewModel.selectDate(LocalDate.now())
        viewPager.setCurrentItem(pagerAdapter.positionForMonth(anchorMonth), true)
    }

    /**
     * 打开事件详情弹层,支持跨天滑动切换。
     * 把当前已加载范围内的全部"某天的事件"按日期+时间展平成一个列表,
     * 找到被点击的那一条在列表里的位置作为初始页——这样左右滑动才能切到
     * 前一天/后一天的事件,而不是只能看被点的这一条。
     */
    private fun openEventDetail(clicked: CalendarViewModel.DayOccurrence) {
        val flattened = lastOccurrences.toSortedMap().values.flatten()
        val refs = flattened.map { EventDetailPagerBottomSheet.OccurrenceRef(it.event.id, it.occurrenceStart) }
        val initialIndex = flattened.indexOfFirst {
            it.event.id == clicked.event.id && it.occurrenceStart == clicked.occurrenceStart
        }.coerceAtLeast(0)
        EventDetailPagerBottomSheet.show(childFragmentManager, refs, initialIndex)
    }

    private fun loadCurrentMonthRange() {
        // 多加载前后各一周的补位日期,保证月历网格第一行/最后一行能显示上下月的补位格子
        val rangeStart = currentMonth.atDay(1).minusDays(7)
        val rangeEnd = currentMonth.atEndOfMonth().plusDays(7)
        viewModel.loadRange(rangeStart, rangeEnd)
    }

    /** 重新绑定当前已经挂载的页面(通常是"当前页+左右各一页"这 2~3 个),读取最新的选中日期/事件数据。 */
    private fun refreshCurrentPages() {
        if (::pagerAdapter.isInitialized) {
            pagerAdapter.notifyDataSetChanged()
        }
    }

    private fun bindMonthPage(month: YearMonth, gridAdapter: MonthGridAdapter) {
        val selected = viewModel.selectedDate.value ?: LocalDate.now()
        val today = LocalDate.now()

        // 设置页还原:周起始日从写死的周一改成真正读取设置页的"一周开始日"选项
        // (AppSettings.getWeekStartDay),默认仍是周一。
        val firstOfMonth = month.atDay(1)
        val weekStartDay = AppSettings.getWeekStartDay(requireContext())
        val leadingDays = (firstOfMonth.dayOfWeek.value - weekStartDay.value + 7) % 7
        val gridStart = firstOfMonth.minusDays(leadingDays.toLong())
        val totalCells = ((month.lengthOfMonth() + leadingDays + 6) / 7) * 7

        val cells = (0 until totalCells).map { offset ->
            val date = gridStart.plusDays(offset.toLong())
            val dayOccurrences = lastOccurrences[date].orEmpty()
            DayCellModel(
                date = date,
                isCurrentMonth = YearMonth.from(date) == month,
                isToday = date == today,
                isSelected = date == selected,
                isHoliday = false, // 法定节假日数据源属于后续批次,这里先占位 false
                holidayBadgeText = null,
                lunarOrSolarTermText = null, // 农历计算属于后续批次,先占位
                eventTitles = dayOccurrences.map { it.event.title },
                hasEvents = dayOccurrences.isNotEmpty()
            )
        }
        gridAdapter.submitDays(
            cells,
            isExpanded = true,
            hideOtherMonthDays = !AppSettings.getShowCrossMonthDays(requireContext())
        )
    }

    private fun refreshEventList() {
        val selected = viewModel.selectedDate.value ?: LocalDate.now()
        eventListAdapter.submitList(lastOccurrences[selected].orEmpty())
    }

    /** 顶栏标题:"年 / 月" + 选中日期相对今天的天数提示(只有选中的不是今天才显示,对照截图)。 */
    private fun updateTitle() {
        val host = activity as? MainActivity ?: return
        val mainText = "${currentMonth.year} / ${currentMonth.monthValue}"
        val selected = viewModel.selectedDate.value ?: LocalDate.now()
        val today = LocalDate.now()
        val relativeText = if (selected == today) {
            null
        } else {
            val days = ChronoUnit.DAYS.between(today, selected)
            if (days > 0) "${days}天后" else "${-days}天前"
        }
        host.setMonthTitle(mainText, relativeText)
    }

    /** "回到今天"悬浮按钮:当前翻页翻离了锚点月份,或者选中了非今天的日期,就显示出来。 */
    private fun updateJumpTodayVisibility() {
        val host = activity as? MainActivity ?: return
        val selected = viewModel.selectedDate.value ?: LocalDate.now()
        val visible = currentMonth != anchorMonth || selected != LocalDate.now()
        host.setJumpTodayVisible(visible)
    }
}
