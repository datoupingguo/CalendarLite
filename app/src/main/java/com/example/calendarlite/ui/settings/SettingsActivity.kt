package com.example.calendarlite.ui.settings

import android.content.Intent
import android.os.Bundle
import android.widget.EditText
import android.widget.LinearLayout
import android.widget.TextView
import android.widget.Toast
import androidx.appcompat.app.AppCompatActivity
import com.example.calendarlite.BuildConfig
import com.example.calendarlite.R
import com.example.calendarlite.data.AppSettings
import com.example.calendarlite.ui.edit.PickerCardViews
import java.time.DayOfWeek

/**
 * 设置页。UI还原修复:之前只有3个裸Button(真机测试报告发现的问题之一——
 * "仅3个蓝色按钮,无小米日历风格的设置项与视觉"),现在按截图(28-settings-top.png、
 * 29-settings-bottom.png)重做成分组卡片列表。
 *
 * 这一轮真正接了功能的三项:一周开始日、显示跨月日期、默认稍后提醒时间
 * (见 [AppSettings] 和它们各自的调用点)。其余标了"暂未实现"的行是如实的占位——
 * 点了会提示还没做,不会假装生效却什么都不做。
 *
 * 按硬性删除清单去掉的项(黄历/其他历法+全球节日这类强关联黄历宜忌的虽然保留占位,
 * 但"显示黄历宜忌"这个开关本身是黄历功能,直接不画);"显示已拒绝日程"因为本项目
 * 没有邀请/参与者功能(已确认删除),不适用,也直接不画;"用户体验计划"是小米自己的
 * 遥测加入计划,和本项目无关,不画。
 */
class SettingsActivity : AppCompatActivity() {

    private lateinit var container: LinearLayout

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setContentView(R.layout.activity_settings)

        findViewById<android.view.View>(R.id.button_settings_back).setOnClickListener { finish() }
        container = findViewById(R.id.container_settings_options)

        rebuildOptions()
    }

    private fun notImplemented(name: String) {
        Toast.makeText(this, "${name}暂未实现,留给后续批次", Toast.LENGTH_SHORT).show()
    }

    private fun rebuildOptions() {
        container.removeAllViews()

        // ---- 账户和日历 ----
        container.addView(PickerCardViews.sectionHeader(this, "账户和日历"))
        container.addView(PickerCardViews.linkRow(this, "日程导入") { notImplemented("日程导入") })
        container.addView(PickerCardViews.linkRow(this, "RADICALE 账户设置") {
            startActivity(Intent(this, AccountSetupActivity::class.java))
        })

        // ---- 常规设置 ----
        container.addView(PickerCardViews.sectionHeader(this, "常规设置"))
        val weekStartDay = AppSettings.getWeekStartDay(this)
        container.addView(
            PickerCardViews.linkRow(this, "一周开始日", weekdayLabel(weekStartDay)) {
                showWeekStartPicker()
            }
        )
        container.addView(PickerCardViews.linkRow(this, "时区") { notImplemented("时区设置") })
        container.addView(
            PickerCardViews.switchCard(this, "显示跨月日期", AppSettings.getShowCrossMonthDays(this)) { checked ->
                AppSettings.setShowCrossMonthDays(this, checked)
            }
        )
        container.addView(PickerCardViews.disabledSwitchCard(this, "显示周数", "功能暂未实现"))
        container.addView(PickerCardViews.linkRow(this, "其他历法", "中国农历") { notImplemented("其他历法") })
        container.addView(PickerCardViews.linkRow(this, "全球节日") { notImplemented("全球节日") })

        // ---- 提醒设置 ----
        container.addView(PickerCardViews.sectionHeader(this, "提醒设置"))
        container.addView(PickerCardViews.linkRow(this, "默认提前提醒时间") { notImplemented("默认提前提醒时间") })
        container.addView(PickerCardViews.linkRow(this, "默认全天提醒时间") { notImplemented("默认全天提醒时间") })
        val snoozeMinutes = AppSettings.getDefaultSnoozeMinutes(this)
        container.addView(
            PickerCardViews.linkRow(this, "默认稍后提醒时间", "${snoozeMinutes}分钟") {
                showSnoozeMinutesPicker()
            }
        )
        container.addView(PickerCardViews.disabledSwitchCard(this, "节日提醒", "节假日数据源暂未接入"))
        container.addView(PickerCardViews.disabledSwitchCard(this, "自动导入联系人生日", "功能暂未实现"))

        // ---- 其他设置 ----
        container.addView(PickerCardViews.sectionHeader(this, "其他设置"))
        container.addView(PickerCardViews.linkRow(this, "法定节假日数据更新") { notImplemented("法定节假日数据更新") })
        container.addView(PickerCardViews.linkRow(this, "权限引导") {
            startActivity(Intent(this, PermissionGuideActivity::class.java))
        })
        container.addView(PickerCardViews.linkRow(this, "同步冲突记录") {
            startActivity(Intent(this, SyncConflictActivity::class.java))
        })
        container.addView(PickerCardViews.linkRow(this, "关于日历") { showAboutDialog() })
    }

    private fun weekdayLabel(day: DayOfWeek): String = when (day) {
        DayOfWeek.MONDAY -> "星期一"
        DayOfWeek.SUNDAY -> "星期日"
        else -> day.toString()
    }

    private fun showWeekStartPicker() {
        val options = listOf(DayOfWeek.MONDAY to "星期一", DayOfWeek.SUNDAY to "星期日")
        android.app.AlertDialog.Builder(this)
            .setTitle("一周开始日")
            .setItems(options.map { it.second }.toTypedArray()) { _, index ->
                AppSettings.setWeekStartDay(this, options[index].first)
                rebuildOptions()
            }
            .show()
    }

    private fun showSnoozeMinutesPicker() {
        val options = listOf(5, 10, 15, 30)
        android.app.AlertDialog.Builder(this)
            .setTitle("默认稍后提醒时间")
            .setItems(options.map { "${it}分钟" }.toTypedArray()) { _, index ->
                AppSettings.setDefaultSnoozeMinutes(this, options[index])
                rebuildOptions()
            }
            .show()
    }

    private fun showAboutDialog() {
        val message = TextView(this).apply {
            val density = resources.displayMetrics.density
            setPadding((24 * density).toInt(), (16 * density).toInt(), (24 * density).toInt(), (16 * density).toInt())
            text = "CalendarLite(小米日历精简版)\n" +
                "版本号:${BuildConfig.VERSION_NAME}(${BuildConfig.VERSION_CODE})\n\n" +
                "自行实现的精简日历,不复用小米日历的代码或素材。"
            setTextColor(getColor(R.color.clite_text_primary))
        }
        android.app.AlertDialog.Builder(this)
            .setTitle("关于日历")
            .setView(message)
            .setPositiveButton("关闭", null)
            .show()
    }
}
