package com.example.calendarlite.ui.edit

import android.app.Dialog
import android.os.Bundle
import android.widget.LinearLayout
import android.widget.TextView
import androidx.fragment.app.DialogFragment
import androidx.fragment.app.FragmentManager
import com.example.calendarlite.R
import com.example.calendarlite.data.ReminderOffsetType

/**
 * 提醒选择器(多选,支持"双提醒")。勾选"自定义"后会再弹一个时间轮子子页
 * ([CustomReminderMinutesDialogFragment])让用户选具体提前多久,选完才真正把这条
 * 自定义提醒加入结果——不是写死占位值。
 *
 * UI还原修复:之前是系统 AlertDialog 的多选列表(带"确定/取消"按钮),现在按截图
 * (25-reminder-picker.png)改成全屏卡片列表:顶部"不提醒"单独一张开关卡片,中间
 * 所有提前时长选项放在同一张大圆角卡片里(复选框样式,多选),底部"自定义"单独
 * 一张跳转卡片。截图里没有"确定"按钮,选择在用户返回(点返回箭头或手势返回)时
 * 才提交最终结果。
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

    private val allOptions = listOf(
        ReminderOffsetType.AT_START to "开始时",
        ReminderOffsetType.BEFORE_5_MIN to "提前5分钟",
        ReminderOffsetType.BEFORE_10_MIN to "提前10分钟",
        ReminderOffsetType.BEFORE_15_MIN to "提前15分钟",
        ReminderOffsetType.BEFORE_30_MIN to "提前30分钟",
        ReminderOffsetType.BEFORE_1_HOUR to "提前1小时",
        ReminderOffsetType.BEFORE_1_DAY to "提前1天",
        ReminderOffsetType.BEFORE_2_DAY to "提前2天",
        ReminderOffsetType.BEFORE_1_WEEK to "提前1周"
    )

    override fun onCreateDialog(savedInstanceState: Bundle?): Dialog {
        val dialog = Dialog(requireContext(), android.R.style.Theme_Black_NoTitleBar_Fullscreen)
        val view = layoutInflater.inflate(R.layout.dialog_full_screen_picker, null)
        dialog.setContentView(view)

        view.findViewById<TextView>(R.id.text_picker_title).text = "提醒设置"
        val container = view.findViewById<LinearLayout>(R.id.container_picker_options)

        val selectedTypes = currentSelection.map { it.offsetType }.toMutableList()
        var customMinutes = currentSelection.firstOrNull { it.offsetType == ReminderOffsetType.CUSTOM }?.customMinutes ?: 180

        // "不提醒"是独立的开关:打开时清空下面所有勾选并禁用它们;关闭时恢复成上次的选择。
        var notRemindOn = selectedTypes.isEmpty()
        var previousSelectionBeforeNotRemind: List<ReminderOffsetType> = selectedTypes.toList()

        lateinit var rebuildOptionsCard: () -> Unit
        lateinit var rebuildCustomRow: () -> Unit
        val optionsCard = LinearLayout(requireContext()).apply {
            orientation = LinearLayout.VERTICAL
            setBackgroundResource(R.drawable.shape_picker_card_bg)
            val density = resources.displayMetrics.density
            setPadding((16 * density).toInt(), (6 * density).toInt(), (16 * density).toInt(), (6 * density).toInt())
        }
        val customRowContainer = LinearLayout(requireContext()).apply { orientation = LinearLayout.VERTICAL }

        view.findViewById<android.view.View>(R.id.button_picker_back).setOnClickListener {
            commitAndDismiss(dialog, selectedTypes, notRemindOn, customMinutes)
        }

        container.addView(
            PickerCardViews.switchCard(requireContext(), "不提醒", notRemindOn) { isOn ->
                notRemindOn = isOn
                if (isOn) {
                    previousSelectionBeforeNotRemind = selectedTypes.toList()
                    selectedTypes.clear()
                } else {
                    selectedTypes.clear()
                    selectedTypes.addAll(previousSelectionBeforeNotRemind)
                }
                rebuildOptionsCard()
                rebuildCustomRow()
            }
        )
        container.addView(optionsCard)
        container.addView(customRowContainer)

        rebuildOptionsCard = {
            optionsCard.removeAllViews()
            for ((type, label) in allOptions) {
                optionsCard.addView(
                    PickerCardViews.checkboxRow(
                        requireContext(), label, selectedTypes.contains(type), enabled = !notRemindOn
                    ) {
                        if (selectedTypes.contains(type)) selectedTypes.remove(type) else selectedTypes.add(type)
                        notRemindOn = false
                        rebuildOptionsCard()
                    }
                )
            }
        }
        rebuildCustomRow = {
            customRowContainer.removeAllViews()
            val customLabel = if (selectedTypes.contains(ReminderOffsetType.CUSTOM)) {
                "自定义(提前${customMinutes}分钟)"
            } else {
                "自定义"
            }
            customRowContainer.addView(
                PickerCardViews.linkRow(requireContext(), customLabel) {
                    CustomReminderMinutesDialogFragment.show(parentFragmentManager, customMinutes) { minutes ->
                        customMinutes = minutes
                        if (!selectedTypes.contains(ReminderOffsetType.CUSTOM)) selectedTypes.add(ReminderOffsetType.CUSTOM)
                        notRemindOn = false
                        rebuildOptionsCard()
                        rebuildCustomRow()
                    }
                }
            )
        }
        rebuildOptionsCard()
        rebuildCustomRow()

        dialog.setOnDismissListener {
            commitAndDismiss(dialog, selectedTypes, notRemindOn, customMinutes, alreadyDismissing = true)
        }

        return dialog
    }

    /**
     * 提交最终结果。因为返回按钮和系统返回手势/点外部都会触发 dismiss,这里用
     * `alreadyDismissing` 避免重复调用 dialog.dismiss() 导致的异常。
     */
    private fun commitAndDismiss(
        dialog: Dialog,
        selectedTypes: List<ReminderOffsetType>,
        notRemindOn: Boolean,
        customMinutes: Int,
        alreadyDismissing: Boolean = false
    ) {
        val result = if (notRemindOn) {
            emptyList()
        } else {
            selectedTypes.map { type ->
                if (type == ReminderOffsetType.CUSTOM) ReminderSelection(type, customMinutes) else ReminderSelection(type)
            }
        }
        onPicked?.invoke(result)
        onPicked = null // 防止 onDismiss 再触发一次
        if (!alreadyDismissing) dialog.dismiss()
    }
}
