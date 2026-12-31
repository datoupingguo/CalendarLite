package com.example.calendarlite.ui.edit

import android.app.Dialog
import android.os.Bundle
import androidx.fragment.app.DialogFragment
import androidx.fragment.app.FragmentManager
import com.example.calendarlite.data.ReminderOffsetType

/**
 * 提醒选择器(多选,支持"双提醒")。
 * 勾选"自定义"后确认时会再弹一个时间轮子页([CustomReminderMinutesDialogFragment])
 * 让用户选具体提前多久,选完才真正把这条自定义提醒加入结果——不再是写死占位值。
 */
class ReminderPickerBottomSheet : DialogFragment() {

    private var currentSelection: List<ReminderSelection> = emptyList()
    private var onPicked: ((List<ReminderSelection>) -> Unit)? = null

    companion object {
        fun show(
            fragmentManager: FragmentManager,
            current: List<ReminderSelection>,
            onPicked: (List<ReminderSelection>) -> Unit
        ) {
            ReminderPickerBottomSheet().apply {
                this.currentSelection = current
                this.onPicked = onPicked
            }.show(fragmentManager, "reminder_picker")
        }
    }

    override fun onCreateDialog(savedInstanceState: Bundle?): Dialog {
        val allOptions = listOf(
            ReminderOffsetType.AT_START to "开始时",
            ReminderOffsetType.BEFORE_5_MIN to "提前5分钟",
            ReminderOffsetType.BEFORE_10_MIN to "提前10分钟",
            ReminderOffsetType.BEFORE_15_MIN to "提前15分钟",
            ReminderOffsetType.BEFORE_30_MIN to "提前30分钟",
            ReminderOffsetType.BEFORE_1_HOUR to "提前1小时",
            ReminderOffsetType.BEFORE_1_DAY to "提前1天",
            ReminderOffsetType.BEFORE_2_DAY to "提前2天",
            ReminderOffsetType.BEFORE_1_WEEK to "提前1周",
            ReminderOffsetType.CUSTOM to "自定义"
        )

        val selectedTypes = currentSelection.map { it.offsetType }.toMutableList()
        val existingCustomMinutes = currentSelection.firstOrNull { it.offsetType == ReminderOffsetType.CUSTOM }?.customMinutes ?: 180
        val checkedItems = allOptions.map { selectedTypes.contains(it.first) }.toBooleanArray()

        return android.app.AlertDialog.Builder(requireContext())
            .setTitle("提醒")
            .setMultiChoiceItems(allOptions.map { it.second }.toTypedArray(), checkedItems) { _, index, isChecked ->
                val type = allOptions[index].first
                if (isChecked) {
                    if (!selectedTypes.contains(type)) selectedTypes.add(type)
                } else {
                    selectedTypes.remove(type)
                }
            }
            .setPositiveButton("确定") { _, _ ->
                finishSelection(selectedTypes, existingCustomMinutes)
            }
            .setNegativeButton("取消", null)
            .create()
    }

    private fun finishSelection(selectedTypes: List<ReminderOffsetType>, existingCustomMinutes: Int) {
        if (selectedTypes.contains(ReminderOffsetType.CUSTOM)) {
            // 勾了自定义,要再问一次具体提前多久,问完才真正提交结果。
            CustomReminderMinutesDialogFragment.show(parentFragmentManager, existingCustomMinutes) { minutes ->
                val result = selectedTypes.map { type ->
                    if (type == ReminderOffsetType.CUSTOM) ReminderSelection(type, minutes)
                    else ReminderSelection(type)
                }
                onPicked?.invoke(result)
            }
        } else {
            onPicked?.invoke(selectedTypes.map { ReminderSelection(it) })
        }
    }
}
