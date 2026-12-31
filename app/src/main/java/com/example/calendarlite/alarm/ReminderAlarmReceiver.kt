package com.example.calendarlite.alarm

import android.Manifest
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.media.AudioManager
import android.media.RingtoneManager
import android.net.Uri
import android.os.Build
import androidx.core.app.NotificationManagerCompat
import androidx.core.content.ContextCompat
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import androidx.core.app.NotificationCompat
import com.example.calendarlite.R
import com.example.calendarlite.ui.main.MainActivity

/**
 * 闹钟真正触发时系统回调到这里(由 AlarmManager 在精确时间唤醒)。
 *
 * 第二轮复审 P0-1 修复记录(原来的全屏强提醒在"设备已解锁/正在使用"时完全不成立):
 * - 响铃/震动不再只依赖 FullScreenAlarmActivity 真的被拉起——通知本身直接带
 *   `setSound`(闹钟铃声)+ `setVibrate`,不管系统这次是真的拉起全屏页还是只给
 *   heads-up,通知一出来就会响、会震,不再出现"只有一声提示音"的情况。
 * - 通知加了"关闭"/"稍后5分钟"两个 action 按钮(交给 [AlarmActionReceiver] 处理),
 *   不依赖用户一定能点进全屏页才能关掉或稍后。
 * - `setOngoing(true)` + `setAutoCancel(false)`:闹钟类通知不应该随便一滑就没了,
 *   必须显式点"关闭"或"稍后"才消失(和系统闹钟 App 的行为一致)。
 * - `setContentIntent` 指向 MainActivity 并带上事件 ID,点通知本体能跳转,不再是
 *   点了没反应。
 */
class ReminderAlarmReceiver : BroadcastReceiver() {

    override fun onReceive(context: Context, intent: Intent) {
        val eventId = intent.getStringExtra(AlarmExtras.EVENT_ID) ?: return
        val reminderId = intent.getStringExtra(AlarmExtras.REMINDER_ID) ?: return
        val title = intent.getStringExtra(AlarmExtras.EVENT_TITLE) ?: ""
        val isAlarmReminder = intent.getBooleanExtra(AlarmExtras.IS_ALARM_REMINDER, false)
        val occurrenceDateTime = intent.getStringExtra(AlarmExtras.OCCURRENCE_DATE_TIME)

        val notificationId = "$eventId:$reminderId:${occurrenceDateTime ?: ""}".hashCode()

        // 第三轮复审修复:之前完全没检查通知权限/通知开关,用户拒绝了 POST_NOTIFICATIONS
        // 或者在系统设置里关掉了这个 App 的通知时,notify() 会被系统静默吞掉——不止没有
        // 铃声震动,连"本来该有的普通通知"都没有,用户不会知道提醒其实触发过。
        // 后台 BroadcastReceiver 没法弹 Toast/对话框,这里能做到的是:把这件事记到
        // 冲突/问题日志里,至少用户下次打开设置页的"同步冲突记录"能看到提醒曾经静默失效过。
        if (!hasNotificationPermission(context)) {
            val db = com.example.calendarlite.data.AppDatabase.getInstance(context.applicationContext)
            CoroutineScope(Dispatchers.IO).launch {
                db.syncConflictLogDao().insert(
                    com.example.calendarlite.sync.SyncConflictLogEntity.create(
                        eventId, "通知权限未开启,「$title」这条提醒刚才没有显示,请去系统设置里开启通知权限"
                    )
                )
            }
            // 权限关掉的情况下系统会拦截 notify(),这里不继续往下发——发了也只是白费,
            // 不代表放弃,而是没有更好的手段;已知缺口:没有办法在这种情况下弹出任何用户可见的即时提示。
            return
        }

        if (isAlarmReminder) {
            showFullScreenAlarmNotification(context, eventId, reminderId, title, occurrenceDateTime, notificationId)
        } else {
            showNormalReminderNotification(context, eventId, title, occurrenceDateTime, notificationId)
        }
    }

