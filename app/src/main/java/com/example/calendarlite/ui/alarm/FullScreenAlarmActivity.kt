package com.example.calendarlite.ui.alarm

import androidx.activity.addCallback
import android.app.KeyguardManager
import android.media.AudioAttributes
import android.media.Ringtone
import android.media.RingtoneManager
import android.os.Build
import android.os.Bundle
import android.os.VibrationEffect
import android.os.Vibrator
import android.os.VibratorManager
import android.view.WindowManager
import android.widget.Button
import android.widget.TextView
import androidx.appcompat.app.AppCompatActivity
import androidx.core.app.NotificationManagerCompat
import com.example.calendarlite.R
import com.example.calendarlite.alarm.AlarmExtras
import com.example.calendarlite.alarm.AlarmScheduler
import com.example.calendarlite.alarm.ReminderAlarmReceiver_NOTIFICATION_ID_EXTRA
import java.lang.ref.WeakReference

/**
 * 闹钟提醒(全屏强提醒)真正响铃时展示的界面。
 *
 * 【未验证】没有小米日历截图可对照,布局是按通用闹钟类 App 的常见模式写的占位结构。
 *
 * 第二轮复审 P0-1 修复记录:
 * - 响铃/震动现在只是"重复一遍通知已经在做的事"(通知本身也带了 setSound/setVibrate),
 *   不再是唯一的响铃来源——即使这个 Activity 因为系统策略没被拉起来,通知也会响。
 * - 只有带了事件标题(EVENT_TITLE 不为空)才会真的开始响铃,防止 showIntent(状态栏
 *   "下次闹钟"预览入口,已经在 AlarmScheduler 里改指向 MainActivity 了,这里是双重保险)
 *   之类的非真实触发场景意外把这个页面当响铃页打开。
 * - dismiss()/snooze() 现在会把对应的通知一起取消掉(通过 Intent 传进来的 notificationId),
 *   不会出现"关了响铃页,通知还挂在通知栏"的残留。
 * - 第三轮复审修复:之前"关闭"action 只取消了通知,如果这个 Activity 恰好真的被拉到前台
 *   在响铃,点通知上的"关闭"不会让它停下来,用户还得再手动关一次全屏页。现在用一个
 *   进程内的静态弱引用记录"当前正在显示的是哪个通知 ID 对应的实例",
 *   [AlarmActionReceiver] 收到 ACTION_DISMISS 时会调 [dismissIfShowing] 让它也跟着停。
 */
class FullScreenAlarmActivity : AppCompatActivity() {

    companion object {
        private var current: WeakReference<FullScreenAlarmActivity>? = null
        private var currentNotificationId: Int = -1

        /** 供 AlarmActionReceiver 调用:如果当前正在显示的就是这个通知对应的响铃页,让它也停下来关闭。 */
        fun dismissIfShowing(notificationId: Int) {
            if (currentNotificationId == notificationId) {
                current?.get()?.dismiss()
            }
        }
    }

    private var ringtone: Ringtone? = null
    private var vibrator: Vibrator? = null
    private var notificationId: Int = -1

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setShowWhenLockedAndTurnScreenOn()
        setContentView(R.layout.activity_full_screen_alarm)

        val title = intent.getStringExtra(AlarmExtras.EVENT_TITLE)
        notificationId = intent.getIntExtra(ReminderAlarmReceiver_NOTIFICATION_ID_EXTRA, -1)
        current = WeakReference(this)
        currentNotificationId = notificationId

        findViewById<TextView>(R.id.text_alarm_title).text = title ?: ""
        // 真机测试报告修复:之前这里直接把 LocalDateTime.toString() 的原始 ISO 字符串
        // (如 "2027-01-01T09:45")塞进 TextView,没有本地化格式化。改成按常见的
        // "yyyy年M月d日 HH:mm" 展示。
        val occurrenceDateTime = intent.getStringExtra(AlarmExtras.OCCURRENCE_DATE_TIME)
        findViewById<TextView>(R.id.text_alarm_time).text = try {
            java.time.LocalDateTime.parse(occurrenceDateTime)
                .format(java.time.format.DateTimeFormatter.ofPattern("yyyy年M月d日 HH:mm"))
        } catch (e: Exception) {
            occurrenceDateTime ?: ""
        }

