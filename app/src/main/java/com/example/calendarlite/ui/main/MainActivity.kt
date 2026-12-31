package com.example.calendarlite.ui.main

import android.Manifest
import android.content.Intent
import android.content.pm.PackageManager
import android.os.Build
import android.os.Bundle
import android.widget.Toast
import androidx.activity.result.contract.ActivityResultContracts
import androidx.appcompat.app.AppCompatActivity
import androidx.core.content.ContextCompat
import androidx.fragment.app.Fragment
import androidx.work.ExistingWorkPolicy
import androidx.work.OneTimeWorkRequestBuilder
import androidx.work.WorkManager
import com.example.calendarlite.R
import com.example.calendarlite.data.AppDatabase
import com.example.calendarlite.sync.SyncWorker
import com.example.calendarlite.ui.detail.EventDetailPagerBottomSheet
import com.example.calendarlite.ui.edit.EditEventActivity
import com.example.calendarlite.ui.settings.SettingsActivity
import com.example.calendarlite.ui.month.MonthViewFragment
import com.example.calendarlite.ui.threeday.ThreeDayViewFragment
import com.google.android.material.bottomnavigation.BottomNavigationView
import kotlinx.coroutines.launch
import androidx.lifecycle.lifecycleScope

/**
 * 主界面:底部"月/三日"两个页签切换 Fragment。
 * 右下角悬浮"+"新建日程已接通;顶部"⋮"更多菜单(搜索等入口)仍未接,留给后续批次。
 *
 * 同行审查修复记录:
 * - B1:Android 13+ 首次启动时请求 POST_NOTIFICATIONS 运行时权限,拒绝后给出明确提示,
 *   不是什么都不做、让用户以为提醒"应该"会显示但实际被系统静默拦截。
 * - B3:每次前台打开都触发一次立即同步(配合 CalendarSyncManager 的"拉到新内容就
 *   重排",让服务器端新建的事件不用等下一个周期窗口就能被感知到)。
 * - B4:接收普通通知点击后带来的 [EXTRA_OPEN_EVENT_ID],打开对应事件的详情。
 */
class MainActivity : AppCompatActivity() {

    companion object {
        const val EXTRA_OPEN_EVENT_ID = "extra_open_event_id"
    }

    private val notificationPermissionLauncher = registerForActivityResult(
        ActivityResultContracts.RequestPermission()
    ) { granted ->
        if (!granted) {
            Toast.makeText(this, "通知权限未开启,日程提醒将不会显示,可以去系统设置里重新开启", Toast.LENGTH_LONG).show()
        }
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setContentView(R.layout.activity_main)

        val bottomNav = findViewById<BottomNavigationView>(R.id.bottom_nav)
        bottomNav.setOnItemSelectedListener { item ->
            val fragment: Fragment = when (item.itemId) {
                R.id.nav_month -> MonthViewFragment()
                R.id.nav_three_day -> ThreeDayViewFragment()
                else -> return@setOnItemSelectedListener false
            }
            supportFragmentManager.beginTransaction()
                .replace(R.id.fragment_container, fragment)
                .commit()
            true
        }

        findViewById<android.view.View>(R.id.fab_add_event).setOnClickListener {
            startActivity(Intent(this, EditEventActivity::class.java))
        }

        findViewById<android.view.View>(R.id.button_settings).setOnClickListener {
            startActivity(Intent(this, SettingsActivity::class.java))
        }

        if (savedInstanceState == null) {
            bottomNav.selectedItemId = R.id.nav_month
        }

        requestNotificationPermissionIfNeeded()
        triggerImmediateSync()
        handleOpenEventIntent(intent)
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        handleOpenEventIntent(intent)
    }

    override fun onResume() {
        super.onResume()
        // B3:每次回到前台也顺带同步一次,覆盖"App 一直开着、靠切后台再切回来"的场景。
        triggerImmediateSync()
    }

    private fun requestNotificationPermissionIfNeeded() {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.TIRAMISU) return // 低版本没有这个运行时权限概念
        val granted = ContextCompat.checkSelfPermission(this, Manifest.permission.POST_NOTIFICATIONS) ==
            PackageManager.PERMISSION_GRANTED
        if (!granted) {
            notificationPermissionLauncher.launch(Manifest.permission.POST_NOTIFICATIONS)
        }
    }

    private fun triggerImmediateSync() {
        WorkManager.getInstance(applicationContext).enqueueUniqueWork(
            "calendarlite_sync_on_open",
            ExistingWorkPolicy.KEEP, // 短时间内已经排了一次就不用再排,避免打开/恢复前台时反复触发
            OneTimeWorkRequestBuilder<SyncWorker>().build()
        )
    }

    /**
     * B4:普通通知点开后带 EXTRA_OPEN_EVENT_ID 跳转到 MainActivity,这里直接打开
     * 事件详情弹层。因为通知只知道事件 ID、不知道具体是哪一次发生(occurrenceStart),
     * 这里简化为用事件本身的 startDateTime 作为锚点——多数情况下点通知时要看的就是
     * 最近触发提醒的那一次,不是这个事件未来某次重复,这是一个记录在案的简化。
     */
    private fun handleOpenEventIntent(intent: Intent) {
        val eventId = intent.getStringExtra(EXTRA_OPEN_EVENT_ID) ?: return
        lifecycleScope.launch {
            val event = AppDatabase.getInstance(applicationContext).eventDao().getEventById(eventId) ?: return@launch
            EventDetailPagerBottomSheet.show(
                supportFragmentManager,
                listOf(EventDetailPagerBottomSheet.OccurrenceRef(event.id, event.startDateTime)),
                0
            )
        }
    }
}
