package com.example.calendarlite.ui.edit

import android.app.Dialog
import android.os.Bundle
import android.widget.ArrayAdapter
import android.widget.LinearLayout
import android.widget.NumberPicker
import android.widget.Spinner
import android.widget.TextView
import androidx.fragment.app.DialogFragment
import androidx.fragment.app.FragmentManager
import com.example.calendarlite.recurrence.RecurrenceEnd
import com.example.calendarlite.recurrence.RecurrenceRule

/**
 * "自定义重复"子页:频率下拉(天/周/月/年) + "每 N"步进器,
 * 确认后再进一级"结束重复"子页([RecurrenceEndPickerDialogFragment])。
 * 对应截图里"事件将会每天重复提醒"这类提示文案,这里简化成固定模板文案,
 * 没有针对每种频率分别打磨措辞。
 */
class CustomRecurrenceDialogFragment : DialogFragment() {

    private var initialRule: RecurrenceRule.Custom = RecurrenceRule.Custom(RecurrenceRule.Frequency.DAILY, 1)
    private var onConfirmed: ((RecurrenceRule.Custom) -> Unit)? = null

    companion object {
        fun show(fragmentManager: FragmentManager, initial: RecurrenceRule.Custom, onConfirmed: (RecurrenceRule.Custom) -> Unit) {
            CustomRecurrenceDialogFragment().apply {
                this.initialRule = initial
                this.onConfirmed = onConfirmed
            }.show(fragmentManager, "custom_recurrence")
        }
    }

    override fun onCreateDialog(savedInstanceState: Bundle?): Dialog {
        val frequencies = listOf(
            RecurrenceRule.Frequency.DAILY to "天",
            RecurrenceRule.Frequency.WEEKLY to "周",
            RecurrenceRule.Frequency.MONTHLY to "月",
            RecurrenceRule.Frequency.YEARLY to "年"
        )
        val initialFreqIndex = frequencies.indexOfFirst { it.first == initialRule.frequency }.coerceAtLeast(0)

        val freqSpinner = Spinner(requireContext()).apply {
            adapter = ArrayAdapter(requireContext(), android.R.layout.simple_spinner_dropdown_item, frequencies.map { it.second })
            setSelection(initialFreqIndex)
        }
        val intervalPicker = NumberPicker(requireContext()).apply {
            minValue = 1
            maxValue = 99
            value = initialRule.interval.coerceIn(1, 99)
        }
        val hintText = TextView(requireContext())

        fun updateHint() {
            val unit = frequencies[freqSpinner.selectedItemPosition].second
            hintText.text = "事件将会每${intervalPicker.value}${unit}重复提醒"
        }
        updateHint()
        freqSpinner.setOnItemSelectedListener(object : android.widget.AdapterView.OnItemSelectedListener {
            override fun onItemSelected(parent: android.widget.AdapterView<*>?, view: android.view.View?, position: Int, id: Long) = updateHint()
            override fun onNothingSelected(parent: android.widget.AdapterView<*>?) {}
        })
        intervalPicker.setOnValueChangedListener { _, _, _ -> updateHint() }

        var pickedEnd: RecurrenceEnd = initialRule.end

        val container = LinearLayout(requireContext()).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(32, 16, 32, 16)
            addView(LinearLayout(context).apply {
                orientation = LinearLayout.HORIZONTAL
                addView(TextView(context).apply { text = "每"; gravity = android.view.Gravity.CENTER_VERTICAL })
                addView(intervalPicker)
                addView(freqSpinner)
            })
            addView(hintText)
            addView(TextView(context).apply {
                text = "结束重复 >"
                setPadding(0, 24, 0, 0)
                setOnClickListener {
                    RecurrenceEndPickerDialogFragment.show(parentFragmentManager, pickedEnd) { end ->
                        pickedEnd = end
                        text = "结束重复 > ${endSummary(end)}"
                    }
                }
            })
        }

        return android.app.AlertDialog.Builder(requireContext())
            .setTitle("自定义重复")
            .setView(container)
            .setPositiveButton("确定") { _, _ ->
                onConfirmed?.invoke(
                    RecurrenceRule.Custom(
                        frequency = frequencies[freqSpinner.selectedItemPosition].first,
                        interval = intervalPicker.value,
                        end = pickedEnd
                    )
                )
            }
            .setNegativeButton("取消", null)
            .create()
    }

    private fun endSummary(end: RecurrenceEnd): String = when (end) {
        is RecurrenceEnd.Never -> "永不"
        is RecurrenceEnd.Until -> "到 ${end.date}"
        is RecurrenceEnd.Count -> "共${end.times}次"
    }
}
