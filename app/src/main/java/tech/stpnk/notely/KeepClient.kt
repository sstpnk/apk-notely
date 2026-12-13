package tech.stpnk.notely

import org.json.JSONArray
import org.json.JSONObject
import java.io.IOException
import java.net.HttpURLConnection
import java.net.URL
import java.net.URLEncoder
import java.security.SecureRandom
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import java.util.TimeZone
import java.util.UUID

data class KeepItem(val text: String, val checked: Boolean, val depth: Int)
data class KeepNote(val title: String, val text: String, val pinned: Boolean,
    val archived: Boolean = false, val trashed: Boolean = false,
    val created: String = "", val modified: String = "", val order: Long = 0,
    val items: List<KeepItem> = emptyList())
data class KeepResult(val notes: List<KeepNote>, val nodeCount: Int, val pages: Int, val noteNodes: Int)
class KeepFailure(message: String) : IOException(message)

class KeepClient {
    fun profilePhoto(credentials: KeepCredentials): android.graphics.Bitmap? {
        val result = auth(mapOf(
            "accountType" to "HOSTED_OR_GOOGLE", "Email" to credentials.email, "has_permission" to "1",
            "EncryptedPasswd" to credentials.masterToken, "service" to "oauth2:https://www.googleapis.com/auth/userinfo.profile",
            "source" to "android", "androidId" to credentials.deviceId, "app" to "com.google.android.keep",
            "client_sig" to SIGNATURE, "device_country" to "us", "operatorCountry" to "us", "lang" to "en",
            "sdk_version" to "17", "google_play_services_version" to "240913000"
        ), "профиль")
        val token = result["Auth"] ?: return null
        val user = URL("https://www.googleapis.com/oauth2/v3/userinfo").openConnection() as HttpURLConnection
        val photo: String
        try {
            user.connectTimeout = 10000; user.readTimeout = 10000; user.instanceFollowRedirects = false
            user.setRequestProperty("Authorization", "Bearer $token")
            if (user.responseCode != 200) return null
            photo = JSONObject(user.inputStream.bufferedReader().use { it.readText().take(16384) }).optString("picture", "")
        } finally { user.disconnect() }
        val url = URL(photo)
        if (url.protocol != "https" || !url.host.endsWith(".googleusercontent.com")) return null
        val connection = url.openConnection() as HttpURLConnection
        try {
            connection.connectTimeout = 10000; connection.readTimeout = 10000; connection.instanceFollowRedirects = false
            if (connection.responseCode != 200 || connection.contentLength > 1024 * 1024) return null
            val bytes = connection.inputStream.use { input ->
                val out = java.io.ByteArrayOutputStream()
                val buffer = ByteArray(8192)
                while (true) {
                    val count = input.read(buffer)
                    if (count < 0) break
                    if (out.size() + count > 1024 * 1024) return null
                    out.write(buffer, 0, count)
                }
                out.toByteArray()
            }
            return android.graphics.BitmapFactory.decodeByteArray(bytes, 0, bytes.size)
        } finally { connection.disconnect() }
    }
    fun exchange(webToken: String): KeepCredentials {
        val deviceId = ByteArray(8).also { SecureRandom().nextBytes(it) }.joinToString("") { "%02x".format(it) }
        val result = auth(mapOf(
            "accountType" to "HOSTED_OR_GOOGLE", "Email" to "", "has_permission" to "1",
            "add_account" to "1", "ACCESS_TOKEN" to "1", "Token" to webToken,
            "service" to "ac2dm", "source" to "android", "androidId" to deviceId,
            "device_country" to "us", "operatorCountry" to "us", "lang" to "en", "sdk_version" to "17",
            "google_play_services_version" to "240913000", "client_sig" to SIGNATURE,
            "callerSig" to SIGNATURE, "droidguard_results" to "dummy123"
        ), "обмен входа")
        val email = result["Email"].orEmpty()
        val token = result["Token"].orEmpty()
        if (email.isBlank() || token.isBlank()) throw KeepFailure("Google не вернул аккаунт или мастер-токен.")
        return KeepCredentials(email, token, deviceId)
    }

