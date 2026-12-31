package com.example.calendarlite.ui.settings

import android.os.Bundle
import android.widget.Button
import android.widget.EditText
import android.widget.TextView
import android.widget.Toast
import androidx.appcompat.app.AppCompatActivity
import androidx.lifecycle.ViewModelProvider
import androidx.work.OneTimeWorkRequestBuilder
import androidx.work.WorkManager
import com.example.calendarlite.R
import com.example.calendarlite.sync.SyncWorker

/**
 * Radicale 账户设置页:填服务器地址/用户名/密码,测试连接,保存。
 *
 * 【未验证】没有真机/真实 Radicale 服务器测试过 PROPFIND 请求是否真的能连通——
 * 代码逻辑写完了,但"填进去真的能连上"这件事还没有验证过。
 */
class AccountSetupActivity : AppCompatActivity() {

    private lateinit var viewModel: AccountSetupViewModel

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setContentView(R.layout.activity_account_setup)

        viewModel = ViewModelProvider(this)[AccountSetupViewModel::class.java]

        val serverUrlInput = findViewById<EditText>(R.id.input_server_url)
        val usernameInput = findViewById<EditText>(R.id.input_username)
        val passwordInput = findViewById<EditText>(R.id.input_password)
        val displayNameInput = findViewById<EditText>(R.id.input_display_name)
        val testButton = findViewById<Button>(R.id.button_test_connection)
        val saveButton = findViewById<Button>(R.id.button_save_account)
        val statusText = findViewById<TextView>(R.id.text_connection_status)

        displayNameInput.setText("Muse提醒") // 按需求文档,主日历名固定叫这个,给个默认值,不强制锁死输入框以防服务器端改名

        viewModel.existingAccount.observe(this) { account ->
            if (account == null) return@observe
            serverUrlInput.setText(account.serverUrl)
            usernameInput.setText(account.username)
            displayNameInput.setText(account.displayName)
            val decrypted = viewModel.tryDecryptExistingPassword(account)
            if (decrypted != null) {
                passwordInput.setText(decrypted)
            } else {
                statusText.text = "已保存的密码解密失败(可能是换过设备或清过数据),请重新输入密码"
            }
        }

        testButton.setOnClickListener {
            statusText.text = "测试中…"
            viewModel.testConnection(
                serverUrlInput.text.toString(),
                usernameInput.text.toString(),
                passwordInput.text.toString()
            )
        }

        viewModel.testResult.observe(this) { result ->
            if (result == null) return@observe
            statusText.text = result.message
        }

        saveButton.setOnClickListener {
            viewModel.save(
                serverUrlInput.text.toString().trim(),
                usernameInput.text.toString().trim(),
                passwordInput.text.toString(),
                displayNameInput.text.toString().trim().ifBlank { "Muse提醒" }
            )
        }

        viewModel.saveResult.observe(this) { result ->
            result.onSuccess {
                Toast.makeText(this, "账户已保存", Toast.LENGTH_SHORT).show()
                // 保存成功后立即触发一次同步,不用等下一个周期任务窗口,用户体验上更及时。
                WorkManager.getInstance(applicationContext).enqueue(OneTimeWorkRequestBuilder<SyncWorker>().build())
                finish()
            }.onFailure { e ->
                Toast.makeText(this, "保存失败: ${e.message}", Toast.LENGTH_LONG).show()
            }
        }
    }
}
