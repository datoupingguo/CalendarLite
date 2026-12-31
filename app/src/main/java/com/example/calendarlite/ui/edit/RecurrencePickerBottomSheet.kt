package com.example.calendarlite.ui.edit

import android.app.Dialog
import android.os.Bundle
import androidx.fragment.app.DialogFragment
import androidx.fragment.app.FragmentManager
import com.example.calendarlite.recurrence.RecurrenceRule
import java.time.LocalDate
import java.time.DayOfWeek

/**
 * 重复规则选择器一级列表。选"自定义"会再打开 [CustomRecurrenceDialogFragment]
 * 让用户真正配置频率/间隔/结束条件,不再是写死的占位规则。
 *
 * 同行审查 C1 修复:选项原来一律基于 `LocalDate.now()`(今天)推导,事件开始日期
 * 不是今天时,"每周""每月""每年"这些规则会算错(比如事件明明是周四的,却按"今天"
 * 是周二生成了"每周二"的规则)。现在改为接收调用方传入的事件开始日期,所有选项
 * 都基于这个日期推导。
 */
class RecurrencePickerBottomSheet : DialogFragment() {

    private var currentRule: RecurrenceRule = RecurrenceRule.None
    private var referenceDate: LocalDate = LocalDate.now()
    private var onPicked: ((RecurrenceRule) -> Unit)? = null

    companion object {
        fun show(
            fragmentManager: FragmentManager,
            current: RecurrenceRule,
            referenceDate: LocalDate,
            onPicked: (RecurrenceRule) -> Unit
        ) {
            RecurrencePickerBottomSheet().apply {
                this.currentRule = current
                this.referenceDate = referenceDate
                this.onPicked = onPicked
            }.show(fragmentManager, "recurrence_picker")
        }
    }

    override fun onCreateDialog(savedInstanceState: Bundle?): Dialog {
        val weekdayCn = mapOf(
            DayOfWeek.MONDAY to "周一", DayOfWeek.TUESDAY to "周二", DayOfWeek.WEDNESDAY to "周三",
            DayOfWeek.THURSDAY to "周四", DayOfWeek.FRIDAY to "周五", DayOfWeek.SATURDAY to "周六", DayOfWeek.SUNDAY to "周日"
        )
        val refWeekday = weekdayCn[referenceDate.dayOfWeek] ?: "周X"

        val options = listOf<Pair<String, (() -> RecurrenceRule)?>>(
            "一次性活动" to { RecurrenceRule.None },
            "每天" to { RecurrenceRule.Daily() },
            "周一至周五" to { RecurrenceRule.Weekdays() },
            "每周(每周$refWeekday)" to { RecurrenceRule.Weekly(setOf(referenceDate.dayOfWeek)) },
            "每月(每月最后一个$refWeekday)" to { RecurrenceRule.MonthlyLastWeekday(referenceDate.dayOfWeek) },
            "每月(${referenceDate.dayOfMonth}日)" to { RecurrenceRule.MonthlyByDayOfMonth(referenceDate.dayOfMonth) },
            "每年(${referenceDate.monthValue}月${referenceDate.dayOfMonth}日)" to { RecurrenceRule.Yearly(referenceDate.monthValue, referenceDate.dayOfMonth) },
            "自定义" to null // null 表示走自定义子页,不是直接返回一个规则
        )

        return android.app.AlertDialog.Builder(requireContext())
            .setTitle("重复")
            .setItems(options.map { it.first }.toTypedArray()) { _, index ->
                val factory = options[index].second
                if (factory != null) {
                    onPicked?.invoke(factory())
                } else {
                    val initialCustom = currentRule as? RecurrenceRule.Custom
                        ?: RecurrenceRule.Custom(RecurrenceRule.Frequency.DAILY, 1)
                    CustomRecurrenceDialogFragment.show(parentFragmentManager, initialCustom) { customRule ->
                        onPicked?.invoke(customRule)
                    }
                }
            }
            .create()
    }
}