    private fun showFullScreenAlarmNotification(
        context: Context,
        eventId: String,
        reminderId: String,
        title: String,
        occurrenceDateTime: String?,
        notificationId: Int
    ) {
        if (!FullScreenIntentPermissionHelper.canUseFullScreenIntent(context)) {
            showNormalReminderNotification(
                context, eventId, title, occurrenceDateTime, notificationId,
                missingFullScreenPermission = true
            )
            return
        }

        val fullScreenIntent = Intent(context, com.example.calendarlite.ui.alarm.FullScreenAlarmActivity::class.java).apply {
            flags = Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TOP
            putExtra(AlarmExtras.EVENT_ID, eventId)
            putExtra(AlarmExtras.REMINDER_ID, reminderId)
            putExtra(AlarmExtras.EVENT_TITLE, title)
            putExtra(AlarmExtras.OCCURRENCE_DATE_TIME, occurrenceDateTime)
            putExtra(ReminderAlarmReceiver_NOTIFICATION_ID_EXTRA, notificationId)
        }
        val fullScreenPendingIntent = android.app.PendingIntent.getActivity(
            context, notificationId, fullScreenIntent,
            android.app.PendingIntent.FLAG_UPDATE_CURRENT or android.app.PendingIntent.FLAG_IMMUTABLE
        )

        val contentIntent = android.app.PendingIntent.getActivity(
            context, notificationId,
            Intent(context, MainActivity::class.java).apply {
                flags = Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TOP
                putExtra(MainActivity.EXTRA_OPEN_EVENT_ID, eventId)
            },
            android.app.PendingIntent.FLAG_UPDATE_CURRENT or android.app.PendingIntent.FLAG_IMMUTABLE
        )

        val dismissIntent = android.app.PendingIntent.getBroadcast(
            context, notificationId,
            Intent(context, AlarmActionReceiver::class.java).apply {
                action = AlarmActionReceiver.ACTION_DISMISS
                putExtra(AlarmActionReceiver.EXTRA_NOTIFICATION_ID, notificationId)
            },
            android.app.PendingIntent.FLAG_UPDATE_CURRENT or android.app.PendingIntent.FLAG_IMMUTABLE
        )
        val snoozeIntent = android.app.PendingIntent.getBroadcast(
            context, notificationId + 1, // +1 避免和上面那个 dismiss 用同一个 requestCode 混淆
            Intent(context, AlarmActionReceiver::class.java).apply {
                action = AlarmActionReceiver.ACTION_SNOOZE
                putExtra(AlarmActionReceiver.EXTRA_NOTIFICATION_ID, notificationId)
                putExtra(AlarmExtras.EVENT_ID, eventId)
                putExtra(AlarmExtras.REMINDER_ID, reminderId)
                putExtra(AlarmExtras.EVENT_TITLE, title)
            },
            android.app.PendingIntent.FLAG_UPDATE_CURRENT or android.app.PendingIntent.FLAG_IMMUTABLE
        )

        val alarmSoundUri: Uri? = RingtoneManager.getActualDefaultRingtoneUri(context, RingtoneManager.TYPE_ALARM)
            ?: RingtoneManager.getDefaultUri(RingtoneManager.TYPE_NOTIFICATION) // 兜底:部分机型没有默认闹钟铃音

        val notification = NotificationCompat.Builder(context, NotificationChannels.ALARM_CHANNEL_ID)
            .setSmallIcon(R.drawable.ic_alarm)
            .setContentTitle(title)
            .setContentText("日程闹钟提醒")
            .setCategory(NotificationCompat.CATEGORY_ALARM)
            .setPriority(NotificationCompat.PRIORITY_MAX)
            .setVisibility(NotificationCompat.VISIBILITY_PUBLIC)
            .setFullScreenIntent(fullScreenPendingIntent, true)
            .setContentIntent(contentIntent)
            .setOngoing(true) // 闹钟通知不能随手一滑就消失,必须点"关闭"或"稍后"
            .setAutoCancel(false)
            .setSound(alarmSoundUri, AudioManager.STREAM_ALARM)
            .setVibrate(longArrayOf(0, 500, 500, 500, 500))
            .addAction(0, "关闭", dismissIntent)
            .addAction(0, "稍后5分钟", snoozeIntent)
            .build()

        postNotification(context, notificationId, notification)
    }

    private fun showNormalReminderNotification(
        context: Context,
        eventId: String,
        title: String,
        occurrenceDateTime: String?,
        notificationId: Int,
        missingFullScreenPermission: Boolean = false
    ) {
        val contentText = if (missingFullScreenPermission) {
            "未开启全屏提醒权限,本次按普通提醒展示——去设置里开启后才能用闹钟强提醒"
        } else {
            null
        }

        val openIntent = Intent(context, MainActivity::class.java).apply {
            flags = Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TOP
            putExtra(MainActivity.EXTRA_OPEN_EVENT_ID, eventId)
        }
        val contentPendingIntent = android.app.PendingIntent.getActivity(
            context, notificationId, openIntent,
            android.app.PendingIntent.FLAG_UPDATE_CURRENT or android.app.PendingIntent.FLAG_IMMUTABLE
        )

        val notification = NotificationCompat.Builder(context, NotificationChannels.NORMAL_CHANNEL_ID)
            .setSmallIcon(R.drawable.ic_notification)
            .setContentTitle(title)
            .setContentIntent(contentPendingIntent)
            .apply { if (contentText != null) setContentText(contentText) }
            .setAutoCancel(true)
            .build()

        postNotification(context, notificationId, notification)
    }

    private fun hasNotificationPermission(context: Context): Boolean {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU &&
            ContextCompat.checkSelfPermission(context, Manifest.permission.POST_NOTIFICATIONS) !=
            PackageManager.PERMISSION_GRANTED
        ) {
            return false
        }
        return NotificationManagerCompat.from(context).areNotificationsEnabled()
    }

    private fun postNotification(context: Context, notificationId: Int, notification: android.app.Notification) {
        // 显式检查运行时权限，既满足 lint 的 MissingPermission 检查，也避免权限被撤销后静默失败。
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU &&
            ContextCompat.checkSelfPermission(context, Manifest.permission.POST_NOTIFICATIONS) !=
            PackageManager.PERMISSION_GRANTED
        ) {
            return
        }
        NotificationManagerCompat.from(context).notify(notificationId, notification)
    }
}

/** Activity 用这个 key 从 Intent extra 里拿到当初算好的通知 ID,好在 dismiss/snooze 时取消同一条通知。 */
const val ReminderAlarmReceiver_NOTIFICATION_ID_EXTRA = "extra_notification_id_for_activity"

/**
 * 第三轮复审修复:通知渠道的声音属性在 Android 8.0+ 上是"创建时定死,之后改不了"的——
 * 老渠道 ID 已经在用户设备上创建过(没有 setSound)的话,不管后面代码怎么改都不会生效。
 * 这里把闹钟渠道 ID 换成带版本号的新值,强制所有设备(不管装过哪个旧版本)下次启动时
 * 都会创建一个全新的、真正带闹钟铃声的渠道,而不是复用那个"锁死了没有声音"的旧渠道。
 */
object NotificationChannels {
    const val ALARM_CHANNEL_ID = "calendarlite_alarm_v2"
    const val NORMAL_CHANNEL_ID = "calendarlite_normal"
}
