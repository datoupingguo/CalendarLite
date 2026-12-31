package com.example.calendarlite.ui.edit

import com.example.calendarlite.data.ReminderOffsetType

/**
 * 一条提醒的选择结果:类型 + (仅 CUSTOM 时有效的)自定义分钟数。
 *
 * 替换掉之前"reminders: List&lt;ReminderOffsetType&gt; + customReminderMinutes: List&lt;Int&gt;
 * 靠下标对应"的做法——那种写法在列表增删顺序变化时很容易错位(比如用户取消勾选中间一项,
 * 两个列表的下标就对不上了),这里改成每条提醒自己带着对应的自定义值,不存在错位风险。
 */
data class ReminderSelection(
    val offsetType: ReminderOffsetType,
    val customMinutes: Int? = null
)
