package com.example.calendarlite.ui.edit

import android.app.Dialog
import android.graphics.Color
import android.graphics.drawable.ColorDrawable
import android.os.Bundle
import android.view.Gravity
import android.view.ViewGroup
import android.widget.ArrayAdapter
import android.widget.Button
import android.widget.LinearLayout
import android.widget.NumberPicker
import android.widget.Spinner
import android.widget.TextView
import androidx.fragment.app.DialogFragment
import androidx.fragment.app.FragmentManager
import com.example.calendarlite.R

/**
 * 提醒的"自定义"子页:分钟/小时/天滚轮,对应截图里的时间轮子选择器(26-reminder-custom.png)。
 *
 * UI还原修复:之前是系统 AlertDialog.Builder 套一个 NumberPicker+Spinner 的默认样式
 * (白底、系统字体),现在改成和其它选择器一致的深色悬浮卡片——标题"提醒时间"、实时更新的
 * 摘要文字("提前X小时")、取消/确定两个圆角按钮(灰/蓝)。
 *
 * 【已知限制,不是bug】:NumberPicker/Spinner 是系统原生控件,没有公开 API 能把它们的
 * 内部文字/分隔线改成深色主题颜色(改这个通常要用反射去摸私有字段,风险和收益不成正比,
 * 这里没有做)。所以滚轮本身还是系统默认的浅色底、黑色字,和周围深色卡片不完全一致,
 * 这是视觉细节上的遗留项,交互和数值是对的。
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
        val dialog = Dialog(requireContext())
        dialog.window?.setBackgroundDrawable(ColorDrawable(Color.TRANSPARENT))

        val density = resources.displayMetrics.density
        val units = listOf("分钟" to 1, "小时" to 60, "天" to 24 * 60)
        var unitIndex = units.indexOfFirst { initialMinutes % it.second == 0 && initialMinutes / it.second in 1..59 }
        if (unitIndex < 0) unitIndex = 0
        val initialAmount = (initialMinutes / units[unitIndex].second).coerceIn(1, 59)

        val summaryText = TextView(requireContext()).apply {
            textSize = 14f
            setTextColor(requireContext().getColor(R.color.clite_text_secondary))
        }
        fun updateSummary(amount: Int, unitLabel: String) {
            summaryText.text = "提前${amount}${unitLabel}"
        }
        updateSummary(initialAmount, units[unitIndex].first)

        val amountPicker = NumberPicker(requireContext()).apply {
            minValue = 1
            maxValue = 59
            value = initialAmount
        }
        val unitSpinner = Spinner(requireContext()).apply {
            adapter = ArrayAdapter(requireContext(), android.R.layout.simple_spinner_dropdown_item, units.map { it.first })
            setSelection(unitIndex)
        }
        amountPicker.setOnValueChangedListener { _, _, newVal ->
            updateSummary(newVal, units[unitSpinner.selectedItemPosition].first)
        }
        unitSpinner.setOnItemSelectedListener(object : android.widget.AdapterView.OnItemSelectedListener {
            override fun onItemSelected(parent: android.widget.AdapterView<*>?, view: android.view.View?, position: Int, id: Long) {
                updateSummary(amountPicker.value, units[position].first)
            }
            override fun onNothingSelected(parent: android.widget.AdapterView<*>?) {}
        })

        val wheelRow = LinearLayout(requireContext()).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER
            addView(amountPicker)
            addView(unitSpinner)
        }

        val buttonRow = LinearLayout(requireContext()).apply {
            orientation = LinearLayout.HORIZONTAL
            layoutParams = LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT).apply {
                topMargin = (20 * density).toInt()
            }
            val cancelButton = Button(requireContext()).apply {
                text = "取消"
                setTextColor(requireContext().getColor(R.color.clite_text_primary))
                setBackgroundResource(R.drawable.shape_picker_card_bg)
                layoutParams = LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f).apply {
                    marginEnd = (8 * density).toInt()
                }
                setOnClickListener { dialog.dismiss() }
            }
            val confirmButton = Button(requireContext()).apply {
                text = "确定"
                setTextColor(Color.WHITE)
                setBackgroundResource(R.drawable.shape_selected_date_bg) // 复用已实测的强调蓝圆角背景
                layoutParams = LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f).apply {
                    marginStart = (8 * density).toInt()
                }
                setOnClickListener {
                    val minutes = amountPicker.value * units[unitSpinner.selectedItemPosition].second
                    onConfirmed?.invoke(minutes)
                    dialog.dismiss()
                }
            }
            addView(cancelButton)
            addView(confirmButton)
        }

        val card = LinearLayout(requireContext()).apply {
            orientation = LinearLayout.VERTICAL
            setBackgroundResource(R.drawable.shape_picker_card_bg)
            setPadding((24 * density).toInt(), (24 * density).toInt(), (24 * density).toInt(), (24 * density).toInt())
            addView(TextView(requireContext()).apply {
                text = "提醒时间"
                textSize = 20f
                setTextColor(requireContext().getColor(R.color.clite_text_primary))
            })
            addView(summaryText.apply {
                layoutParams = LinearLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT).apply {
                    topMargin = (4 * density).toInt()
                }
            })
            addView(wheelRow.apply {
                layoutParams = LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT).apply {
                    topMargin = (12 * density).toInt()
                }
            })
            addView(buttonRow)
        }

        val outer = android.widget.FrameLayout(requireContext()).apply {
            setPadding((32 * density).toInt(), 0, (32 * density).toInt(), 0)
            addView(card)
        }

        dialog.setContentView(outer)
        return dialog
    }
}
