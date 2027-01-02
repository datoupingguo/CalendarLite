package com.example.calendarlite.ui.edit

import android.content.Context
import androidx.lifecycle.LiveData
import androidx.lifecycle.MutableLiveData
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.example.calendarlite.data.AppDatabase
import com.example.calendarlite.data.EventEntity
import com.example.calendarlite.data.EventSource
import com.example.calendarlite.data.EventType
import com.example.calendarlite.data.ReminderEntity
import com.example.calendarlite.data.ReminderOffsetType
import com.example.calendarlite.alarm.AlarmScheduler
import com.example.calendarlite.recurrence.RecurrenceRule
import com.example.calendarlite.recurrence.RecurrenceRuleMapper
import kotlinx.coroutines.launch
import java.time.LocalDateTime

/**
 * 新建/编辑日程页的表单状态与保存逻辑。
 *
 * 字段范围按截图确认过的新建日程页:标题、全天开关、开始/结束时间、重复、提醒、
 * 闹钟提醒开关(默认开)、日历账户(固定)、时区、地点、备注。
 * 「邀请对象」字段已确认删除,不在这个表单里。
 *
 * appContext 只用于 AlarmScheduler,必须是 applicationContext(不能是 Activity Context),
 * 否则 ViewModel 存活期跨 Activity 重建时会泄漏/持有已销毁的 Activity。
 *
 * 同行审查修复记录:
 * - C2:新建默认提醒从"不提醒"改成"开始时"(03-new-event.png 截图依据)。
 * - 重复规则的 持久化字段互转 不再在本文件私有实现,改用 [RecurrenceRuleMapper.toEntityFields],
 *   和 CalDAV 拉取落库共用同一套逻辑(对应 A1 修复)。
 * - D3:保存前校验结束时间不早于开始时间,不满足则自动顺延为开始时间+1小时并提示,而不是
 *   放任保存一个零长度/倒置的事件。
 * - D3:生日/纪念日类型如果用户还没手动设置过重复规则,默认给一个"每年(按开始日期)"的重复,
 *   不是强制锁死,用户仍可以在"重复"行自己改。
 * - B5:闹钟调度失败(比如时区数据异常、精确闹钟权限问题)不应该让"保存事件"这个动作本身失败——
 *   事件数据已经落库,调度失败只记录、不回滚、不向用户报"保存失败"。
 */
