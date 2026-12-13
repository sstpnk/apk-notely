package tech.stpnk.notely

import android.content.Context
import android.security.keystore.KeyGenParameterSpec
import android.security.keystore.KeyProperties
import android.util.Base64
import org.json.JSONObject
import org.json.JSONArray
import java.security.KeyStore
import javax.crypto.Cipher
import javax.crypto.KeyGenerator
import javax.crypto.SecretKey
import javax.crypto.spec.GCMParameterSpec

data class KeepCredentials(val email: String, val masterToken: String, val deviceId: String)

class KeepCredentialStore(context: Context) {
    private val prefs = context.getSharedPreferences("keep_credentials", Context.MODE_PRIVATE)
    private val alias = "notely_keep_credentials"

    private fun key(): SecretKey {
        val store = KeyStore.getInstance("AndroidKeyStore").apply { load(null) }
        (store.getKey(alias, null) as? SecretKey)?.let { return it }
        val generator = KeyGenerator.getInstance(KeyProperties.KEY_ALGORITHM_AES, "AndroidKeyStore")
        generator.init(KeyGenParameterSpec.Builder(alias, KeyProperties.PURPOSE_ENCRYPT or KeyProperties.PURPOSE_DECRYPT)
            .setBlockModes(KeyProperties.BLOCK_MODE_GCM)
            .setEncryptionPaddings(KeyProperties.ENCRYPTION_PADDING_NONE).build())
        return generator.generateKey()
    }

    private fun write(json: JSONObject) {
        val cipher = Cipher.getInstance("AES/GCM/NoPadding")
        cipher.init(Cipher.ENCRYPT_MODE, key())
        val payload = json.toString().toByteArray(Charsets.UTF_8)
        val encrypted = cipher.doFinal(payload)
        check(prefs.edit().putString("iv", Base64.encodeToString(cipher.iv, Base64.NO_WRAP))
            .putString("data", Base64.encodeToString(encrypted, Base64.NO_WRAP)).commit())
    }

    private fun read(): JSONObject? {
        val iv = prefs.getString("iv", null) ?: return null
        val data = prefs.getString("data", null) ?: return null
        val cipher = Cipher.getInstance("AES/GCM/NoPadding")
        cipher.init(Cipher.DECRYPT_MODE, key(), GCMParameterSpec(128, Base64.decode(iv, Base64.NO_WRAP)))
        return JSONObject(String(cipher.doFinal(Base64.decode(data, Base64.NO_WRAP)), Charsets.UTF_8))
    }

    private fun accounts(json: JSONObject): List<KeepCredentials> {
        val array = json.optJSONArray("accounts") ?: JSONArray().put(json)
        return (0 until array.length()).map { array.getJSONObject(it) }.map {
            KeepCredentials(it.getString("email"), it.getString("token"), it.getString("deviceId"))
        }
    }
    private fun persist(items: List<KeepCredentials>, active: String) {
        val array = JSONArray()
        items.forEach { array.put(JSONObject().put("email", it.email).put("token", it.masterToken).put("deviceId", it.deviceId)) }
        write(JSONObject().put("accounts", array).put("active", active))
    }
    fun all(): List<KeepCredentials> = read()?.let { accounts(it) } ?: emptyList()
    fun load(): KeepCredentials? {
        val json = read() ?: return null
        val items = accounts(json)
        return items.firstOrNull { it.email == json.optString("active") } ?: items.firstOrNull()
    }
    fun save(credentials: KeepCredentials) {
        val items = all().filterNot { it.email.equals(credentials.email, true) } + credentials
        persist(items, credentials.email)
    }
    fun select(email: String) {
        val items = all()
        require(items.any { it.email == email })
        persist(items, email)
    }
    fun clear() {
        val selected = load() ?: return
        val remaining = all().filterNot { it.email == selected.email }
        if (remaining.isEmpty()) prefs.edit().clear().apply() else persist(remaining, remaining.first().email)
    }
}
