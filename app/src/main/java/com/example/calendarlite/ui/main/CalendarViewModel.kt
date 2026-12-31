package com.example.calendarlite.ui.main

import androidx.lifecycle.LiveData
import androidx.lifecycle.MutableLiveData
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.example.calendarlite.data.AppDatabase
import com.example.calendarlite.data.EventEntity
import com.example.calendarlite.recurrence.RecurrenceRuleMapper
import com.example.calendarlite.recurrence.expandRecurrence
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.launch
import java.time.LocalDate

/**
 * 月历视图 / 三日视图 / 当日事件列表 共用的数据来源。
 *
 * 核心职责:把 Room 里"一条事件 + 一条重复规则"的存储形式,展开成某个可见日期范围内
 * "哪天有哪些具体发生"的列表——这是界面唯一需要的东西,展开逻辑复用
 * [com.example.calendarlite.recurrence.expandRecurrence],不在 UI 层重新实现一遍。
 */
class CalendarViewModel(private val db: AppDatabase) : ViewModel() {

    /** 某一天 -> 当天发生的事件列表(已经把重复事件展开成具体那一次,附带那一次的具体开始时间)。 */
    data class DayOccurrence(val date: LocalDate, val event: EventEntity, val occurrenceStart: java.time.LocalDateTime)

    private val _visibleRangeOccurrences = MutableLiveData<Map<LocalDate, List<DayOccurrence>>>()
    val visibleRangeOccurrences: LiveData<Map<LocalDate, List<DayOccurrence>>> = _visibleRangeOccurrences

    private val _selectedDate = MutableLiveData(LocalDate.now())
    val selectedDate: LiveData<LocalDate> = _selectedDate

    private var currentRangeStart: LocalDate = LocalDate.now().withDayOfMonth(1)
    private var currentRangeEnd: LocalDate = currentRangeStart.plusMonths(1).minusDays(1)

    /** D4 修复:记住上一次 loadRange 启动的收集协程,新一次调用前先取消旧的,
     *  不然翻月/切换范围时会同时有多个 collectLatest 订阅叠在一起,互相之间谁也不取消谁。 */
    private var loadJob: Job? = null

    fun selectDate(date: LocalDate) {
        _selectedDate.value = date
    }

    /** 月历翻页/三日视图滑动时调用,重新加载对应范围的事件并展开。 */
    fun loadRange(rangeStart: LocalDate, rangeEnd: LocalDate) {
        currentRangeStart = rangeStart
        currentRangeEnd = rangeEnd
        loadJob?.cancel()
        loadJob = viewModelScope.launch {
            db.eventDao().observeEventsOverlapping(rangeStart.atStartOfDay(), rangeEnd.plusDays(1).atStartOfDay())
                .collectLatest { events ->
                    _visibleRangeOccurrences.postValue(expandAll(events, rangeStart, rangeEnd))
                }
        }
    }

    private suspend fun expandAll(
        events: List<EventEntity>,
        rangeStart: LocalDate,
        rangeEnd: LocalDate
    ): Map<LocalDate, List<DayOccurrence>> {
        val result = mutableMapOf<LocalDate, MutableList<DayOccurrence>>()
        for (event in events) {
            // 第六轮复审修复:RecurrenceRuleMapper.fromEntity 在数据不一致时会 error() 抛异常
            // (比如 recurrenceEndType=UNTIL_DATE 但 recurrenceEndDate 为空)。之前这里没有
            // try/catch,整个 collectLatest 协程会被这一条坏数据的异常终止,导致"一条事件
            // 数据有问题,整个可见范围内所有事件都不显示"这种全局性的空白。现在单条事件
            // 出问题只跳过这一条,不影响其余事件正常展开展示。
            val rule = try {
                RecurrenceRuleMapper.fromEntity(event)
            } catch (e: Exception) {
                continue
            }
            val exceptions = db.eventDao().getExceptionDates(event.id).toSet()
            val occurrenceDates = expandRecurrence(
                rule = rule,
                startDate = event.startDateTime.toLocalDate(),
                rangeStart = rangeStart,
                rangeEnd = rangeEnd,
                exceptions = exceptions
            )
            for (date in occurrenceDates) {
                val occurrenceStart = java.time.LocalDateTime.of(date, event.startDateTime.toLocalTime())
                result.getOrPut(date) { mutableListOf() }.add(DayOccurrence(date, event, occurrenceStart))
            }
        }
        // 每天内部按开始时间排序,全天事件习惯上排在最前面,这里简单用"是否全天"降序模拟。
        return result.mapValues { (_, list) ->
            list.sortedWith(compareByDescending<DayOccurrence> { it.event.isAllDay }.thenBy { it.occurrenceStart })
        }
    }
}
