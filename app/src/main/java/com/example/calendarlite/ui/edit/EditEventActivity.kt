package com.example.calendarlite.ui.edit

import android.app.DatePickerDialog
import android.app.TimePickerDialog
import android.os.Bundle
import android.text.Editable
import android.text.TextWatcher
import android.view.View
import android.widget.ImageView
import android.widget.EditText
import android.widget.TextView
import android.widget.Toast
import androidx.appcompat.app.AppCompatActivity
import androidx.lifecycle.ViewModelProvider
import com.example.calendarlite.R
import com.example.calendarlite.data.AppDatabase
import com.example.calendarlite.data.EventType
import com.google.android.material.switchmaterial.SwitchMaterial
import java.time.LocalDateTime
import java.time.format.DateTimeFormatter

/**
 * 新建/编辑日程页。
 *
 * 字段范围和顺序按截图确认过:类型切换 -> 标题 -> 全天开关 -> 开始/结束时间 -> 重复 ->
 * 提醒 -> 闹钟提醒开关 -> 日历账户(只读展示,固定"Muse提醒") -> 时区 -> 地点 -> 备注。
 * 「邀请对象」字段已确认删除;右下角语音悬浮按钮已确认删除(硬性删除清单)。
 *
 * 第二轮复审 P0-2 修复记录:
 * - 标题/地点/备注原来只在点"保存"时才同步回 ViewModel,而 observeState 每次 formState
 *   变化都会用 state 里的旧值覆盖输入框——用户先打标题、再碰任何别的字段(开始时间、
 *   重复、提醒……)都会导致 observer 把输入框里刚打的字触重置回旧值,相当于"标题被吃掉"。
 *   现在给这三个输入框加 TextWatcher,每敲一个字就实时写回 state,不再只靠保存时的
 *   一次性同步。
 * - 日期选择器原来用 `base.withYear(year).withMonth(month+1).withDayOfMonth(day)` 链式调用,
 *   任何一步的中间状态日期不合法(比如 base 是1月31日、新选2月,withMonth(2)会先对
 *   "31日2月"求值直接抛 DateTimeException)都会崩溃。改成直接用 `LocalDate.of(year, month+1, day)`
 *   一次性构造目标日期,不经过非法中间状态。
 * - 类型切换按钮和全天开关原来只调 `viewModel.update{...}` 直接改字段,完全绕开了
 *   `changeType`/`setAllDay` 这两个专门写的方法(生日/纪念日自动套年重复、全天规范化
 *   开始结束日期的逻辑都在这两个方法里)——这两个方法因此变成了永远不会被调用的死代码。
 *   现在真正调用它们。
 * - 新增观察 `schedulingWarning`,把"结束时间已自动调整""闹钟排程失败"这类非阻断性提示
 *   用 Toast 显示出来,不再是静默发生。
 */
class EditEventActivity : AppCompatActivity() {

    companion object {
        const val EXTRA_EVENT_ID = "extra_event_id" // 为空表示新建,非空表示编辑已有事件
    }

    private lateinit var viewModel: EditEventViewModel
    private val displayFormatter = DateTimeFormatter.ofPattern("yyyy-MM-dd HH:mm")

    /** 标记"当前这次 formState 变化是不是我们自己触发输入框 setText 导致的",避免 TextWatcher
     *  和 observeState 的回填互相触发成死循环;同时用它避免把光标/输入法组字状态打断。 */
    private var isApplyingStateToViews = false

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setContentView(R.layout.activity_edit_event)

        val eventId = intent.getStringExtra(EXTRA_EVENT_ID)
        viewModel = ViewModelProvider(this, object : ViewModelProvider.Factory {
            override fun <T : androidx.lifecycle.ViewModel> create(modelClass: Class<T>): T {
                @Suppress("UNCHECKED_CAST")
                return EditEventViewModel(AppDatabase.getInstance(applicationContext), applicationContext, eventId) as T
            }
        })[EditEventViewModel::class.java]

