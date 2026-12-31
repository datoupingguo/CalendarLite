package com.example.calendarlite.ui.detail

import android.app.Application
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.LiveData
import androidx.lifecycle.MutableLiveData
import androidx.lifecycle.viewModelScope
import com.example.calendarlite.alarm.AlarmScheduler
import com.example.calendarlite.data.AppDatabase
import com.example.calendarlite.data.EventEntity
import com.example.calendarlite.data.ReminderEntity
import com.example.calendarlite.recurrence.RecurrenceRuleMapper
import kotlinx.coroutines.launch
import java.time.LocalDateTime

/**
 * 单个"某一天的事件发生"详情页的数据加载与删除操作。
 * 用 AndroidViewModel 而不是普通 ViewModel,是因为这里要用 applicationContext 构造
 * AlarmScheduler(删除后要重排/取消闹钟),复用之前 EditEventViewModel 里确认过的做法
 * (必须是 applicationContext,不能持有 Activity/Fragment 的 Context)。
 */
class EventDetailViewModel(application: Application) : AndroidViewModel(application) {

    data class DetailState(
        val event: EventEntity,
        val occurrenceStart: LocalDateTime,
        val occurrenceEnd: LocalDateTime,
        val reminders: List<ReminderEntity>
    )

    private val db = AppDatabase.getInstance(application)
    private val _state = MutableLiveData<DetailState?>()
    val state: LiveData<DetailState?> = _state

    private val _deleted = MutableLiveData<Boolean>()
    val deleted: LiveData<Boolean> = _deleted

    fun load(eventId: String, occurrenceStart: LocalDateTime) {
        viewModelScope.launch {
            val event = db.eventDao().getEventById(eventId) ?: return@launch
            val reminders = db.eventDao().getRemindersForEvent(eventId)
            val durationMinutes = java.time.Duration.between(event.startDateTime, event.endDateTime).toMinutes()
            _state.postValue(
                DetailState(
                    event = event,
                    occurrenceStart = occurrenceStart,
                    occurrenceEnd = occurrenceStart.plusMinutes(durationMinutes),
                    reminders = reminders
                )
            )
        }
    }

    /**
     * 删除:走"软删除+墓碑"流程(EventDao.markDeletedWithTombstone),不是直接物理删除——
     * 这是之前数据层就定好的硬性要求(删除要带etag校验、不得丢失"要删除"这个意图)。
     * 同时取消本地已经注册的闹钟。
     */
    fun delete() {
        val event = _state.value?.event ?: return
        viewModelScope.launch {
            db.eventDao().markDeletedWithTombstone(event)
            AlarmScheduler(getApplication()).rescheduleForEvent(
                event.copy(isDeleted = true),
                RecurrenceRuleMapper.fromEntity(event)
            )
            _deleted.postValue(true)
        }
    }
}
