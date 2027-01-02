package com.example.calendarlite.ui.edit

import android.app.Dialog
import android.os.Bundle
import android.widget.EditText
import android.widget.LinearLayout
import android.widget.TextView
import androidx.fragment.app.DialogFragment
import androidx.fragment.app.FragmentManager
import com.example.calendarlite.R
import com.example.calendarlite.recurrence.RecurrenceEnd
import com.example.calendarlite.recurrence.RecurrenceRule

/**
 * "自定义重复"子页:频率下拉 + "每 N"步进器,确认后再进一级"结束重复"子页
 * ([RecurrenceEndPickerDialogFragment])。对应截图里"事件将会每天重复提醒"这类提示文案,
 * 这里简化成固定模板文案,没有针对每种频率分别打磨措辞。
 *
 * UI还原修复:之前是系统 AlertDialog + NumberPicker/Spinner 的默认白底样式,现在按截图
 * (23-repeat-custom.png)改成全屏深色卡片列表——"频率"和"每"两行都做成可点击的
 * 跳转行,点开弹一个小选择/输入框,选完立即更新下面的提示文案。和这一批其它选择器
 * 一致,返回时才真正提交最终的自定义规则,不需要额外的"确定"按钮。
 *
 * 【已知简化,不是bug】:截图里"频率"和"每"两行的具体交互细节(上下箭头步进 vs
 * 点击弹出选择)没有精确复原,这里统一用"点击弹小窗选择/输入"处理,效果等价。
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

    private val frequencies = listOf(
        RecurrenceRule.Frequency.DAILY to "天",
        RecurrenceRule.Frequency.WEEKLY to "周",
        RecurrenceRule.Frequency.MONTHLY to "月",
        RecurrenceRule.Frequency.YEARLY to "年"
    )

    override fun onCreateDialog(savedInstanceState: Bundle?): Dialog {
        val dialog = Dialog(requireContext(), android.R.style.Theme_Black_NoTitleBar_Fullscreen)
        val view = layoutInflater.inflate(R.layout.dialog_full_screen_picker, null)
        dialog.setContentView(view)

        view.findViewById<TextView>(R.id.text_picker_title).text = "自定义重复"
        val container = view.findViewById<LinearLayout>(R.id.container_picker_options)

        var frequency = initialRule.frequency
        var interval = initialRule.interval.coerceIn(1, 99)
        var pickedEnd: RecurrenceEnd = initialRule.end

        val hintText = TextView(requireContext()).apply {
            textSize = 14f
            setTextColor(requireContext().getColor(R.color.clite_text_secondary))
            val density = resources.displayMetrics.density
            setPadding(0, (8 * density).toInt(), 0, 0)
        }
        fun unitLabel() = frequencies.first { it.first == frequency }.second
        fun updateHint() {
            hintText.text = "事件将会每${interval}${unitLabel()}重复提醒"
        }

        lateinit var rebuild: () -> Unit
        val rowsContainer = LinearLayout(requireContext()).apply { orientation = LinearLayout.VERTICAL }
        val endRowContainer = LinearLayout(requireContext()).apply { orientation = LinearLayout.VERTICAL }

        view.findViewById<android.view.View>(R.id.button_picker_back).setOnClickListener {
            onConfirmed?.invoke(RecurrenceRule.Custom(frequency, interval, pickedEnd))
            dialog.dismiss()
        }

        container.addView(rowsContainer)
        container.addView(hintText)
        container.addView(endRowContainer)

        rebuild = {
            rowsContainer.removeAllViews()
            rowsContainer.addView(
                PickerCardViews.linkRow(requireContext(), "频率", unitLabel()) {
                    android.app.AlertDialog.Builder(requireContext())
                        .setTitle("频率")
                        .setItems(frequencies.map { it.second }.toTypedArray()) { _, index ->
                            frequency = frequencies[index].first
                            updateHint()
                            rebuild()
                        }
                        .show()
                }
            )
            rowsContainer.addView(
                PickerCardViews.linkRow(requireContext(), "每", "${interval}${unitLabel()}") {
                    val input = EditText(requireContext()).apply {
                        inputType = android.text.InputType.TYPE_CLASS_NUMBER
                        setText(interval.toString())
                    }
                    android.app.AlertDialog.Builder(requireContext())
                        .setTitle("每隔几${unitLabel()}")
                        .setView(input)
                        .setPositiveButton("确定") { _, _ ->
                            interval = (input.text.toString().toIntOrNull() ?: 1).coerceIn(1, 99)
                            updateHint()
                            rebuild()
                        }
                        .setNegativeButton("取消", null)
                        .show()
                }
            )
            updateHint()
        }
        rebuild()

        lateinit var rebuildEndRow: () -> Unit
        rebuildEndRow = {
            endRowContainer.removeAllViews()
            endRowContainer.addView(
                PickerCardViews.linkRow(requireContext(), "结束重复", endSummary(pickedEnd)) {
                    RecurrenceEndPickerDialogFragment.show(parentFragmentManager, pickedEnd) { end ->
                        pickedEnd = end
                        rebuildEndRow()
                    }
                }
            )
        }
        rebuildEndRow()

        return dialog
    }

    private fun endSummary(end: RecurrenceEnd): String = when (end) {
        is RecurrenceEnd.Never -> "永不"
        is RecurrenceEnd.Until -> "到 ${end.date}"
        is RecurrenceEnd.Count -> "共${end.times}次"
    }
}
