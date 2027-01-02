package com.example.calendarlite.ui.edit

import android.content.Context
import android.graphics.Color
import android.view.Gravity
import android.view.View
import android.view.ViewGroup
import android.widget.FrameLayout
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.TextView
import com.example.calendarlite.R
import com.google.android.material.switchmaterial.SwitchMaterial

/**
 * UI还原修复:选择器(重复/结束重复/提醒)的卡片行都是这几种重复出现的样式
 * (单选勾选/开关/复选框/跳转子页),与其每个选择器各写一遍 XML,这里用代码统一生成,
 * 配合 [R.layout.dialog_full_screen_picker] 的 container_picker_options 使用。
 * 设置页(SettingsActivity)也复用这几个行样式,外加下面两个专属的小组件。
 * 间距/字号数值是按截图估算的,没有逐像素量过。
 */
object PickerCardViews {

    private fun cardMarginParams(context: Context, topMarginDp: Int = 10): LinearLayout.LayoutParams {
        val density = context.resources.displayMetrics.density
        return LinearLayout.LayoutParams(
            ViewGroup.LayoutParams.MATCH_PARENT,
            ViewGroup.LayoutParams.WRAP_CONTENT
        ).apply { topMargin = (topMarginDp * density).toInt() }
    }

    /** 单选卡片(重复/结束重复列表用):选中时文字变蓝、右边显示一个打勾。 */
    fun singleSelectRow(context: Context, label: String, isSelected: Boolean, onClick: () -> Unit): View {
        val density = context.resources.displayMetrics.density
        val row = LinearLayout(context).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            setBackgroundResource(R.drawable.shape_picker_card_bg)
            setPadding((20 * density).toInt(), (18 * density).toInt(), (20 * density).toInt(), (18 * density).toInt())
            isClickable = true
            isFocusable = true
        }
        val accent = context.getColor(R.color.clite_accent_blue)
        val normal = context.getColor(R.color.clite_text_primary)
        val labelView = TextView(context).apply {
            text = label
            textSize = 16f
            setTextColor(if (isSelected) accent else normal)
            layoutParams = LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f)
        }
        row.addView(labelView)
        if (isSelected) {
            val check = ImageView(context).apply {
                setImageResource(android.R.drawable.checkbox_on_background)
                setColorFilter(accent)
                layoutParams = LinearLayout.LayoutParams((24 * density).toInt(), (24 * density).toInt())
            }
            row.addView(check)
        }
        row.setOnClickListener { onClick() }
        row.layoutParams = cardMarginParams(context)
        return row
    }

    /** 跳转子页/弹小窗的卡片行(如"自定义"):右边带一个">",点了有反应但不在这一行展示结果。 */
    fun linkRow(context: Context, label: String, valueText: String? = null, onClick: () -> Unit): View {
        val density = context.resources.displayMetrics.density
        val row = LinearLayout(context).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            setBackgroundResource(R.drawable.shape_picker_card_bg)
            setPadding((20 * density).toInt(), (18 * density).toInt(), (20 * density).toInt(), (18 * density).toInt())
            isClickable = true
            isFocusable = true
        }
        row.addView(TextView(context).apply {
            text = label
            textSize = 16f
            setTextColor(context.getColor(R.color.clite_text_primary))
            layoutParams = LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f)
        })
        if (valueText != null) {
            row.addView(TextView(context).apply {
                text = valueText
                textSize = 16f
                setTextColor(context.getColor(R.color.clite_text_secondary))
            })
        }
        row.addView(TextView(context).apply {
            text = "›"
            textSize = 18f
            setTextColor(context.getColor(R.color.clite_text_secondary))
            setPadding((6 * density).toInt(), 0, 0, 0)
        })
        row.setOnClickListener { onClick() }
        row.layoutParams = cardMarginParams(context)
        return row
    }

    /** 独立一张卡片的开关行(如"不提醒")。 */
    fun switchCard(context: Context, label: String, checked: Boolean, onToggle: (Boolean) -> Unit): View {
        val density = context.resources.displayMetrics.density
        val row = LinearLayout(context).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            setBackgroundResource(R.drawable.shape_picker_card_bg)
            setPadding((20 * density).toInt(), (18 * density).toInt(), (20 * density).toInt(), (18 * density).toInt())
        }
        row.addView(TextView(context).apply {
            text = label
            textSize = 16f
            setTextColor(context.getColor(R.color.clite_text_primary))
            layoutParams = LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f)
        })
        val switch = SwitchMaterial(context).apply { isChecked = checked }
        switch.setOnCheckedChangeListener { _, isChecked -> onToggle(isChecked) }
        row.addView(switch)
        row.layoutParams = cardMarginParams(context)
        return row
    }

    /**
     * 复选框行(提醒设置多选用):不是独立一张卡片,而是放进调用方自己包的一张大圆角卡片里
     * (见 ReminderPickerBottomSheet),行与行之间靠 padding 分隔,不画分隔线,对照截图。
     */
    fun checkboxRow(context: Context, label: String, checked: Boolean, enabled: Boolean, onToggle: () -> Unit): View {
        val density = context.resources.displayMetrics.density
        val row = LinearLayout(context).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            setPadding(0, (14 * density).toInt(), 0, (14 * density).toInt())
            alpha = if (enabled) 1f else 0.4f
            isClickable = enabled
            isFocusable = enabled
        }
        row.addView(TextView(context).apply {
            text = label
            textSize = 16f
            setTextColor(context.getColor(R.color.clite_text_primary))
            layoutParams = LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f)
        })
        val circleSize = (28 * density).toInt()
        val circle = FrameLayout(context).apply {
            layoutParams = LinearLayout.LayoutParams(circleSize, circleSize)
            setBackgroundResource(if (checked) R.drawable.shape_checkbox_checked else R.drawable.shape_checkbox_unchecked)
        }
        if (checked) {
            circle.addView(ImageView(context).apply {
                setImageResource(android.R.drawable.checkbox_on_background)
                setColorFilter(Color.WHITE)
                layoutParams = FrameLayout.LayoutParams(
                    (18 * density).toInt(), (18 * density).toInt(), Gravity.CENTER
                )
            })
        }
        row.addView(circle)
        if (enabled) row.setOnClickListener { onToggle() }
        return row
    }

    /** 设置页的分组小标题(如"账户和日历""常规设置"),浅灰小字,对照截图。 */
    fun sectionHeader(context: Context, text: String): View {
        val density = context.resources.displayMetrics.density
        return TextView(context).apply {
            this.text = text
            textSize = 13f
            setTextColor(context.getColor(R.color.clite_text_secondary))
            setPadding(0, (16 * density).toInt(), 0, (6 * density).toInt())
        }
    }

    /**
     * 设置页里"功能暂未实现/数据源暂未接入"的开关行:固定关闭、禁用、灰显,
     * 下面带一行小字说明原因——不是装作这个开关真的能切换,是明确告诉用户还没做。
     */
    fun disabledSwitchCard(context: Context, label: String, description: String): View {
        val density = context.resources.displayMetrics.density
        val column = LinearLayout(context).apply {
            orientation = LinearLayout.VERTICAL
            setBackgroundResource(R.drawable.shape_picker_card_bg)
            setPadding((20 * density).toInt(), (16 * density).toInt(), (20 * density).toInt(), (16 * density).toInt())
            alpha = 0.5f
        }
        column.addView(switchCard(context, label, checked = false) {}.apply {
            setBackgroundResource(0) // 外层 column 已经有卡片背景,这里这层不需要重复画一遍
            setPadding(0, 0, 0, 0)
            isEnabled = false
        })
        column.addView(TextView(context).apply {
            text = description
            textSize = 13f
            setTextColor(context.getColor(R.color.clite_text_secondary))
            setPadding(0, (4 * density).toInt(), 0, 0)
        })
        column.layoutParams = cardMarginParams(context)
        return column
    }
}
