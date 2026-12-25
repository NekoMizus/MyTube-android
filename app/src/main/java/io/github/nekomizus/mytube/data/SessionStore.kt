package io.github.nekomizus.mytube.data

import android.content.Context
import android.security.keystore.KeyGenParameterSpec
import android.security.keystore.KeyProperties
import android.util.AtomicFile
import androidx.core.content.edit
import org.json.JSONArray
import org.json.JSONException
import org.json.JSONObject
import java.io.File
import java.security.KeyStore
import java.util.UUID
import javax.crypto.Cipher
import javax.crypto.KeyGenerator
import javax.crypto.SecretKey
import javax.crypto.spec.GCMParameterSpec

class Login(
    val instance: Instance, val token: String, val owner: Long? = null,
    val session: String = UUID.randomUUID().toString(),
) {
    // A new sign-in never inherits device files or work, even for the same user.
    val deviceKey = owner?.let {
        UUID.nameUUIDFromBytes("$session:$it:${instance.address}".encodeToByteArray()).toString()
    }
}

/** This record binds the token and its destination together. No password ever enters the store. */
class SessionStore(context: Context) {
    private val file = AtomicFile(File(context.noBackupFilesDir, "session"))
    private val preferences = context.getSharedPreferences("connection", Context.MODE_PRIVATE)

    val recent: List<String>
        get() = try {
            val list = JSONArray(preferences.getString("recent", "[]"))
            (0 until list.length()).mapNotNull { index ->
                runCatching { Instance.parse(list.getString(index)).address }.getOrNull()
            }.distinct().take(5)
        } catch (_: JSONException) {
            emptyList()
        }

    fun rememberAddress(address: String) = saveAddresses((listOf(address) + (recent - address)).take(5))

    fun forgetAddress(address: String) = saveAddresses(recent - address)

    private fun saveAddresses(addresses: List<String>) {
        preferences.edit { putString("recent", JSONArray(addresses).toString()) }
    }

    fun load(): Login? {
        if (!file.baseFile.exists()) return null
        val bytes = file.readFully()
        require(bytes.size > 12)
        val cipher = Cipher.getInstance("AES/GCM/NoPadding")
        cipher.init(Cipher.DECRYPT_MODE, key(), GCMParameterSpec(128, bytes, 0, 12))
        val data = JSONObject(cipher.doFinal(bytes, 12, bytes.size - 12).decodeToString())
        return Login(Instance.parse(data.getString("address")), data.getString("token"),
            data.count("owner"), data.text("session") ?: UUID.randomUUID().toString())
    }

    fun save(login: Login) {
        val cipher = Cipher.getInstance("AES/GCM/NoPadding")
        cipher.init(Cipher.ENCRYPT_MODE, key())
        check(cipher.iv.size == 12)
        val data = JSONObject().put("address", login.instance.address).put("token", login.token)
            .put("owner", login.owner).put("session", login.session)
        val bytes = cipher.iv + cipher.doFinal(data.toString().encodeToByteArray())
        val output = file.startWrite()
        try {
            output.write(bytes)
            file.finishWrite(output)
        } catch (e: Exception) {
            file.failWrite(output)
            throw e
        }
    }

    fun clear() = file.delete()

    private fun key(): SecretKey {
        val alias = "mytube-login"
        val provider = "AndroidKeyStore"
        val store = KeyStore.getInstance(provider).apply { load(null) }
        (store.getKey(alias, null) as? SecretKey)?.let { return it }
        val generator = KeyGenerator.getInstance(KeyProperties.KEY_ALGORITHM_AES, provider)
        generator.init(
            KeyGenParameterSpec.Builder(alias, KeyProperties.PURPOSE_ENCRYPT or KeyProperties.PURPOSE_DECRYPT)
                .setBlockModes(KeyProperties.BLOCK_MODE_GCM)
                .setEncryptionPaddings(KeyProperties.ENCRYPTION_PADDING_NONE)
                .build()
        )
        return generator.generateKey()
    }
}
