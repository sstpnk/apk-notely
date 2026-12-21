package tech.stpnk.notely

import android.content.Context

class KeepSettings(context: Context) {
    private val prefs = context.getSharedPreferences("appearance", Context.MODE_PRIVATE)
    fun get(key: String) = prefs.getBoolean(key, key == "addToEnd" || key == "moveChecked")
    fun set(key: String, value: Boolean) { prefs.edit().putBoolean(key, value).apply() }
    fun applyServer(info: org.json.JSONObject) {
        val edit = prefs.edit()
        KeepClient.readSettings(info).forEach { (key, value) -> edit.putBoolean(key, value) }
        edit.apply()
    }
}
