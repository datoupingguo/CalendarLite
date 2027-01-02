package com.example.calendarlite.alarm

import android.app.NotificationManager
import android.app.PendingIntent
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import androidx.core.app.NotificationManagerCompat

/**
 * 闹钟通知上的"关闭"/"稍后5分钟" action 按钮的处理器(第二轮复审 P0-1 新增)。
 *
 * 之前全屏强提醒完全依赖 FullScreenAlarmActivity 真的被系统拉起来,但 Android 在
 * "设备已解锁/正在使用"时对 fullScreenIntent 只给 heads-up 通知,根本不会启动 Activity——
 * 这种场景下用户除了一条点不动的通知,什么交互入口都没有。现在在通知上直接加两个
 * action 按钮,不依赖 Activity 是否真的被拉起来,点哪个都能响应。
 */
class AlarmActionReceiver : BroadcastReceiver() {

    companion object {
        const val ACTION_DISMISS = "com.example.calendarlite.action.ALARM_DISMISS"
        const val ACTION_SNOOZE = "com.example.calendarlite.action.ALARM_SNOOZE"
        const val EXTRA_NOTIFICATION_ID = "extra_notification_id"
    }

    override fun onReceive(context: Context, intent: Intent) {
        val notificationId = intent.getIntExtra(EXTRA_NOTIFICATION_ID, -1)
        if (notificationId != -1) {
            NotificationManagerCompat.from(context).cancel(notificationId)
        }

        when (intent.action) {
            ACTION_DISMISS -> {
                // 通知本身的铃声/震动随通知一起被系统停掉;但如果全屏响铃页恰好真的
                // 被系统拉起在前台(它自己也在响铃+震动),还要让它跟着停,
                // 不然用户点了"关闭"、通知没了,但响铃页还在响、还得再手动关一次。
                if (notificationId != -1) {
                    com.example.calendarlite.ui.alarm.FullScreenAlarmActivity.dismissIfShowing(notificationId)
                }
            }
            ACTION_SNOOZE -> {
                val eventId = intent.getStringExtra(AlarmExtras.EVENT_ID) ?: return
                val reminderId = intent.getStringExtra(AlarmExtras.REMINDER_ID) ?: return
                val title = intent.getStringExtra(AlarmExtras.EVENT_TITLE) ?: ""
                // 第六轮复审修复:原样带上这次提醒本来的类型,不要让 scheduleSnooze
                // 自作主张升级成全屏闹钟(这个 action 目前只在闹钟通知上出现,所以现实中
                // 恒为 true,但显式传递而不是依赖默认值,避免以后给普通通知也加"稍后"
                // 按钮时悄悄出 bug)。
                val isAlarmReminder = intent.getBooleanExtra(AlarmExtras.IS_ALARM_REMINDER, true)
                // 设置页还原:稍后提醒的时长从写死的 5 分钟改成读取设置页"默认稍后提醒时间"
                // (AppSettings.getDefaultSnoozeMinutes),默认值仍是 5 分钟,行为不变。
                val snoozeMinutes = com.example.calendarlite.data.AppSettings
                    .getDefaultSnoozeMinutes(context.applicationContext).toLong()
                AlarmScheduler(context.applicationContext)
                    .scheduleSnooze(eventId, reminderId, title, isAlarmReminder, snoozeMinutes)
            }
        }
    }
}
