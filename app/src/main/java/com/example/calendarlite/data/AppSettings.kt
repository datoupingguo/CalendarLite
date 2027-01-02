package com.example.calendarlite.data

import android.content.Context
import java.time.DayOfWeek

/**
 * 对照设置页截图(28/29-settings-*.png)新增的用户偏好存储。
 * 用最简单的 SharedPreferences,不是因为偷懒省事,而是这几项都是"单个原始值、
 * 没有复杂查询需求"的典型场景,不值得为它们专门开一张 Room 表。
 *
 * 目前只接了三项真正有效的设置:一周开始日、月历网格是否显示跨月日期补位格、
 * 默认稍后提醒时长。设置页上其余标了"暂未实现"的项,故意没有对应字段——
 * 不写一个读不到、用不上的字段进来,避免将来有人误以为它已经接好了。
 */
object AppSettings {
    private const val PREFS_NAME = "calendarlite_settings"
    private const val KEY_WEEK_START_DAY = "week_start_day" // 存 DayOfWeek.name
    private const val KEY_SHOW_CROSS_MONTH_DAYS = "show_cross_month_days"
    private const val KEY_DEFAULT_SNOOZE_MINUTES = "default_snooze_minutes"

    private fun prefs(context: Context) =
        context.applicationContext.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)

    fun getWeekStartDay(context: Context): DayOfWeek {
        val name = prefs(context).getString(KEY_WEEK_START_DAY, DayOfWeek.MONDAY.name)
        return try {
            DayOfWeek.valueOf(name ?: DayOfWeek.MONDAY.name)
        } catch (e: IllegalArgumentException) {
            DayOfWeek.MONDAY
        }
    }

    fun setWeekStartDay(context: Context, day: DayOfWeek) {
        prefs(context).edit().putString(KEY_WEEK_START_DAY, day.name).apply()
    }

    /** 默认开,对应截图里"显示跨月日期"开关的默认状态。 */
    fun getShowCrossMonthDays(context: Context): Boolean =
        prefs(context).getBoolean(KEY_SHOW_CROSS_MONTH_DAYS, true)

    fun setShowCrossMonthDays(context: Context, show: Boolean) {
        prefs(context).edit().putBoolean(KEY_SHOW_CROSS_MONTH_DAYS, show).apply()
    }

    /** 默认5分钟,和 AlarmScheduler.scheduleSnooze 原来写死的默认参数值保持一致。 */
    fun getDefaultSnoozeMinutes(context: Context): Int =
        prefs(context).getInt(KEY_DEFAULT_SNOOZE_MINUTES, 5)

    fun setDefaultSnoozeMinutes(context: Context, minutes: Int) {
        prefs(context).edit().putInt(KEY_DEFAULT_SNOOZE_MINUTES, minutes).apply()
    }
}
