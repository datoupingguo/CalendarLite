package com.example.calendarlite.sync

import android.security.keystore.KeyGenParameterSpec
import android.security.keystore.KeyProperties
import java.security.KeyStore
import javax.crypto.Cipher
import javax.crypto.KeyGenerator
import javax.crypto.SecretKey
import javax.crypto.spec.GCMParameterSpec

/**
 * Radicale 账号密码的加密存储(需求文档硬性要求:加密存储 AndroidKeyStore,
 * 代码与仓库中不得出现任何凭据)。
 *
 * 密钥本身永远留在 AndroidKeyStore 里,不导出、不落盘;落盘的只有密文 + IV,
 * 存在 CalendarAccountEntity 之外的单独一张小表(或直接用 EncryptedSharedPreferences,
 * 两种都可以,这里用最朴素的"自己管 Cipher"实现,少一层依赖)。
 *
 * 硬性要求:密码解密失败不得静默存成空密码,必须报错——见 [decrypt] 直接抛异常,
 * 调用方(同步流程)必须处理这个异常并提示用户重新输入密码,不能吞掉。
 */
class CredentialStore(private val keyAlias: String) {

    private val keyStore = KeyStore.getInstance("AndroidKeyStore").apply { load(null) }

    private fun getOrCreateKey(): SecretKey {
        (keyStore.getKey(keyAlias, null) as? SecretKey)?.let { return it }

        val keyGenerator = KeyGenerator.getInstance(KeyProperties.KEY_ALGORITHM_AES, "AndroidKeyStore")
        val spec = KeyGenParameterSpec.Builder(
            keyAlias,
            KeyProperties.PURPOSE_ENCRYPT or KeyProperties.PURPOSE_DECRYPT
        )
            .setBlockModes(KeyProperties.BLOCK_MODE_GCM)
            .setEncryptionPaddings(KeyProperties.ENCRYPTION_PADDING_NONE)
            .build()
        keyGenerator.init(spec)
        return keyGenerator.generateKey()
    }

    /** 加密后返回 "ivBase64:cipherTextBase64",两段都要存,解密时都要用到。 */
    fun encrypt(plainPassword: String): String {
        val cipher = Cipher.getInstance("AES/GCM/NoPadding")
        cipher.init(Cipher.ENCRYPT_MODE, getOrCreateKey())
        val cipherBytes = cipher.doFinal(plainPassword.toByteArray(Charsets.UTF_8))
        val ivBase64 = android.util.Base64.encodeToString(cipher.iv, android.util.Base64.NO_WRAP)
        val cipherBase64 = android.util.Base64.encodeToString(cipherBytes, android.util.Base64.NO_WRAP)
        return "$ivBase64:$cipherBase64"
    }

    /**
     * 解密。失败(密钥丢失、数据损坏、GCM 校验失败等)直接抛异常,
     * 调用方必须捕获并提示用户——不许吞掉异常后用空字符串当密码继续走同步流程,
     * 那样会导致"静默用空密码连接服务器"这种更难排查的问题。
     */
    fun decrypt(stored: String): String {
        val parts = stored.split(":")
        require(parts.size == 2) { "密码密文格式不对,无法解密" }

        val iv = android.util.Base64.decode(parts[0], android.util.Base64.NO_WRAP)
        val cipherBytes = android.util.Base64.decode(parts[1], android.util.Base64.NO_WRAP)

        val key = keyStore.getKey(keyAlias, null) as? SecretKey
            ?: throw CredentialDecryptException("AndroidKeyStore 里找不到对应密钥($keyAlias),可能是应用数据被清理或换了设备,需要用户重新输入密码")

        val cipher = Cipher.getInstance("AES/GCM/NoPadding")
        try {
            cipher.init(Cipher.DECRYPT_MODE, key, GCMParameterSpec(128, iv))
            return String(cipher.doFinal(cipherBytes), Charsets.UTF_8)
        } catch (e: Exception) {
            throw CredentialDecryptException("密码解密失败,拒绝使用空密码继续同步,需要用户重新输入密码", e)
        }
    }
}

class CredentialDecryptException(message: String, cause: Throwable? = null) : Exception(message, cause)
