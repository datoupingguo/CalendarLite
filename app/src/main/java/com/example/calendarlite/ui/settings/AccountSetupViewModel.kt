package com.example.calendarlite.ui.settings

import android.app.Application
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.LiveData
import androidx.lifecycle.MutableLiveData
import androidx.lifecycle.viewModelScope
import com.example.calendarlite.data.AppDatabase
import com.example.calendarlite.data.CalendarAccountEntity
import com.example.calendarlite.sync.CalDavClient
import com.example.calendarlite.sync.CredentialStore
import kotlinx.coroutines.launch
import java.util.UUID

/**
 * Radicale 账户设置页的状态与保存逻辑。
 *
 * 这是之前一直没做、但其实是阻塞性的一块:没有这个页面,CalendarAccountEntity
 * 永远不会有记录,新建日程保存时会一直报"还没有配置日历账户"。
 */
class AccountSetupViewModel(application: Application) : AndroidViewModel(application) {

    data class TestConnectionResult(val success: Boolean, val message: String)

    private val db = AppDatabase.getInstance(application)

    private val _existingAccount = MutableLiveData<CalendarAccountEntity?>()
    val existingAccount: LiveData<CalendarAccountEntity?> = _existingAccount

    private val _testResult = MutableLiveData<TestConnectionResult?>()
    val testResult: LiveData<TestConnectionResult?> = _testResult

    private val _saveResult = MutableLiveData<Result<Unit>>()
    val saveResult: LiveData<Result<Unit>> = _saveResult

    init {
        viewModelScope.launch {
            _existingAccount.postValue(db.calendarAccountDao().getPrimaryAccount())
        }
    }

    /**
     * 测试连接:用用户刚填的信息直接尝试 PROPFIND 一次,不先保存。
     * 保存前测试是为了避免把一个连不上的配置存进去之后,用户还得等下一次同步失败才发现填错了。
     */
    fun testConnection(serverUrl: String, username: String, password: String) {
        viewModelScope.launch {
            try {
                val client = CalDavClient(serverUrl, username, password)
                val entries = kotlinx.coroutines.withContext(kotlinx.coroutines.Dispatchers.IO) {
                    client.listResources(serverUrl)
                }
                _testResult.postValue(TestConnectionResult(true, "连接成功,服务器上有 ${entries.size} 条日程"))
            } catch (e: Exception) {
                _testResult.postValue(TestConnectionResult(false, "连接失败: ${e.message}"))
            }
        }
    }

    fun save(serverUrl: String, username: String, password: String, displayName: String) {
        if (serverUrl.isBlank() || username.isBlank() || password.isBlank()) {
            _saveResult.value = Result.failure(IllegalArgumentException("服务器地址、用户名、密码都不能为空"))
            return
        }
        viewModelScope.launch {
            try {
                val existing = db.calendarAccountDao().getPrimaryAccount()
                val keyAlias = existing?.credentialKeyAlias ?: "calendarlite_account_${UUID.randomUUID()}"
                val encryptedBlob = kotlinx.coroutines.withContext(kotlinx.coroutines.Dispatchers.Default) {
                    CredentialStore(keyAlias).encrypt(password)
                }

                val account = (existing ?: CalendarAccountEntity(
                    displayName = displayName,
                    serverUrl = serverUrl,
                    username = username,
                    credentialKeyAlias = keyAlias,
                    encryptedPasswordBlob = encryptedBlob,
                    colorArgb = 0xFF3D5AFE.toInt()
                )).copy(
                    displayName = displayName,
                    serverUrl = serverUrl,
                    username = username,
                    encryptedPasswordBlob = encryptedBlob
                )

                db.calendarAccountDao().insertAccount(account)
                // 真机测试报告修复(P0):之前必须先配置好账户才能保存任何日程。现在允许
                // 先本地新建(calendarAccountId 为 null),这里账户配置成功后,把所有
                // 之前没账户可挂的本地事件一次性挂上来,并重新标记为待推送,这样下一次
                // 同步才会真的把它们同步上去,而不是永远停留在"本地存在但从没同步过"。
                db.eventDao().attachOrphanEventsToAccount(account.id)
                _saveResult.postValue(Result.success(Unit))
            } catch (e: Exception) {
                _saveResult.postValue(Result.failure(e))
            }
        }
    }

    /** 读取已保存账户的明文密码,仅用于编辑时回填输入框。解密失败时返回 null 并让界面提示用户重新输入,不抛到界面层崩溃。 */
    fun tryDecryptExistingPassword(account: CalendarAccountEntity): String? {
        return try {
            CredentialStore(account.credentialKeyAlias).decrypt(account.encryptedPasswordBlob)
        } catch (e: Exception) {
            null
        }
    }
}