class EditEventViewModel(
    private val db: AppDatabase,
    private val appContext: Context,
    private val existingEventId: String?
) : ViewModel() {

    data class FormState(
        val type: EventType = EventType.SCHEDULE,
        val title: String = "",
        val isAllDay: Boolean = false,
        val start: LocalDateTime = LocalDateTime.now().withMinute(0).withSecond(0).plusHours(1),
        val end: LocalDateTime = LocalDateTime.now().withMinute(0).withSecond(0).plusHours(2),
        val timeZoneId: String = "Asia/Shanghai", // 用户主时区,新建日程默认用这个,而不是设备系统时区
        val recurrenceRule: RecurrenceRule = RecurrenceRule.None,
        /** C2 修复:新建日程默认带一条"开始时"提醒,不是空列表。 */
        val reminders: List<ReminderSelection> = listOf(ReminderSelection(ReminderOffsetType.AT_START)),
        val alarmReminderEnabled: Boolean = true, // 默认开,用户的有意偏差要求
        val location: String = "",
        val note: String = "",
        /** 用户是否手动碰过重复规则——用来判断生日/纪念日类型要不要自动套用"每年"默认值。 */
        val recurrenceTouchedByUser: Boolean = false
    )

    private val _formState = MutableLiveData(FormState())
    val formState: LiveData<FormState> = _formState

    private val _saveResult = MutableLiveData<Result<Unit>>()
    val saveResult: LiveData<Result<Unit>> = _saveResult

    /** 保存成功但闹钟调度出了问题时,用这个告诉界面层弹一条非阻断性的提示,而不是当成保存失败。 */
    private val _schedulingWarning = MutableLiveData<String?>()
    val schedulingWarning: LiveData<String?> = _schedulingWarning

    private var calendarAccountId: String? = null

    init {
        viewModelScope.launch {
            calendarAccountId = db.calendarAccountDao().getPrimaryAccount()?.id
            if (existingEventId != null) loadExisting(existingEventId)
        }
    }

    private suspend fun loadExisting(eventId: String) {
        val event = db.eventDao().getEventById(eventId) ?: return
        val reminders = db.eventDao().getRemindersForEvent(eventId)
        _formState.postValue(
            FormState(
                type = event.type,
                title = event.title,
                isAllDay = event.isAllDay,
                start = event.startDateTime,
                end = event.endDateTime,
                timeZoneId = event.timeZoneId,
                recurrenceRule = RecurrenceRuleMapper.fromEntity(event),
                reminders = reminders.map { ReminderSelection(it.offsetType, it.customOffsetMinutes) },
                alarmReminderEnabled = event.alarmReminderEnabled,
                location = event.location,
                note = event.note,
                recurrenceTouchedByUser = true // 已有事件视为"规则已经是确定值",不要再被自动默认值覆盖
            )
        )
    }

    fun update(transform: (FormState) -> FormState) {
        _formState.value = _formState.value?.let(transform)
    }

    /**
     * 切换事件类型。生日/纪念日类型如果用户还没有手动设置过重复规则,
     * 自动套用"每年,按当前开始日期"——对应需求文档"至少生日/纪念日按年重复"的要求(D3)。
     * 倒数日/日程类型不强加这个默认值。
     */
    fun changeType(newType: EventType) {
        update { state ->
            val shouldAutoYearly = (newType == EventType.BIRTHDAY || newType == EventType.ANNIVERSARY) &&
                !state.recurrenceTouchedByUser && state.recurrenceRule is RecurrenceRule.None
            state.copy(
                type = newType,
                recurrenceRule = if (shouldAutoYearly) {
                    RecurrenceRule.Yearly(state.start.monthValue, state.start.dayOfMonth)
                } else state.recurrenceRule
            )
        }
    }

    fun changeRecurrenceRule(rule: RecurrenceRule) {
        update { it.copy(recurrenceRule = rule, recurrenceTouchedByUser = true) }
    }

    /**
     * 切换全天事件开关时规范化开始/结束时间:
     * 开启全天 -> 开始/结束都对齐到日期的 00:00,且结束日期至少是开始日期+1天
     * (RFC5545 全天事件的 DTEND 语义是"排他的次日",对应 A8 修复)。
     * 关闭全天 -> 不做特殊处理,保留用户原来设置的具体时间。
     */
    fun setAllDay(isAllDay: Boolean) {
        update { state ->
            if (!isAllDay) return@update state.copy(isAllDay = false)
            val startDate = state.start.toLocalDate()
            val endDate = maxOf(state.end.toLocalDate(), startDate.plusDays(1))
            state.copy(isAllDay = true, start = startDate.atStartOfDay(), end = endDate.atStartOfDay())
        }
    }

    /**
     * 保存:新建或更新 EventEntity + 替换提醒列表,然后触发闹钟重排。
     * 标题为空时拒绝保存(界面上应该已经做了输入校验,这里再兜底一次,不依赖界面层记得校验)。
     */
    fun save() {
        val state = _formState.value ?: return
        if (state.title.isBlank()) {
            _saveResult.value = Result.failure(IllegalArgumentException("标题不能为空"))
            return
        }
        // 真机测试报告修复(P0):之前这里强制要求先配置好 Radicale 账户才能保存,
        // 导致 App 不能单独当本地日历用。现在改成允许 accountId 为 null——本地先存着,
        // 等用户之后在设置里配置账户时,EventDao.attachOrphanEventsToAccount 会把这些
        // 事件一次性挂到账户上,从下一次同步开始参与推送。
        val accountId = calendarAccountId

        // D3:结束时间不早于开始时间的校验/自动顺延,不许保存一个倒置或零长度的事件。
        val normalizedEnd = if (!state.end.isAfter(state.start)) {
            state.start.plusHours(1)
        } else state.end
        val endWasAdjusted = normalizedEnd != state.end

        viewModelScope.launch {
            try {
                val recurrenceFields = RecurrenceRuleMapper.toEntityFields(state.recurrenceRule)
                val existingEvent = existingEventId?.let { db.eventDao().getEventById(it) }
                val event = (existingEvent ?: EventEntity(
                    calendarAccountId = accountId,
                    title = state.title,
                    startDateTime = state.start,
                    endDateTime = normalizedEnd
                )).copy(
                    type = state.type,
                    title = state.title,
                    isAllDay = state.isAllDay,
                    startDateTime = state.start,
                    endDateTime = normalizedEnd,
                    timeZoneId = state.timeZoneId,
                    location = state.location,
                    note = state.note,
                    alarmReminderEnabled = state.alarmReminderEnabled,
                    recurrenceType = recurrenceFields.type,
                    recurrenceInterval = recurrenceFields.interval,
                    recurrenceDayOfMonth = recurrenceFields.dayOfMonth,
                    recurrenceMonth = recurrenceFields.month,
                    recurrenceDaysOfWeek = recurrenceFields.daysOfWeek,
                    recurrenceEndType = recurrenceFields.endType,
                    recurrenceEndDate = recurrenceFields.endDate,
                    recurrenceEndCount = recurrenceFields.endCount,
                    // 本机新建/编辑后统一先标成 LOCAL_NEW,交给同步模块下一轮决定要不要推送;
                    // 如果这条本来就是 CALDAV_SYNCED 的事件,保留原来的 source 和 syncHref/etag,
                    // 不要在这里误覆盖成 LOCAL_NEW,那样会导致推送时把"更新"误当成"新建"。
                    source = existingEvent?.source ?: EventSource.LOCAL_NEW,
                    // 本地有了新的修改,标记为 dirty,配合同步模块的"只推送真正变更过的事件"(A2)
                    // 和"拉取时不覆盖未推送的本地修改"(A5)。
                    localDirty = true,
                    // ICS 的 SEQUENCE 要求每次内容变化递增,很多 CalDAV/日历客户端用它判断谁的版本更新。
                    sequence = (existingEvent?.sequence ?: -1) + 1,
                    updatedAt = LocalDateTime.now()
                )

                // P1-5 修复:已有事件必须用 updateEventKeepingRelations(@Update),不能用
                // insertEvent(REPLACE)——REPLACE 会先删除旧行,级联清空这条事件的 EXDATE。
                if (existingEvent != null) {
                    db.eventDao().updateEventKeepingRelations(event)
                } else {
                    db.eventDao().insertEvent(event)
                }

                val reminderEntities = state.reminders.map { selection ->
                    ReminderEntity(
                        eventId = event.id,
                        offsetType = selection.offsetType,
                        customOffsetMinutes = selection.customMinutes
                    )
                }
                db.eventDao().replaceReminders(event.id, reminderEntities)

                // B5:闹钟调度失败不能让这次"保存"本身失败——事件已经落库成功了。
                try {
                    AlarmScheduler(appContext).rescheduleForEvent(event, RecurrenceRuleMapper.fromEntity(event))
                } catch (e: Exception) {
                    _schedulingWarning.postValue("事件已保存,但闹钟排程时出了点问题: ${e.message}")
                }

                if (endWasAdjusted) {
                    _schedulingWarning.postValue("结束时间不能早于/等于开始时间,已自动调整为开始时间+1小时")
                }

                _saveResult.postValue(Result.success(Unit))
            } catch (e: Exception) {
                _saveResult.postValue(Result.failure(e))
            }
        }
    }
}
