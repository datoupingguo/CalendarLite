package com.example.calendarlite.alarm

import android.app.NotificationManager
import android.content.Context
import android.content.Intent
import android.net.Uri
import android.os.Build
import android.provider.Settings

/**
 * Android 14+(API 34)起,应用要用全屏 intent(USE_FULL_SCREEN_INTENT)必须经用户在
 * 系统设置里显式授权,不能像以前一样只在 Manifest 声明权限就默认拿到。
 *
 * 硬性要求:检测到未授权时要在界面上明确提示用户去开,不许静默把闹钟提醒降级成普通提醒
 * (降级这件事允许发生,但必须让用户知道,且用户开启权限后下一次提醒要能恢复成全屏)。
 */
object FullScreenIntentPermissionHelper {

    fun canUseFullScreenIntent(context: Context): Boolean {
        return if (Build.VERSION.SDK_INT >= 34) {
            val nm = context.getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager
            nm.canUseFullScreenIntent()
        } else {
            // 低版本系统没有这层限制,只要声明了 USE_FULL_SCREEN_INTENT 权限就能用。
            true
        }
    }

    /**
     * 跳转到系统设置里"允许使用全屏通知"的开关页面。
     * 设置页(文档第6节要求)要在这里给出引导入口,而不是让用户自己去系统设置里找。
     */
    fun buildSettingsIntent(context: Context): Intent? {
        if (Build.VERSION.SDK_INT < 34) return null
        return Intent(Settings.ACTION_MANAGE_APP_USE_FULL_SCREEN_INTENT).apply {
            data = Uri.parse("package:${context.packageName}")
        }
    }
}
