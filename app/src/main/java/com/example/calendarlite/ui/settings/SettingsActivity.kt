package com.example.calendarlite.ui.settings

import android.os.Bundle
import android.widget.Button
import androidx.appcompat.app.AppCompatActivity
import com.example.calendarlite.R
import com.example.calendarlite.alarm.FullScreenIntentPermissionHelper

/**
 * 设置页入口汇总:账户设置、权限引导、同步冲突查看。
 * 需求文档里提到的"默认提前提醒时间/默认全天提醒时间/默认稍后提醒时间/节日提醒/
 * 自动导入联系人生日"这些提醒默认值设置项还没有做——那些需要先有一张"用户偏好"表
 * (目前数据层没有这张表),属于知道但还没动手的部分,这里先把账户/权限/冲突三个
 * 更紧急的入口搭起来。
 */
class SettingsActivity : AppCompatActivity() {

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setContentView(R.layout.activity_settings)

        findViewById<Button>(R.id.button_account_setup).setOnClickListener {
            startActivity(android.content.Intent(this, AccountSetupActivity::class.java))
        }
        findViewById<Button>(R.id.button_permission_guide).setOnClickListener {
            startActivity(android.content.Intent(this, PermissionGuideActivity::class.java))
        }
        findViewById<Button>(R.id.button_sync_conflicts).setOnClickListener {
            startActivity(android.content.Intent(this, SyncConflictActivity::class.java))
        }
    }
}
