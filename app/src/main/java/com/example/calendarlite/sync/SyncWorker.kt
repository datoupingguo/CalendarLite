package com.example.calendarlite.sync

import android.content.Context
import androidx.work.CoroutineWorker
import androidx.work.WorkerParameters
import com.example.calendarlite.data.AppDatabase

/**
 * 定期同步的后台任务。文档要求"服务器端新建事件不打开 App 也应能及时提醒"——
 * 靠这个 WorkManager 周期任务定期跑一次 [CalendarSyncManager.sync],
 * 拉到新事件后触发 AlarmScheduler 重排。
 *
 * 同行审查 B3 修复:原来只有 `result.pulledCount > 0` 才重排,导致"周期同步没拉到
 * 服务器变化、但本地有事件的闹钟调度窗口(30天)该往前滚动"这件事完全不会发生——
 * 远期的单次事件和跨过30天窗口的重复事件提醒会断掉。现在不管这次同步有没有拉到
 * 新内容,每次都重排一遍,让调度窗口随时间自然向前滚动。
 *
 * 【未验证】WorkManager 的周期任务最短间隔是15分钟,系统还会在 Doze 模式下进一步延迟触发,
 * 不是精确定时——"及时"在什么程度上能做到,需要真机实测确认,不能假设一定是15分钟一次。
 */
class SyncWorker(context: Context, params: WorkerParameters) : CoroutineWorker(context, params) {

    override suspend fun doWork(): Result {
        val db = AppDatabase.getInstance(applicationContext)
        val account = db.calendarAccountDao().getPrimaryAccount() ?: return Result.success() // 还没配置账号,什么都不做

        val credentialStore = com.example.calendarlite.sync.CredentialStore(account.credentialKeyAlias)
        val password: String = try {
            credentialStore.decrypt(account.encryptedPasswordBlob)
        } catch (e: CredentialDecryptException) {
            // 硬性要求:解密失败不能静默跳过当作"同步成功",要让用户感知到需要重新输入密码。
            // 这里先返回 failure,具体"怎么通知用户"(通知栏?App内弹窗?)留给界面层决定。
            return Result.failure()
        }

        val client = CalDavClient(account.serverUrl, account.username, password)
        val syncManager = CalendarSyncManager(client, account.serverUrl, account.id, db)
        // B3/D4:注入闹钟取消回调,服务器端/本机确认删除的事件要顺带取消它在 AlarmManager
        // 里已经注册的闹钟,不留孤儿注册。
        val alarmScheduler = com.example.calendarlite.alarm.AlarmScheduler(applicationContext)
        syncManager.cancelAlarmsFor = { eventId -> alarmScheduler.cancelForEvent(eventId) }

        return try {
            val result = syncManager.sync()

            // B3:不管这次有没有拉到新内容,都重排一遍,让30天调度窗口随时间自然滚动,
            // 覆盖"今天创建的60天后事件""跨过30天窗口的重复事件"这些场景。
            // B5:rescheduleAll 内部已经对每条事件做了独立 try/catch,一条坏数据不会
            // 中断整批重排。
            try {
                alarmScheduler.rescheduleAll()
            } catch (e: Exception) {
                // 重排本身出问题不应该让整次同步判定为失败——数据已经同步成功了。
            }

            Result.success()
        } catch (e: Exception) {
            Result.retry()
        }
    }
}

/*
 * 对应的注册方式,已经在 CalendarLiteApplication.onCreate() 里真正接入(不再只是注释):
 *
 * val request = PeriodicWorkRequestBuilder<SyncWorker>(30, TimeUnit.MINUTES)
 *     .setConstraints(Constraints.Builder().setRequiredNetworkType(NetworkType.CONNECTED).build())
 *     .build()
 * WorkManager.getInstance(context).enqueueUniquePeriodicWork(
 *     "calendarlite_sync", ExistingPeriodicWorkPolicy.KEEP, request
 * )
 */