        bindViews()
        observeState()
    }

    private lateinit var titleInput: EditText
    private lateinit var allDaySwitch: SwitchMaterial
    private lateinit var startTimeText: TextView
    private lateinit var endTimeText: TextView
    private lateinit var recurrenceText: TextView
    private lateinit var reminderText: TextView
    private lateinit var alarmSwitch: SwitchMaterial
    private lateinit var calendarAccountText: TextView
    private lateinit var timeZoneText: TextView
    private lateinit var locationInput: EditText
    private lateinit var noteInput: EditText

    // UI还原修复:类型切换从 MaterialButtonToggleGroup(横排文字按钮)改成按截图的
    // "图标+文字"四列样式,这里换成手动维护的列表,而不是某个现成控件的选中态。
    private lateinit var typeColumns: List<Pair<EventType, View>>
    private lateinit var typeIcons: Map<EventType, ImageView>
    private lateinit var typeLabels: Map<EventType, TextView>

    private fun bindViews() {
        titleInput = findViewById(R.id.input_title)
        allDaySwitch = findViewById(R.id.switch_all_day)
        startTimeText = findViewById(R.id.text_start_time)
        endTimeText = findViewById(R.id.text_end_time)
        recurrenceText = findViewById(R.id.text_recurrence)
        reminderText = findViewById(R.id.text_reminder)
        alarmSwitch = findViewById(R.id.switch_alarm_reminder)
        calendarAccountText = findViewById(R.id.text_calendar_account)
        timeZoneText = findViewById(R.id.text_timezone)
        locationInput = findViewById(R.id.input_location)
        noteInput = findViewById(R.id.input_note)

        calendarAccountText.text = "Muse提醒" // 固定展示,本项目只有这一个 Radicale 账户

        // 真机测试报告修复:页面标题之前在布局里写死"创建日程",编辑已有事件时也显示这个,
        // 容易让人误以为点的是"新建"而不是"编辑"。这里按是不是编辑模式动态设置。
        findViewById<TextView>(R.id.text_edit_event_title)?.text = if (intent.getStringExtra(EXTRA_EVENT_ID) != null) {
            "编辑日程"
        } else {
            "创建日程"
        }

        typeColumns = listOf(
            EventType.SCHEDULE to findViewById<View>(R.id.column_type_schedule),
            EventType.BIRTHDAY to findViewById<View>(R.id.column_type_birthday),
            EventType.ANNIVERSARY to findViewById<View>(R.id.column_type_anniversary),
            EventType.COUNTDOWN to findViewById<View>(R.id.column_type_countdown)
        )
        typeIcons = mapOf(
            EventType.SCHEDULE to findViewById(R.id.icon_type_schedule),
            EventType.BIRTHDAY to findViewById(R.id.icon_type_birthday),
            EventType.ANNIVERSARY to findViewById(R.id.icon_type_anniversary),
            EventType.COUNTDOWN to findViewById(R.id.icon_type_countdown)
        )
        typeLabels = mapOf(
            EventType.SCHEDULE to findViewById(R.id.label_type_schedule),
            EventType.BIRTHDAY to findViewById(R.id.label_type_birthday),
            EventType.ANNIVERSARY to findViewById(R.id.label_type_anniversary),
            EventType.COUNTDOWN to findViewById(R.id.label_type_countdown)
        )
        typeColumns.forEach { (type, column) ->
            column.setOnClickListener {
                // 修复:之前直接 viewModel.update{it.copy(type=type)},绕开了 changeType 方法,
                // 生日/纪念日自动套用"每年重复"的逻辑永远不会生效。现在真正调用它。
                viewModel.changeType(type)
            }
        }

        findViewById<android.view.View>(R.id.button_close).setOnClickListener { finish() }
        findViewById<android.view.View>(R.id.button_confirm).setOnClickListener {
            viewModel.save()
        }

        allDaySwitch.setOnCheckedChangeListener { _, checked ->
            if (isApplyingStateToViews) return@setOnCheckedChangeListener
            // 修复:之前直接 update{it.copy(isAllDay=checked)},绕开了 setAllDay 方法,
            // "开启全天时把开始/结束规范化成至少跨1天的日期"这条逻辑永远不会生效。
            viewModel.setAllDay(checked)
        }
        alarmSwitch.setOnCheckedChangeListener { _, checked ->
            if (isApplyingStateToViews) return@setOnCheckedChangeListener
            viewModel.update { it.copy(alarmReminderEnabled = checked) }
        }

        // 修复:标题/地点/备注原来完全没有实时写回,导致碰其他字段时被 observeState 覆盖掉。
        titleInput.addSimpleTextWatcher { text ->
            if (!isApplyingStateToViews) viewModel.update { it.copy(title = text) }
        }
        locationInput.addSimpleTextWatcher { text ->
            if (!isApplyingStateToViews) viewModel.update { it.copy(location = text) }
        }
        noteInput.addSimpleTextWatcher { text ->
            if (!isApplyingStateToViews) viewModel.update { it.copy(note = text) }
        }

        startTimeText.setOnClickListener { pickDateTime(isStart = true) }
        endTimeText.setOnClickListener { pickDateTime(isStart = false) }

        recurrenceText.setOnClickListener {
            val state = viewModel.formState.value ?: return@setOnClickListener
            // C1 修复:把事件的开始日期传给选择器,"每周/每月/每年"这些选项按这个日期推导,
            // 不是固定按"今天"。
            RecurrencePickerBottomSheet.show(supportFragmentManager, state.recurrenceRule, state.start.toLocalDate()) { newRule ->
                viewModel.changeRecurrenceRule(newRule)
            }
        }

        reminderText.setOnClickListener {
            val current = viewModel.formState.value?.reminders ?: emptyList()
            ReminderPickerBottomSheet.show(supportFragmentManager, current) { newReminders ->
                viewModel.update { it.copy(reminders = newReminders) }
            }
        }

        viewModel.saveResult.observe(this) { result ->
            result.onSuccess {
                Toast.makeText(this, "已保存", Toast.LENGTH_SHORT).show()
                finish()
            }.onFailure { e ->
                Toast.makeText(this, "保存失败: ${e.message}", Toast.LENGTH_LONG).show()
            }
        }

        // 修复:之前这个 LiveData 定义了、写入了,但从来没有被观察过,
        // "结束时间已自动调整""闹钟排程失败"这些提示用户完全看不到。
        viewModel.schedulingWarning.observe(this) { warning ->
            if (!warning.isNullOrBlank()) {
                Toast.makeText(this, warning, Toast.LENGTH_LONG).show()
            }
        }
    }

    /** 把四个类型列里,当前选中类型对应的图标+文字变成强调蓝,其余的恢复默认颜色。 */
    private fun applyTypeSelection(selected: EventType) {
        val accentColor = getColor(R.color.clite_accent_blue)
        val defaultColor = getColor(R.color.clite_text_primary)
        for (type in typeIcons.keys) {
            val isSelected = type == selected
            val color = if (isSelected) accentColor else defaultColor
            typeIcons[type]?.setColorFilter(color)
            typeLabels[type]?.setTextColor(color)
        }
    }

    private fun observeState() {
        viewModel.formState.observe(this) { state ->
            isApplyingStateToViews = true
            try {
                if (titleInput.text.toString() != state.title) titleInput.setText(state.title)
                allDaySwitch.isChecked = state.isAllDay
                // UI还原修复:原来的 MaterialButtonToggleGroup 选中态换成了手动给图标+文字
                // 着色,这里改成按当前类型把对应列高亮成强调蓝、其余列恢复成默认灰/白。
                applyTypeSelection(state.type)
                startTimeText.text = state.start.format(displayFormatter)
                endTimeText.text = state.end.format(displayFormatter)
                recurrenceText.text = recurrenceSummaryText(state.recurrenceRule)
                reminderText.text = reminderSummaryText(state.reminders)
                alarmSwitch.isChecked = state.alarmReminderEnabled
                timeZoneText.text = state.timeZoneId
                if (locationInput.text.toString() != state.location) locationInput.setText(state.location)
                if (noteInput.text.toString() != state.note) noteInput.setText(state.note)
            } finally {
                isApplyingStateToViews = false
            }
        }
    }

    /**
     * 修复:原来用 `base.withYear(year).withMonth(month + 1).withDayOfMonth(day)` 链式调用,
     * 中间任何一步落在不存在的日期上(比如原日期是1月31日、改选2月,`withMonth(2)` 会先
     * 对着"2月31日"求值)都会直接抛 DateTimeException 崩溃。改成一次性用
     * `LocalDate.of(year, month + 1, day)` 构造目标日期,不经过任何不合法的中间状态。
     */
    private fun pickDateTime(isStart: Boolean) {
        val state = viewModel.formState.value ?: return
        val base = if (isStart) state.start else state.end
        DatePickerDialog(this, { _, year, month, day ->
            TimePickerDialog(this, { _, hour, minute ->
                val newDate = java.time.LocalDate.of(year, month + 1, day)
                val newDateTime = LocalDateTime.of(newDate, java.time.LocalTime.of(hour, minute))
                viewModel.update {
                    if (isStart) it.copy(start = newDateTime) else it.copy(end = newDateTime)
                }
            }, base.hour, base.minute, true).show()
        }, base.year, base.monthValue - 1, base.dayOfMonth).show()
    }

    private fun recurrenceSummaryText(rule: com.example.calendarlite.recurrence.RecurrenceRule): String {
        return when (rule) {
            is com.example.calendarlite.recurrence.RecurrenceRule.None -> "一次性活动"
            is com.example.calendarlite.recurrence.RecurrenceRule.Daily -> "每天"
            is com.example.calendarlite.recurrence.RecurrenceRule.Weekdays -> "周一至周五"
            is com.example.calendarlite.recurrence.RecurrenceRule.Weekly ->
                "每周(" + rule.daysOfWeek.joinToString("、") { weekdayCn(it) } + ")"
            is com.example.calendarlite.recurrence.RecurrenceRule.MonthlyLastWeekday ->
                "每月最后一个${weekdayCn(rule.dayOfWeek)}"
            is com.example.calendarlite.recurrence.RecurrenceRule.MonthlyByDayOfMonth -> "每月${rule.day}日"
            is com.example.calendarlite.recurrence.RecurrenceRule.Yearly -> "每年${rule.month}月${rule.day}日"
            is com.example.calendarlite.recurrence.RecurrenceRule.Custom -> "自定义"
        }
    }

    private fun weekdayCn(day: java.time.DayOfWeek): String = when (day) {
        java.time.DayOfWeek.MONDAY -> "周一"
        java.time.DayOfWeek.TUESDAY -> "周二"
        java.time.DayOfWeek.WEDNESDAY -> "周三"
        java.time.DayOfWeek.THURSDAY -> "周四"
        java.time.DayOfWeek.FRIDAY -> "周五"
        java.time.DayOfWeek.SATURDAY -> "周六"
        java.time.DayOfWeek.SUNDAY -> "周日"
    }

    private fun reminderSummaryText(reminders: List<ReminderSelection>): String {
        if (reminders.isEmpty()) return "不提醒"
        return reminders.joinToString(", ") { selection ->
            when (selection.offsetType) {
                com.example.calendarlite.data.ReminderOffsetType.AT_START -> "开始时"
                com.example.calendarlite.data.ReminderOffsetType.BEFORE_5_MIN -> "提前5分钟"
                com.example.calendarlite.data.ReminderOffsetType.BEFORE_10_MIN -> "提前10分钟"
                com.example.calendarlite.data.ReminderOffsetType.BEFORE_15_MIN -> "提前15分钟"
                com.example.calendarlite.data.ReminderOffsetType.BEFORE_30_MIN -> "提前30分钟"
                com.example.calendarlite.data.ReminderOffsetType.BEFORE_1_HOUR -> "提前1小时"
                com.example.calendarlite.data.ReminderOffsetType.BEFORE_1_DAY -> "提前1天"
                com.example.calendarlite.data.ReminderOffsetType.BEFORE_2_DAY -> "提前2天"
                com.example.calendarlite.data.ReminderOffsetType.BEFORE_1_WEEK -> "提前1周"
                com.example.calendarlite.data.ReminderOffsetType.CUSTOM -> "提前${selection.customMinutes ?: 0}分钟(自定义)"
            }
        }
    }
}

/** 简化版 TextWatcher 扩展,只关心"文本变成了什么",不需要 before/after 的下标信息。 */
private fun EditText.addSimpleTextWatcher(onChanged: (String) -> Unit) {
    addTextChangedListener(object : TextWatcher {
        override fun beforeTextChanged(s: CharSequence?, start: Int, count: Int, after: Int) {}
        override fun onTextChanged(s: CharSequence?, start: Int, before: Int, count: Int) {}
        override fun afterTextChanged(s: Editable?) {
            onChanged(s?.toString() ?: "")
        }
    })
}
