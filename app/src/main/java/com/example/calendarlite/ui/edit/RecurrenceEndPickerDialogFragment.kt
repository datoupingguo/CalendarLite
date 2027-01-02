package com.example.calendarlite.ui.edit

import android.app.Dialog
import android.app.DatePickerDialog
import android.os.Bundle
import android.widget.EditText
import android.widget.LinearLayout
import android.widget.TextView
import androidx.fragment.app.DialogFragment
import androidx.fragment.app.FragmentManager
import com.example.calendarlite.R
import com.example.calendarlite.recurrence.RecurrenceEnd
import java.time.LocalDate

/**
 * "结束重复"子页:永不 / 到某个时间 / 到第几次。
 * 是 [CustomRecurrenceDialogFragment] 的下一级,也是普通(非自定义)重复规则未来要
 * 复用的地方——目前 [RecurrencePickerBottomSheet] 里的几个常见选项还是写死
 * RecurrenceEnd.Never,没有接这个子页,这是已知的后续可以统一接入的地方,不是忘了。
 *
 * UI还原修复:之前是系统 AlertDialog + RadioGroup,现在按截图(24-repeat-end.png)
 * 改成全屏卡片列表。"到某个时间"点了直接弹系统日期选择器、选完立即生效并关闭;
 * "到第几次"点了弹一个数字输入的小对话框,输完确定立即生效并关闭——截图里没有额外
 * 的"确定"按钮,这个行为和重复规则一级列表保持一致。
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
        val dialog = Dialog(requireContext(), android.R.style.Theme_Black_NoTitleBar_Fullscreen)
        val view = layoutInflater.inflate(R.layout.dialog_full_screen_picker, null)
        dialog.setContentView(view)

        view.findViewById<TextView>(R.id.text_picker_title).text = "结束重复"
        view.findViewById<android.view.View>(R.id.button_picker_back).setOnClickListener { dialog.dismiss() }
        val container = view.findViewById<LinearLayout>(R.id.container_picker_options)

        container.addView(
            PickerCardViews.singleSelectRow(requireContext(), "永不", initialEnd is RecurrenceEnd.Never) {
                onConfirmed?.invoke(RecurrenceEnd.Never)
                dialog.dismiss()
            }
        )
        container.addView(
            PickerCardViews.singleSelectRow(requireContext(), "时间", initialEnd is RecurrenceEnd.Until) {
                val initialDate = (initialEnd as? RecurrenceEnd.Until)?.date ?: LocalDate.now().plusMonths(1)
                DatePickerDialog(requireContext(), { _, y, m, d ->
                    onConfirmed?.invoke(RecurrenceEnd.Until(LocalDate.of(y, m + 1, d)))
                    dialog.dismiss()
                }, initialDate.year, initialDate.monthValue - 1, initialDate.dayOfMonth).show()
            }
        )
        container.addView(
            PickerCardViews.singleSelectRow(requireContext(), "次数", initialEnd is RecurrenceEnd.Count) {
                val initialCount = (initialEnd as? RecurrenceEnd.Count)?.times ?: 10
                val input = EditText(requireContext()).apply {
                    inputType = android.text.InputType.TYPE_CLASS_NUMBER
                    setText(initialCount.toString())
                }
                android.app.AlertDialog.Builder(requireContext())
                    .setTitle("重复次数")
                    .setView(input)
                    .setPositiveButton("确定") { _, _ ->
                        onConfirmed?.invoke(RecurrenceEnd.Count(input.text.toString().toIntOrNull() ?: 1))
                        dialog.dismiss()
                    }
                    .setNegativeButton("取消", null)
                    .show()
            }
        )

        return dialog
    }
}