    fun loadNotes(credentials: KeepCredentials): KeepResult {
        val auth = auth(mapOf(
            "accountType" to "HOSTED_OR_GOOGLE", "Email" to credentials.email, "has_permission" to "1",
            "EncryptedPasswd" to credentials.masterToken,
            "service" to "oauth2:https://www.googleapis.com/auth/memento https://www.googleapis.com/auth/reminders",
            "source" to "android", "androidId" to credentials.deviceId, "app" to "com.google.android.keep",
            "client_sig" to SIGNATURE, "device_country" to "us", "operatorCountry" to "us",
            "lang" to "en", "sdk_version" to "17", "google_play_services_version" to "240913000"
        ), "доступ к Keep")
        val token = auth["Auth"].orEmpty()
        if (token.isBlank()) throw KeepFailure("Google не выдал токен Keep.")
        val date = SimpleDateFormat("yyyy-MM-dd'T'HH:mm:ss.SSS'Z'", Locale.US).apply {
            timeZone = TimeZone.getTimeZone("UTC")
        }.format(Date())
        val body = JSONObject().put("nodes", JSONArray()).put("clientTimestamp", date)
            .put("requestHeader", JSONObject().put("clientSessionId", "s--${System.currentTimeMillis()}--${UUID.randomUUID()}")
                .put("clientPlatform", "ANDROID")
                .put("clientVersion", JSONObject().put("major", "9").put("minor", "9").put("build", "9").put("revision", "9"))
                .put("capabilities", JSONArray().apply {
                    listOf("NC", "PI", "LB", "AN", "SH", "DR", "TR", "IN", "SNB", "MI", "CO").forEach { put(JSONObject().put("type", it)) }
                }))
        val nodes = linkedMapOf<String, JSONObject>()
        var version: String? = null
        val seenVersions = mutableSetOf<String>()
        repeat(1000) { pageNumber ->
            if (version != null) body.put("targetVersion", version)
            val connection = URL("https://www.googleapis.com/notes/v1/changes").openConnection() as HttpURLConnection
            try {
            connection.requestMethod = "POST"
            connection.connectTimeout = 20000; connection.readTimeout = 30000
            connection.instanceFollowRedirects = false; connection.doOutput = true
            connection.setRequestProperty("Authorization", "OAuth $token")
            connection.setRequestProperty("Content-Type", "application/json; charset=utf-8")
            connection.outputStream.use { it.write(body.toString().toByteArray(Charsets.UTF_8)) }
            val code = connection.responseCode
            if (code !in 200..299) {
                val errorBody = connection.errorStream?.bufferedReader()?.use { it.readText().take(16384) }.orEmpty()
                throw KeepFailure(GoogleApiError.describe(code, errorBody, credentials.email, token, credentials.masterToken))
            }
            val response = JSONObject(connection.inputStream.bufferedReader().use { it.readText() })
            if (response.optBoolean("forceFullResync") || response.optBoolean("upgradeRecommended"))
                throw KeepFailure("Google Keep требует обновить клиент или повторить синхронизацию.")
            val nextVersion = response.optString("toVersion", "")
            if (nextVersion.isBlank() || !response.has("truncated")) throw KeepFailure("Google Keep вернул неожиданный формат синхронизации.")
            val page = response.optJSONArray("nodes")
            if (response.has("nodes") && !response.isNull("nodes") && page == null)
                throw KeepFailure("Google Keep вернул неожиданный формат заметок.")
            mergeNodes(nodes, page ?: JSONArray())
            if (!response.optBoolean("truncated")) return KeepResult(
                parseNotes(JSONArray(nodes.values.toList())), nodes.size, pageNumber + 1,
                nodes.values.count { it.optString("type") in setOf("NOTE", "LIST") }
            )
            if (!seenVersions.add(nextVersion)) throw KeepFailure("Google Keep повторил страницу синхронизации.")
            version = nextVersion
            } finally { connection.disconnect() }
        }
        throw KeepFailure("Превышено число страниц синхронизации Google Keep.")
    }

