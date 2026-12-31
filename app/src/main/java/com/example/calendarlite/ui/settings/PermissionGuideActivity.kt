package com.example.calendarlite.ui.settings

import android.content.Intent
import android.net.Uri
import android.os.Bundle
import android.provider.Settings
import android.widget.Button
import android.widget.TextView
import android.widget.Toast
import androidx.appcompat.app.AppCompatActivity
import com.example.calendarlite.R
import com.example.calendarlite.alarm.FullScreenIntentPermissionHelper

/**
 * 权限引导页(需求文档第6节硬性要求:HyperOS 限制需在设置页给出引导,提供跳转按钮)。
 *
 * 【未验证】自启动管理、电池无限制这两个系统设置页在不同 MIUI/HyperOS 版本上
 * 的 Intent Action/包名不完全统一(小米自己都在不同版本间改过),这里用的是
 * 相对通用的写法,不保证在用户的具体 HyperOS 2 版本上一定能跳转成功——
 * 真机验证这一步需要在真实 Redmi K80 上试。
 */
class PermissionGuideActivity : AppCompatActivity() {

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setContentView(R.layout.activity_permission_guide)

        val fullScreenStatusText = findViewById<TextView>(R.id.text_full_screen_status)
        val fullScreenButton = findViewById<Button>(R.id.button_full_screen_intent)
        val autoStartButton = findViewById<Button>(R.id.button_autostart)
        val batteryButton = findViewById<Button>(R.id.button_battery_unrestricted)
        val exactAlarmButton = findViewById<Button>(R.id.button_exact_alarm)

        refreshFullScreenStatus(fullScreenStatusText)

        fullScreenButton.setOnClickListener {
            val intent = FullScreenIntentPermissionHelper.buildSettingsIntent(this)
            if (intent != null) startActivity(intent)
            else Toast.makeText(this, "当前系统版本不需要单独授权全屏通知", Toast.LENGTH_SHORT).show()
        }

        autoStartButton.setOnClickListener {
            // 小米"自启动管理"页面没有稳定公开的标准 Intent Action,不同 ROM 版本上包名/Action
            // 可能不一样,这里先跳到应用详情页作为保底方案,不保证能精确定位到自启动开关那一屏。
            try {
                startActivity(
                    Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS, Uri.parse("package:$packageName"))
                )
            } catch (e: Exception) {
                Toast.makeText(this, "无法跳转,请手动到系统设置里开启自启动", Toast.LENGTH_LONG).show()
            }
        }

        batteryButton.setOnClickListener {
            try {
                startActivity(
                    Intent(Settings.ACTION_REQUEST_IGNORE_BATTERY_OPTIMIZATIONS, Uri.parse("package:$packageName"))
                )
            } catch (e: Exception) {
                Toast.makeText(this, "无法跳转,请手动到电池设置里取消限制", Toast.LENGTH_LONG).show()
            }
        }

        exactAlarmButton.setOnClickListener {
            if (android.os.Build.VERSION.SDK_INT >= android.os.Build.VERSION_CODES.S) {
                try {
                    startActivity(Intent(Settings.ACTION_REQUEST_SCHEDULE_EXACT_ALARM, Uri.parse("package:$packageName")))
                } catch (e: Exception) {
                    Toast.makeText(this, "无法跳转,请手动到设置里允许精确闹钟", Toast.LENGTH_LONG).show()
                }
            } else {
                Toast.makeText(this, "当前系统版本不需要单独授权精确闹钟", Toast.LENGTH_SHORT).show()
            }
        }
    }

    private fun refreshFullScreenStatus(textView: TextView) {
        val granted = FullScreenIntentPermissionHelper.canUseFullScreenIntent(this)
        textView.text = if (granted) "全屏强提醒权限:已授权" else "全屏强提醒权限:未授权,闹钟提醒会降级成普通提醒"
    }

    override fun onResume() {
        super.onResume()
        // 用户从系统设置页返回后,重新检查一次权限状态,不用等下次重新打开这个页面才刷新。
        refreshFullScreenStatus(findViewById(R.id.text_full_screen_status))
    }
}
