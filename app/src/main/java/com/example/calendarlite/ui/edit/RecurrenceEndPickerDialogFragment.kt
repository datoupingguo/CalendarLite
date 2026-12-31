package com.example.calendarlite.ui.edit

import android.app.Dialog
import android.app.DatePickerDialog
import android.os.Bundle
import android.widget.EditText
import android.widget.LinearLayout
import android.widget.RadioButton
import android.widget.RadioGroup
import android.widget.TextView
import androidx.fragment.app.DialogFragment
import androidx.fragment.app.FragmentManager
import com.example.calendarlite.recurrence.RecurrenceEnd
import java.time.LocalDate
import java.time.format.DateTimeFormatter

/**
 * "结束重复"子页:永不 / 到某个时间 / 到第几次。
 * 是 [CustomRecurrenceDialogFragment] 的下一级,也是普通(非自定义)重复规则未来要复用的——
 * 目前 [RecurrencePickerBottomSheet] 里的几个常见选项还是写死 RecurrenceEnd.Never,
 * 没有接这个子页,这是已知的后续可以统一接入的地方,不是忘了。
 */
class RecurrenceEndPickerDialogFragment : DialogFragment() {

    private var initialEnd: RecurrenceEnd = RecurrenceEnd.Never
    private var onConfirmed: ((RecurrenceEnd) -> Unit)? = null

    companion object {
        fun show(fragmentManager: FragmentManager, initialEnd: RecurrenceEnd, onConfirmed: (RecurrenceEnd) -> Unit) {
            RecurrenceEndPickerDialogFragment().apply {
                this.initialEnd = initialEnd
                this.onConfirmed = onConfirmed
            }.show(fragmentManager, "recurrence_end_picker")
        }
    }

    override fun onCreateDialog(savedInstanceState: Bundle?): Dialog {
        val formatter = DateTimeFormatter.ofPattern("yyyy-MM-dd")
        var pickedUntilDate: LocalDate = (initialEnd as? RecurrenceEnd.Until)?.date ?: LocalDate.now().plusMonths(1)
        var pickedCount: Int = (initialEnd as? RecurrenceEnd.Count)?.times ?: 10

        val radioGroup = RadioGroup(requireContext()).apply { orientation = RadioGroup.VERTICAL }
        // 程序创建的 View 默认 id 都是 View.NO_ID(-1),三个 RadioButton 不手动生成唯一 id 的话,
        // RadioGroup 没法区分到底选中了哪一个(check()/checkedRadioButtonId 都会错乱)。
        val radioNever = RadioButton(requireContext()).apply { id = android.view.View.generateViewId(); text = "永不" }
        val radioUntil = RadioButton(requireContext()).apply { id = android.view.View.generateViewId(); text = "到某个时间" }
        val untilDateText = TextView(requireContext()).apply {
            text = pickedUntilDate.format(formatter)
            setPadding(64, 0, 0, 16)
            setOnClickListener {
                DatePickerDialog(requireContext(), { _, y, m, d ->
                    pickedUntilDate = LocalDate.of(y, m + 1, d)
                    text = pickedUntilDate.format(formatter)
                }, pickedUntilDate.year, pickedUntilDate.monthValue - 1, pickedUntilDate.dayOfMonth).show()
            }
        }
        val radioCount = RadioButton(requireContext()).apply { id = android.view.View.generateViewId(); text = "到第几次" }
        val countInput = EditText(requireContext()).apply {
            inputType = android.text.InputType.TYPE_CLASS_NUMBER
            setText(pickedCount.toString())
            setPadding(64, 0, 0, 0)
        }

        radioGroup.addView(radioNever)
        radioGroup.addView(radioUntil)
        radioGroup.addView(untilDateText)
        radioGroup.addView(radioCount)
        radioGroup.addView(countInput)

        radioGroup.check(
            when (initialEnd) {
                is RecurrenceEnd.Never -> radioNever.id
                is RecurrenceEnd.Until -> radioUntil.id
                is RecurrenceEnd.Count -> radioCount.id
            }
        )

        val container = LinearLayout(requireContext()).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(32, 16, 32, 16)
            addView(radioGroup)
        }

        return android.app.AlertDialog.Builder(requireContext())
            .setTitle("结束重复")
            .setView(container)
            .setPositiveButton("确定") { _, _ ->
                val end = when (radioGroup.checkedRadioButtonId) {
                    radioUntil.id -> RecurrenceEnd.Until(pickedUntilDate)
                    radioCount.id -> RecurrenceEnd.Count(countInput.text.toString().toIntOrNull() ?: 1)
                    else -> RecurrenceEnd.Never
                }
                onConfirmed?.invoke(end)
            }
            .setNegativeButton("取消", null)
            .create()
    }
}
