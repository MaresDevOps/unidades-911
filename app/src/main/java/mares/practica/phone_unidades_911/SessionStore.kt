package mares.practica.phone_unidades_911

import android.content.Context
import android.security.keystore.KeyGenParameterSpec
import android.security.keystore.KeyProperties
import android.util.Base64
import androidx.core.content.edit
import java.security.KeyStore
import javax.crypto.Cipher
import javax.crypto.KeyGenerator
import javax.crypto.SecretKey
import javax.crypto.spec.GCMParameterSpec

class SessionStore(context: Context) {
    private val prefs = context.applicationContext.getSharedPreferences("cad_session", Context.MODE_PRIVATE)
    private fun key(): SecretKey {
        val store = KeyStore.getInstance("AndroidKeyStore").apply { load(null) }
        return (store.getKey("cad_session", null) as? SecretKey) ?: KeyGenerator.getInstance(KeyProperties.KEY_ALGORITHM_AES, "AndroidKeyStore").apply {
            init(KeyGenParameterSpec.Builder("cad_session", KeyProperties.PURPOSE_ENCRYPT or KeyProperties.PURPOSE_DECRYPT)
                .setBlockModes(KeyProperties.BLOCK_MODE_GCM).setEncryptionPaddings(KeyProperties.ENCRYPTION_PADDING_NONE).build())
        }.generateKey()
    }
    fun save(token: String, code: String, username: String) {
        val cipher = Cipher.getInstance("AES/GCM/NoPadding").apply { init(Cipher.ENCRYPT_MODE, key()) }
        prefs.edit {
            putString("token", Base64.encodeToString(cipher.doFinal(token.toByteArray()), Base64.NO_WRAP))
            putString("iv", Base64.encodeToString(cipher.iv, Base64.NO_WRAP)).putString("code", code).putString("username", username).remove("accepted_dispatch")
        }
        cached = token
    }
    fun token(): String {
        cached?.let { return it }
        return runCatching {
            val data = prefs.getString("token", null) ?: return ""
            val cipher = Cipher.getInstance("AES/GCM/NoPadding").apply {
                init(Cipher.DECRYPT_MODE, key(), GCMParameterSpec(128, Base64.decode(prefs.getString("iv", ""), Base64.NO_WRAP)))
            }
            String(cipher.doFinal(Base64.decode(data, Base64.NO_WRAP))).also { cached = it }
        }.getOrElse { clear(); "" }
    }
    fun expiryMillis(): Long? = runCatching {
        SessionRules.expiryMillis(String(Base64.decode(token().split(".")[1], Base64.URL_SAFE or Base64.NO_PADDING or Base64.NO_WRAP), Charsets.UTF_8))
    }.getOrNull()
    fun acceptedKey() = prefs.getString("accepted_dispatch", "").orEmpty()
    fun acceptDispatch(key: String) { prefs.edit { putString("accepted_dispatch", key) } }
    fun code() = prefs.getString("code", "").orEmpty()
    fun username() = prefs.getString("username", "").orEmpty()
    fun clear() { cached = ""; prefs.edit { clear() } }
    companion object {
        @Volatile private var cached: String? = null
    }
}
