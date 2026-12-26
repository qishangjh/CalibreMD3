package io.legado.app.data.security

import android.content.Context
import android.security.keystore.KeyGenParameterSpec
import android.security.keystore.KeyProperties
import io.legado.app.data.source.calibre.OneDriveToken
import io.legado.app.data.source.calibre.OneDriveTokenStore
import io.legado.app.data.source.calibre.oneDriveJson
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import kotlinx.serialization.decodeFromString
import kotlinx.serialization.encodeToString
import java.security.KeyStore
import java.util.Base64
import javax.crypto.Cipher
import javax.crypto.KeyGenerator
import javax.crypto.SecretKey
import javax.crypto.spec.GCMParameterSpec

/** 使用 Android Keystore AES-GCM 加密保存 OneDrive 令牌，禁止明文落盘。 */
class AndroidOneDriveTokenStore(
    context: Context,
    /** 不同权限模式（AppFolder / 全盘）使用不同存储键，切换后强制重新授权。 */
    keySuffix: String = "",
) : OneDriveTokenStore {

    private val prefs = context.applicationContext.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
    private val tokenKey = KEY_TOKEN + keySuffix

    override suspend fun load(): OneDriveToken? = withContext(Dispatchers.IO) {
        val encoded = prefs.getString(tokenKey, null) ?: return@withContext null
        runCatching {
            val payload = Base64.getDecoder().decode(encoded)
            val cipher = Cipher.getInstance(TRANSFORMATION)
            cipher.init(
                Cipher.DECRYPT_MODE,
                getOrCreateKey(),
                GCMParameterSpec(GCM_TAG_LENGTH_BITS, payload, 0, IV_LENGTH_BYTES),
            )
            val plain = cipher.doFinal(payload, IV_LENGTH_BYTES, payload.size - IV_LENGTH_BYTES)
            oneDriveJson.decodeFromString<OneDriveToken>(String(plain, Charsets.UTF_8))
        }.getOrNull()
    }

    override suspend fun save(token: OneDriveToken) = withContext(Dispatchers.IO) {
        val plain = oneDriveJson.encodeToString(token).toByteArray(Charsets.UTF_8)
        val cipher = Cipher.getInstance(TRANSFORMATION)
        cipher.init(Cipher.ENCRYPT_MODE, getOrCreateKey())
        val payload = cipher.iv + cipher.doFinal(plain)
        prefs.edit().putString(tokenKey, Base64.getEncoder().encodeToString(payload)).commit()
        Unit
    }

    override suspend fun clear() = withContext(Dispatchers.IO) {
        prefs.edit().remove(tokenKey).commit()
        Unit
    }

    @Synchronized
    private fun getOrCreateKey(): SecretKey {
        val keyStore = KeyStore.getInstance(KEY_STORE).apply { load(null) }
        (keyStore.getKey(KEY_ALIAS, null) as? SecretKey)?.let { return it }
        return KeyGenerator.getInstance(KeyProperties.KEY_ALGORITHM_AES, KEY_STORE).run {
            init(
                KeyGenParameterSpec.Builder(KEY_ALIAS, KeyProperties.PURPOSE_ENCRYPT or KeyProperties.PURPOSE_DECRYPT)
                    .setBlockModes(KeyProperties.BLOCK_MODE_GCM)
                    .setEncryptionPaddings(KeyProperties.ENCRYPTION_PADDING_NONE)
                    .build()
            )
            generateKey()
        }
    }

    private companion object {
        const val PREFS_NAME = "calibre_onedrive_token"
        const val KEY_TOKEN = "encrypted_token"
        const val KEY_STORE = "AndroidKeyStore"
        const val KEY_ALIAS = "legado_calibre_onedrive_token_v1"
        const val TRANSFORMATION = "AES/GCM/NoPadding"
        const val IV_LENGTH_BYTES = 12
        const val GCM_TAG_LENGTH_BITS = 128
    }
}
