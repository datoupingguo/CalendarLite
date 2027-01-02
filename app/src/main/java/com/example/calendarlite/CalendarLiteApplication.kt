package com.example.calendarlite

import android.app.Application
import android.app.NotificationChannel
import android.app.NotificationManager
import android.media.AudioAttributes
import android.media.RingtoneManager
import android.os.Build
import com.example.calendarlite.alarm.NotificationChannels
import androidx.work.Constraints
import androidx.work.ExistingPeriodicWorkPolicy
import androidx.work.NetworkType
import androidx.work.PeriodicWorkRequestBuilder
import androidx.work.WorkManager
import com.example.calendarlite.sync.SyncWorker
import java.util.concurrent.TimeUnit

class CalendarLiteApplication : Application() {
    override fun onCreate() {
        super.onCreate()
        createNotificationChannels()
        schedulePeriodicSync()
    }

    /**
     * 第三轮复审修复:Android 8.0+ 上 NotificationChannel 的声音/震动属性是创建时一次性定死的,
     * `NotificationCompat.Builder.setSound(...)` 在已有渠道存在的情况下完全不生效——
     * 之前的渠道没有在创建时带 `setSound`,导致"闹钟通知应该响铃声"这条实际上从没生效过,
     * 只是渠道默认的提示音响一下。现在创建渠道时就带上闹钟用途的 AudioAttributes + 铃声 Uri。
     */
    private fun createNotificationChannels() {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.O) return
        val nm = getSystemService(NotificationManager::class.java)

        val alarmAudioAttributes = AudioAttributes.Builder()
            .setUsage(AudioAttributes.USAGE_ALARM)
            .setContentType(AudioAttributes.CONTENT_TYPE_SONIFICATION)
            .build()
        val alarmSoundUri = RingtoneManager.getActualDefaultRingtoneUri(this, RingtoneManager.TYPE_ALARM)
            ?: RingtoneManager.getDefaultUri(RingtoneManager.TYPE_NOTIFICATION)

        val alarmChannel = NotificationChannel(
            NotificationChannels.ALARM_CHANNEL_ID,
            getString(R.string.notification_channel_alarm_name),
            NotificationManager.IMPORTANCE_HIGH
        ).apply {
            description = getString(R.string.notification_channel_alarm_description)
            enableVibration(true)
            vibrationPattern = longArrayOf(0, 500, 500, 500, 500)
            if (alarmSoundUri != null) {
                setSound(alarmSoundUri, alarmAudioAttributes)
            }
            setBypassDnd(true) // 闹钟类提醒按惯例应该能突破勿扰模式,和系统闹钟行为一致
            lockscreenVisibility = android.app.Notification.VISIBILITY_PUBLIC
        }

        val normalChannel = NotificationChannel(
            NotificationChannels.NORMAL_CHANNEL_ID,
            getString(R.string.notification_channel_normal_name),
            // 真机测试报告修复(P1):之前用 IMPORTANCE_DEFAULT,在 MIUI 11 上被系统的通知
            // 重要性自适应学习直接归进了"不重要通知"分组、完全没有横幅,用户很容易漏看。
            // 改成 IMPORTANCE_HIGH 换取正常弹出横幅/声音。注意这里只提通道重要度,不像闹钟
            // 通道那样 setBypassDnd(true)、不强制拉起全屏 Activity——保留"普通提醒"和"闹钟
            // 强提醒"的区分,只是让普通提醒不容易被系统直接判定为不重要。
            NotificationManager.IMPORTANCE_HIGH
        ).apply {
            description = getString(R.string.notification_channel_normal_description)
        }

        nm.createNotificationChannel(alarmChannel)
        nm.createNotificationChannel(normalChannel)
    }

    /**
     * 之前写 SyncWorker 时这段注册代码只留在了注释里,没有真正接入启动流程——现在补上。
     * 用 KEEP 策略:App 每次冷启动都会调一次 enqueueUniquePeriodicWork,但已经有一个
     * 排好队的周期任务时不会重复入队,避免每次启动都打乱已有的调度节奏。
     */
    private fun schedulePeriodicSync() {
        val request = PeriodicWorkRequestBuilder<SyncWorker>(30, TimeUnit.MINUTES)
            .setConstraints(Constraints.Builder().setRequiredNetworkType(NetworkType.CONNECTED).build())
            .build()
        WorkManager.getInstance(this).enqueueUniquePeriodicWork(
            "calendarlite_sync",
            ExistingPeriodicWorkPolicy.KEEP,
            request
        )
    }
}
