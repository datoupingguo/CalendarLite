package com.example.calendarlite.ics

/** ICS 自定义字段/常量集中定义,避免各处手写字符串。 */
object IcsConstants {
    /**
     * 承载"闹钟提醒(全屏强提醒)"标志的自定义字段。
     * 字段名可以改,但一旦定下来要和 Radicale 服务器端写入脚本保持一致
     * (需求文档第5.5节:字段名可自定但须在文档中写明——本文件就是那份"写明")。
     * 取值 "TRUE" / "FALSE"。
     */
    const val X_ALARM_REMINDER = "X-CALENDARLITE-ALARM"

    /**
     * 标记事件来源,导入/同步隔离用:"LOCAL_NEW" / "CALDAV_SYNCED" / "IMPORTED_READONLY"。
     * 这个字段主要是本地标记,正常不需要写回服务器,但保留下来便于排查问题。
     */
    const val X_SOURCE = "X-CALENDARLITE-SOURCE"
}
