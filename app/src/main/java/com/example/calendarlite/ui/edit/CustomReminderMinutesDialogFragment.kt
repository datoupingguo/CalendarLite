package com.example.calendarlite.ui.edit

import android.app.Dialog
import android.os.Bundle
import android.widget.NumberPicker
import android.widget.Spinner
import android.widget.ArrayAdapter
import android.widget.LinearLayout
import androidx.fragment.app.DialogFragment
import androidx.fragment.app.FragmentManager

/**
 * 提醒的"自定义"子页:分钟/小时/天滚轮,对应截图里的时间轮选择器。
 * 用 NumberPicker(数值) + Spinner(单位)组合模拟"滚轮",不是像截图那样的原生滚轮视觉,
 * 但交互效果等价(选数值+选单位),视觉细节属于后续可以再抠的部分。
 */
class CustomReminderMinutesDialogFragment : DialogFragment() {

    private var onConfirmed: ((Int) -> Unit)? = null
    private var initialMinutes: Int = 180 // 默认3小时,对应截图示例

    companion object {
        fun show(fragmentManager: FragmentManager, initialMinutes: Int, onConfirmed: (Int) -> Unit) {
            CustomReminderMinutesDialogFragment().apply {
                this.initialMinutes = initialMinutes
                this.onConfirmed = onConfirmed
            }.show(fragmentManager, "custom_reminder_minutes")
        }
    }

    override fun onCreateDialog(savedInstanceState: Bundle?): Dialog {
        val units = listOf("分钟" to 1, "小时" to 60, "天" to 24 * 60)
        var unitIndex = units.indexOfFirst { initialMinutes % it.second == 0 && initialMinutes / it.second in 1..59 }
        if (unitIndex < 0) unitIndex = 0
        val initialAmount = (initialMinutes / units[unitIndex].second).coerceIn(1, 59)

        val amountPicker = NumberPicker(requireContext()).apply {
            minValue = 1
            maxValue = 59
            value = initialAmount
        }
        val unitSpinner = Spinner(requireContext()).apply {
            adapter = ArrayAdapter(requireContext(), android.R.layout.simple_spinner_dropdown_item, units.map { it.first })
            setSelection(unitIndex)
        }

        val container = LinearLayout(requireContext()).apply {
            orientation = LinearLayout.HORIZONTAL
            setPadding(32, 16, 32, 16)
            addView(amountPicker)
            addView(unitSpinner)
        }

        return android.app.AlertDialog.Builder(requireContext())
            .setTitle("提前多久提醒")
            .setView(container)
            .setPositiveButton("确定") { _, _ ->
                val minutes = amountPicker.value * units[unitSpinner.selectedItemPosition].second
                onConfirmed?.invoke(minutes)
            }
            .setNegativeButton("取消", null)
            .create()
    }
}
