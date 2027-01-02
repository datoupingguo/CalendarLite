package com.example.calendarlite.ui.main

import android.Manifest
import android.content.Intent
import android.content.pm.PackageManager
import android.os.Build
import android.os.Bundle
import android.view.Gravity
import android.widget.PopupMenu
import android.widget.TextView
import android.widget.Toast
import androidx.activity.result.contract.ActivityResultContracts
import androidx.appcompat.app.AppCompatActivity
import androidx.core.content.ContextCompat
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
import kotlinx.coroutines.launch
import androidx.lifecycle.lifecycleScope

/**
 * 主界面:应用需求变更后只保留月历视图,不再有"月/三日"页签切换——
 * 打开 App 直接显示月历视图,底部导航栏(连同"月"本身的标签和图标)已经去掉。
 * 三日视图相关的代码(ThreeDayViewFragment/ThreeDayGridView/对应布局和图标)
 * 已经按要求整个删除,不是只隐藏入口。
 *
 * UI还原修复(更早批次):顶栏从"只有一个设置齿轮图标"重做成按截图还原的
 * "年/月标题(+相对天数提示) + 新建 + 更多菜单"。新建日程的入口在顶栏"+"——
 * 小米日历原版没有底部悬浮"+"按钮,之前加的是凭印象加的,已去掉。
 * "更多"菜单里的"搜索日程/日期跳转/日期推算"目前还没做,点击会如实提示暂未实现,
 * 不是装作能用却什么都不做;"设置"是真的可以点。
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

    /** 月历页设置这个回调,告诉"回到今天"悬浮按钮点击之后具体要做什么。 */
    var jumpToTodayAction: (() -> Unit)? = null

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

        // 应用需求变更:不再需要底部"月/三日"页签切换,App 只有月历视图这一个页面,
        // 直接把它放进 fragment_container,只在第一次创建时放(避免配置变化重建
        // Activity 时重复 add 一个新的 Fragment 实例)。
        if (savedInstanceState == null) {
            supportFragmentManager.beginTransaction()
                .replace(R.id.fragment_container, MonthViewFragment())
                .commit()
        }

        findViewById<android.view.View>(R.id.button_add_event).setOnClickListener {
            startActivity(Intent(this, EditEventActivity::class.java))
        }

        findViewById<android.view.View>(R.id.button_more).setOnClickListener { anchor ->
            showMoreMenu(anchor)
        }

        findViewById<android.view.View>(R.id.fab_jump_today).setOnClickListener {
            jumpToTodayAction?.invoke()
        }

        requestNotificationPermissionIfNeeded()
        triggerImmediateSync()
        handleOpenEventIntent(intent)
    }

    /** 顶栏"更多"菜单:对照截图里的"搜索日程/日期跳转/日期推算/设置"四项。 */
    private fun showMoreMenu(anchor: android.view.View) {
        val popup = PopupMenu(this, anchor, Gravity.END)
        popup.menu.add(0, 1, 0, "搜索日程")
        popup.menu.add(0, 2, 1, "日期跳转")
        popup.menu.add(0, 3, 2, "日期推算")
        popup.menu.add(0, 4, 3, "设置")
        popup.setOnMenuItemClickListener { item ->
            when (item.itemId) {
                4 -> startActivity(Intent(this, SettingsActivity::class.java))
                // 1/2/3:第一批验收范围没有包含这几个功能,如实提示暂未实现,
                // 不装作点了有反应、实际什么都不做。
                else -> Toast.makeText(this, "${item.title}暂未实现,留给后续批次", Toast.LENGTH_SHORT).show()
            }
            true
        }
        popup.show()
    }

    /** 月历页调用,更新顶栏"年/月"标题和右边的相对天数提示(如"12天前")。 */
    fun setMonthTitle(mainText: String, relativeText: String?) {
        findViewById<TextView>(R.id.text_month_title).text = mainText
        val relativeView = findViewById<TextView>(R.id.text_relative_day)
        if (relativeText == null) {
            relativeView.visibility = android.view.View.GONE
        } else {
            relativeView.text = relativeText
            relativeView.visibility = android.view.View.VISIBLE
        }
    }

    /** 月历页调用,控制"回到今天"悬浮按钮的显示/隐藏。 */
    fun setJumpTodayVisible(visible: Boolean) {
        findViewById<android.view.View>(R.id.fab_jump_today).visibility =
            if (visible) android.view.View.VISIBLE else android.view.View.GONE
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
