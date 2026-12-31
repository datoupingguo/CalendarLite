package com.example.calendarlite.alarm

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch

/**
 * 需求文档第6节硬性要求:以下情况必须重排闹钟——
 * 开机、系统时间变化、时区变化、App 升级。
 *
 * 这四个触发点都走同一个 [AlarmScheduler.rescheduleAll],保证逻辑统一。
 * 用 goAsync() 是因为 BroadcastReceiver.onReceive 默认必须在很短时间内返回,
 * 而重排要查数据库、算展开,属于耗时操作,需要申请一小段额外时间。
 */
class RescheduleTriggerReceiver : BroadcastReceiver() {

    override fun onReceive(context: Context, intent: Intent) {
        when (intent.action) {
            Intent.ACTION_BOOT_COMPLETED,
            Intent.ACTION_TIME_CHANGED,
            Intent.ACTION_TIMEZONE_CHANGED,
            Intent.ACTION_MY_PACKAGE_REPLACED -> {
                val pendingResult = goAsync()
                CoroutineScope(Dispatchers.IO).launch {
                    try {
                        AlarmScheduler(context.applicationContext).rescheduleAll()
                    } finally {
                        pendingResult.finish()
                    }
                }
            }
        }
    }
}

/*
 * 对应的 Manifest 注册(供接手实现时核对,不是本文件自动生效的部分):
 *
 * <receiver android:name=".alarm.RescheduleTriggerReceiver" android:exported="false">
 *     <intent-filter>
 *         <action android:name="android.intent.action.BOOT_COMPLETED" />
 *         <action android:name="android.intent.action.TIME_SET" />
 *         <action android:name="android.intent.action.TIMEZONE_CHANGED" />
 *         <action android:name="android.intent.action.MY_PACKAGE_REPLACED" />
 *     </intent-filter>
 * </receiver>
 *
 * 需要 RECEIVE_BOOT_COMPLETED 权限。注意 Intent.ACTION_TIME_CHANGED 的实际广播 action 字符串是
 * "android.intent.action.TIME_SET"(踩坑点,Intent.ACTION_TIME_CHANGED 常量名和实际广播值不完全直觉一致,
 * 接手实现时务必对照 Android 官方文档核实,不要直接照抄这里的常量名而不检查)。
 */