    private fun auth(fields: Map<String, String>, stage: String): Map<String, String> {
        val connection = URL("https://android.clients.google.com/auth").openConnection() as HttpURLConnection
        try {
            connection.requestMethod = "POST"; connection.doOutput = true
            connection.connectTimeout = 20000; connection.readTimeout = 30000
            connection.instanceFollowRedirects = false
            connection.setRequestProperty("User-Agent", "GoogleAuth/1.4")
            connection.setRequestProperty("Accept-Encoding", "identity")
            connection.setRequestProperty("Content-Type", "application/x-www-form-urlencoded")
            val form = fields.entries.joinToString("&") { (key, value) ->
                "${URLEncoder.encode(key, "UTF-8")}=${URLEncoder.encode(value, "UTF-8")}"
            }
            connection.outputStream.use { it.write(form.toByteArray(Charsets.UTF_8)) }
            val code = connection.responseCode
            val stream = if (code in 200..299) connection.inputStream else connection.errorStream
            val result = stream?.bufferedReader()?.use { it.readText().take(65536) }.orEmpty().lineSequence()
                .filter { '=' in it }.associate { it.substringBefore('=') to it.substringAfter('=') }
            val error = result["Error"]?.takeIf { it.matches(Regex("[A-Za-z0-9_]{1,80}")) }
            if (code !in 200..299 || error != null) throw KeepFailure("Google: $stage, HTTP $code" + (error?.let { ", $it" } ?: ""))
            return result
        } finally { connection.disconnect() }
    }

    companion object {
        private const val SIGNATURE = "38918a453d07199354f8b19af05ec6562ced5788"

        fun mergeNodes(nodes: MutableMap<String, JSONObject>, page: JSONArray) {
            for (i in 0 until page.length()) {
                val node = page.optJSONObject(i) ?: continue
                val id = node.optString("id", "")
                if (id.isBlank()) continue
                if (!node.has("parentId") && !node.has("type")) nodes.remove(id) else nodes[id] = node
            }
        }

        fun parseNotes(nodes: JSONArray): List<KeepNote> {
            val objects = (0 until nodes.length()).mapNotNull { nodes.optJSONObject(it) }
            fun marked(node: JSONObject, field: String): Boolean {
                val value = node.optJSONObject("timestamps")?.optString(field, "").orEmpty()
                return value.isNotBlank() && value != "null" && value != "0" &&
                    !value.matches(Regex("1970-01-01T00:00:00(?:\\.0+)?Z")) && value > "1970-01-01"
            }
            val children = objects.filter { it.optString("type") == "LIST_ITEM" && !marked(it, "deleted") && !marked(it, "trashed") }
                .groupBy { it.optString("parentId") }
            return objects.filter { it.optString("type") in setOf("NOTE", "LIST") }
                .filter { !marked(it, "deleted") }
                .map { node ->
                    val items = children[node.optString("id")].orEmpty().sortedByDescending { it.optLong("sortValue") }
                    val list = node.optString("type") == "LIST"
                    val nested = if (list) orderedItems(items) else emptyList()
                    val text = if (list) nested.joinToString("\n") { ("  ".repeat(it.depth)) + (if (it.checked) "☑ " else "☐ ") + it.text }
                        else items.joinToString("\n") { it.optString("text") }
                    val timestamps = node.optJSONObject("timestamps")
                    KeepNote(node.optString("title"), text, node.optBoolean("isPinned"),
                        node.optBoolean("isArchived"), marked(node, "trashed") || node.optString("trashState") == "TRASHED",
                        timestamps?.optString("created", "").orEmpty(), timestamps?.optString("userEdited", timestamps.optString("updated", "")).orEmpty(),
                        node.optLong("sortValue"), nested)
                }.sortedByDescending { it.pinned }
        }

        private fun orderedItems(items: List<JSONObject>): List<KeepItem> {
            val ids = items.map { it.optString("id") }.toSet()
            val byParent = items.groupBy { it.optString("superListItemId", "").takeIf { id -> id in ids } ?: "" }
            val result = mutableListOf<KeepItem>()
            val visited = mutableSetOf<String>()
            fun add(node: JSONObject, depth: Int) {
                val id = node.optString("id")
                if (!visited.add(id)) return
                result.add(KeepItem(node.optString("text"), node.optBoolean("checked"), depth.coerceAtMost(4)))
                byParent[id].orEmpty().forEach { add(it, depth + 1) }
            }
            byParent[""].orEmpty().forEach { add(it, 0) }
            items.forEach { add(it, 0) }
            return result
        }
    }
}
