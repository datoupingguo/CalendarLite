package com.example.calendarlite.ui.month

import java.time.LocalDate

/**
 * 月历网格里单个日期格子要展示的全部信息。
 *
 * 【依据截图】展开态每个格子里显示事件文字标签(彩色小胶囊,叠多条+"+N"提示);
 * 收起态只显示右下角一个小圆点。两种展示用同一份数据,只是 Adapter 按 isExpanded 决定画哪种。
 */
data class DayCellModel(
    val date: LocalDate,
    val isCurrentMonth: Boolean,
    val isToday: Boolean,
    val isSelected: Boolean,
    val isHoliday: Boolean,
    val holidayBadgeText: String?, // 如"休",法定节假日调休/放假角标
    val lunarOrSolarTermText: String?, // 农历日期或节气文字(第一批先接数据结构,农历计算本身是后续批次的"农历显示"功能)
    val eventTitles: List<String>, // 展开态用:当天事件标题列表(用于生成彩色标签,超过显示上限时在 Adapter 层截断成"+N")
    val hasEvents: Boolean // 收起态用:是否显示小圆点
)