        // 没有标题说明不是一次真实的闹钟触发(比如被意外以空 Intent 启动),不要开始响铃。
        if (!title.isNullOrBlank()) {
            startRinging()
            startVibrating()
        }

        findViewById<Button>(R.id.btn_dismiss).setOnClickListener { dismiss() }
        findViewById<Button>(R.id.btn_snooze).setOnClickListener { snooze() }

        onBackPressedDispatcher.addCallback(this) {
            dismiss()
        }
    }

    private fun setShowWhenLockedAndTurnScreenOn() {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O_MR1) {
            setShowWhenLocked(true)
            setTurnScreenOn(true)
            val keyguardManager = getSystemService(KeyguardManager::class.java)
            keyguardManager?.requestDismissKeyguard(this, null)
        } else {
            @Suppress("DEPRECATION")
            window.addFlags(
                WindowManager.LayoutParams.FLAG_SHOW_WHEN_LOCKED or
                    WindowManager.LayoutParams.FLAG_TURN_SCREEN_ON or
                    WindowManager.LayoutParams.FLAG_DISMISS_KEYGUARD
            )
        }
        window.addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
    }

    private fun startRinging() {
        val uri = RingtoneManager.getActualDefaultRingtoneUri(this, RingtoneManager.TYPE_ALARM)
            ?: RingtoneManager.getDefaultUri(RingtoneManager.TYPE_NOTIFICATION) // 兜底:部分机型没有默认闹钟铃音
        ringtone = RingtoneManager.getRingtone(this, uri)?.apply {
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.LOLLIPOP) {
                audioAttributes = AudioAttributes.Builder()
                    .setUsage(AudioAttributes.USAGE_ALARM)
                    .setContentType(AudioAttributes.CONTENT_TYPE_SONIFICATION)
                    .build()
            }
            play()
        }
    }

    private fun startVibrating() {
        val pattern = longArrayOf(0, 500, 500)
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
            val vm = getSystemService(VibratorManager::class.java)
            vibrator = vm?.defaultVibrator
        } else {
            @Suppress("DEPRECATION")
            vibrator = getSystemService(Vibrator::class.java)
        }
        vibrator?.vibrate(VibrationEffect.createWaveform(pattern, 0))
    }

    private fun stopRingingAndVibrating() {
        ringtone?.stop()
        vibrator?.cancel()
    }

    private fun cancelNotificationIfAny() {
        if (notificationId != -1) {
            NotificationManagerCompat.from(this).cancel(notificationId)
        }
    }

    /** 关闭按钮:停止响铃震动,取消通知,结束本次提醒,不产生新的提醒。 */
    private fun dismiss() {
        stopRingingAndVibrating()
        cancelNotificationIfAny()
        finish()
    }

    /** 稍后5分钟按钮:停止当前响铃,取消当前通知,5分钟后再提醒一次。 */
    private fun snooze() {
        stopRingingAndVibrating()
        cancelNotificationIfAny()
        val eventId = intent.getStringExtra(AlarmExtras.EVENT_ID)
        val reminderId = intent.getStringExtra(AlarmExtras.REMINDER_ID)
        val title = intent.getStringExtra(AlarmExtras.EVENT_TITLE)
        if (eventId != null && reminderId != null && title != null) {
            // 第六轮复审修复:带上这次提醒本来的类型,不让 scheduleSnooze 自作主张升级。
            val isAlarmReminder = intent.getBooleanExtra(AlarmExtras.IS_ALARM_REMINDER, true)
            AlarmScheduler(applicationContext).scheduleSnooze(
                eventId = eventId, reminderId = reminderId, eventTitle = title,
                isAlarmReminder = isAlarmReminder
            )
        }
        finish()
    }

    override fun onDestroy() {
        super.onDestroy()
        stopRingingAndVibrating()
        if (currentNotificationId == notificationId) {
            current = null
            currentNotificationId = -1
        }
    }
}
