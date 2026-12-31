package com.example.calendarlite.ui.detail

import android.os.Bundle
import android.view.LayoutInflater
import android.view.View
import android.view.ViewGroup
import android.widget.TextView
import android.widget.Toast
import androidx.fragment.app.Fragment
import androidx.fragment.app.viewModels
import com.example.calendarlite.R
import com.example.calendarlite.ui.edit.EditEventActivity
import com.google.android.material.switchmaterial.SwitchMaterial
import java.time.LocalDateTime

/**
 * 事件详情弹层的单页(一个 事件+具体发生日期 对应一页),放进 ViewPager2 实现左右滑动切天。
 *
 * 【依据截图】彩色头部(标题+相对日期时间)、备注区带"更多"展开、日历账户行、
 * 提醒行(逗号拼接)、闹钟提醒开关、底部编辑/删除图标按钮。
 * 【未实现】"更多"展开的具体交互(备注超过几行才出现"更多"、展开后是否有动画)
 * 只做了简单的"点一下在全文/截断之间切换",没有按截图里的确切行数阈值调过。
 */
class EventDetailPageFragment : Fragment() {

    companion object {
        private const val ARG_EVENT_ID = "arg_event_id"
        private const val ARG_OCCURRENCE_START = "arg_occurrence_start"

        fun newInstance(eventId: String, occurrenceStart: LocalDateTime): EventDetailPageFragment {
            return EventDetailPageFragment().apply {
                arguments = Bundle().apply {
                    putString(ARG_EVENT_ID, eventId)
                    putString(ARG_OCCURRENCE_START, occurrenceStart.toString())
                }
            }
        }
    }

    private val viewModel: EventDetailViewModel by viewModels()
    private var noteExpanded = false

    override fun onCreateView(inflater: LayoutInflater, container: ViewGroup?, savedInstanceState: Bundle?): View {
        return inflater.inflate(R.layout.fragment_event_detail_page, container, false)
    }

    override fun onViewCreated(view: View, savedInstanceState: Bundle?) {
        super.onViewCreated(view, savedInstanceState)
        val eventId = requireArguments().getString(ARG_EVENT_ID)!!
        val occurrenceStart = LocalDateTime.parse(requireArguments().getString(ARG_OCCURRENCE_START)!!)

        val titleText = view.findViewById<TextView>(R.id.text_detail_title)
        val timeRangeText = view.findViewById<TextView>(R.id.text_detail_time_range)
        val noteText = view.findViewById<TextView>(R.id.text_detail_note)
        val moreButton = view.findViewById<TextView>(R.id.button_note_more)
        val calendarAccountText = view.findViewById<TextView>(R.id.text_detail_calendar_account)
        val reminderText = view.findViewById<TextView>(R.id.text_detail_reminder)
        val alarmSwitch = view.findViewById<SwitchMaterial>(R.id.switch_detail_alarm)
        val editButton = view.findViewById<View>(R.id.button_detail_edit)
        val deleteButton = view.findViewById<View>(R.id.button_detail_delete)
        val closeButton = view.findViewById<View>(R.id.button_detail_close)

        viewModel.state.observe(viewLifecycleOwner) { state ->
            if (state == null) return@observe
            titleText.text = state.event.title
            timeRangeText.text = EventDetailDateFormatter.formatRelativeDateTimeRange(
                state.occurrenceStart, state.occurrenceEnd, state.event.isAllDay
            )
            noteText.text = state.event.note
            noteText.maxLines = if (noteExpanded) Int.MAX_VALUE else 2
            moreButton.visibility = if (state.event.note.length > 30) View.VISIBLE else View.GONE
            calendarAccountText.text = "Muse提醒"
            reminderText.text = if (state.reminders.isEmpty()) "不提醒" else reminderSummary(state.reminders.map { it.offsetType })
            alarmSwitch.isChecked = state.event.alarmReminderEnabled
            // 闹钟提醒开关在详情页目前是只读展示,真正改这个值要进编辑页——
            // 详情页直接改这个开关会牵扯"要不要立即重排闹钟"的问题,先不在详情页做这个交互。
            alarmSwitch.isEnabled = false
        }

        viewModel.deleted.observe(viewLifecycleOwner) { deleted ->
            if (deleted) {
                Toast.makeText(requireContext(), "已删除", Toast.LENGTH_SHORT).show()
                (parentFragment as? EventDetailPagerBottomSheet)?.dismiss()
            }
        }

        moreButton.setOnClickListener {
            noteExpanded = !noteExpanded
            noteText.maxLines = if (noteExpanded) Int.MAX_VALUE else 2
            moreButton.text = if (noteExpanded) "收起" else "更多"
        }

        editButton.setOnClickListener {
            val intent = android.content.Intent(requireContext(), EditEventActivity::class.java)
            intent.putExtra(EditEventActivity.EXTRA_EVENT_ID, eventId)
            startActivity(intent)
        }

        deleteButton.setOnClickListener {
            android.app.AlertDialog.Builder(requireContext())
                .setMessage("确定删除这条日程吗?")
                .setPositiveButton("删除") { _, _ -> viewModel.delete() }
                .setNegativeButton("取消", null)
                .show()
        }

        closeButton.setOnClickListener {
            (parentFragment as? EventDetailPagerBottomSheet)?.dismiss()
        }

        viewModel.load(eventId, occurrenceStart)
    }

    private fun reminderSummary(types: List<com.example.calendarlite.data.ReminderOffsetType>): String {
        return types.joinToString(", ") {
            when (it) {
                com.example.calendarlite.data.ReminderOffsetType.AT_START -> "开始时"
                com.example.calendarlite.data.ReminderOffsetType.BEFORE_5_MIN -> "提前5分钟"
                com.example.calendarlite.data.ReminderOffsetType.BEFORE_10_MIN -> "提前10分钟"
                com.example.calendarlite.data.ReminderOffsetType.BEFORE_15_MIN -> "提前15分钟"
                com.example.calendarlite.data.ReminderOffsetType.BEFORE_30_MIN -> "提前30分钟"
                com.example.calendarlite.data.ReminderOffsetType.BEFORE_1_HOUR -> "提前1小时"
                com.example.calendarlite.data.ReminderOffsetType.BEFORE_1_DAY -> "提前1天"
                com.example.calendarlite.data.ReminderOffsetType.BEFORE_2_DAY -> "提前2天"
                com.example.calendarlite.data.ReminderOffsetType.BEFORE_1_WEEK -> "提前1周"
                com.example.calendarlite.data.ReminderOffsetType.CUSTOM -> "自定义提醒"
            }
        }
    }
}
