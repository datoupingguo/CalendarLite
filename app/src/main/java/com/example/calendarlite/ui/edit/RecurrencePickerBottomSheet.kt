package com.example.calendarlite.ui.edit

import android.app.Dialog
import android.os.Bundle
import android.widget.LinearLayout
import android.widget.TextView
import androidx.fragment.app.DialogFragment
import androidx.fragment.app.FragmentManager
import com.example.calendarlite.R
import com.example.calendarlite.recurrence.RecurrenceRule
import java.time.LocalDate
import java.time.DayOfWeek

/**
 * 重复规则选择器一级列表。选"自定义"会再打开 [CustomRecurrenceDialogFragment]
 * 让用户真正配置频率/间隔/结束条件,不再是写死的占位规则。
 *
 * UI还原修复:之前是系统 AlertDialog 的单选列表弹窗,现在按截图(05-repeat-picker.png)
 * 改成全屏、左上角返回箭头、大号标题+圆角卡片列表,选中项文字变蓝并带勾选图标。
 * 点哪个选项就立即生效并关闭页面,不需要额外的"确定"按钮,这点和截图行为一致。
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
        val dialog = Dialog(requireContext(), android.R.style.Theme_Black_NoTitleBar_Fullscreen)
        val view = layoutInflater.inflate(R.layout.dialog_full_screen_picker, null)
        dialog.setContentView(view)

        view.findViewById<TextView>(R.id.text_picker_title).text = "重复"
        view.findViewById<android.view.View>(R.id.button_picker_back).setOnClickListener { dialog.dismiss() }
        val container = view.findViewById<LinearLayout>(R.id.container_picker_options)

        val weekdayCn = mapOf(
            DayOfWeek.MONDAY to "周一", DayOfWeek.TUESDAY to "周二", DayOfWeek.WEDNESDAY to "周三",
            DayOfWeek.THURSDAY to "周四", DayOfWeek.FRIDAY to "周五", DayOfWeek.SATURDAY to "周六", DayOfWeek.SUNDAY to "周日"
        )
        val refWeekday = weekdayCn[referenceDate.dayOfWeek] ?: "周X"

        data class Option(val label: String, val matches: (RecurrenceRule) -> Boolean, val factory: (() -> RecurrenceRule)?)

        val options = listOf(
            Option("一次性活动", { it is RecurrenceRule.None }) { RecurrenceRule.None },
            Option("每天", { it is RecurrenceRule.Daily }) { RecurrenceRule.Daily() },
            Option("周一至周五", { it is RecurrenceRule.Weekdays }) { RecurrenceRule.Weekdays() },
            Option("每周(每周的$refWeekday)", { it is RecurrenceRule.Weekly }) { RecurrenceRule.Weekly(setOf(referenceDate.dayOfWeek)) },
            Option("每月(每月的最后一个$refWeekday)", { it is RecurrenceRule.MonthlyLastWeekday }) { RecurrenceRule.MonthlyLastWeekday(referenceDate.dayOfWeek) },
            Option("每月(${referenceDate.dayOfMonth}日)", { it is RecurrenceRule.MonthlyByDayOfMonth }) { RecurrenceRule.MonthlyByDayOfMonth(referenceDate.dayOfMonth) },
            Option("每年(${referenceDate.monthValue}月${referenceDate.dayOfMonth}日)", { it is RecurrenceRule.Yearly }) { RecurrenceRule.Yearly(referenceDate.monthValue, referenceDate.dayOfMonth) },
            Option("自定义", { it is RecurrenceRule.Custom }, null)
        )

        for (option in options) {
            val isSelected = option.matches(currentRule)
            container.addView(
                PickerCardViews.singleSelectRow(requireContext(), option.label, isSelected) {
                    if (option.factory != null) {
                        onPicked?.invoke(option.factory.invoke())
                        dialog.dismiss()
                    } else {
                        val initialCustom = currentRule as? RecurrenceRule.Custom
                            ?: RecurrenceRule.Custom(RecurrenceRule.Frequency.DAILY, 1)
                        CustomRecurrenceDialogFragment.show(parentFragmentManager, initialCustom) { customRule ->
                            onPicked?.invoke(customRule)
                            dialog.dismiss()
                        }
                    }
                }
            )
        }

        return dialog
    }
}
