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

data class KeepItem(val text: String, val checked: Boolean, val depth: Int, val id: String = "", val parentItemId: String = "")
data class KeepNote(val title: String, val text: String, val pinned: Boolean,
    val archived: Boolean = false, val trashed: Boolean = false,
    val created: String = "", val modified: String = "", val order: Long = 0,
    val items: List<KeepItem> = emptyList(), val id: String = "", val type: String = "",
    val labelIds: Set<String> = emptySet(), val hasReminder: Boolean = false, val collaborators: Set<String> = emptySet(),
    val taskIds: Set<String> = emptySet())
data class KeepResult(val notes: List<KeepNote>, val nodeCount: Int, val pages: Int, val noteNodes: Int,
    val version: String = "", val raw: Map<String, JSONObject> = emptyMap(), val labels: List<KeepLabel> = emptyList(),
    val userInfo: JSONObject = JSONObject())
data class KeepLabel(val id: String, val name: String)
open class KeepFailure(message: String) : IOException(message)
class KeepSaveIssue(message: String, val verificationOnly: Boolean) : KeepFailure(message)

class KeepClient {
    private val tokens = mutableMapOf<Pair<KeepCredentials, String>, String>()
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

    private fun accessToken(credentials: KeepCredentials, scope: String = "https://www.googleapis.com/auth/memento https://www.googleapis.com/auth/reminders"): String {
        val key = credentials to scope
        tokens[key]?.let { return it }
        val auth = auth(mapOf(
            "accountType" to "HOSTED_OR_GOOGLE", "Email" to credentials.email, "has_permission" to "1",
            "EncryptedPasswd" to credentials.masterToken,
            "service" to "oauth2:$scope",
            "source" to "android", "androidId" to credentials.deviceId, "app" to "com.google.android.keep",
            "client_sig" to SIGNATURE, "device_country" to "us", "operatorCountry" to "us",
            "lang" to "en", "sdk_version" to "17", "google_play_services_version" to "240913000"
        ), if (scope.contains("/tasks")) "доступ к Google Tasks" else "доступ к Keep")
        val token = auth["Auth"]?.takeIf { it.isNotBlank() } ?: throw KeepFailure("Google не выдал токен Keep.")
        tokens[key] = token
        return token
    }

    fun loadNotes(credentials: KeepCredentials): KeepResult {
        val token = accessToken(credentials)
        val body = requestBody(JSONArray())
        var labels = emptyList<KeepLabel>()
        var userInfo = JSONObject()
        val nodes = linkedMapOf<String, JSONObject>()
        var version: String? = null
        val seenVersions = mutableSetOf<String>()
        repeat(1000) { pageNumber ->
            if (version != null) body.put("targetVersion", version)
            val response = changes(credentials, token, body)
            response.optJSONObject("userInfo")?.let { userInfo = it; labels = parseLabels(it.optJSONArray("labels") ?: JSONArray()) }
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
                nodes.values.count { it.optString("type") in setOf("NOTE", "LIST") }, nextVersion, nodes, labels, userInfo
            )
            if (!seenVersions.add(nextVersion)) throw KeepFailure("Google Keep повторил страницу синхронизации.")
            version = nextVersion
        }
        throw KeepFailure("Превышено число страниц синхронизации Google Keep.")
    }

    private fun taskService(credentials: KeepCredentials): KeepTasks {
        val profileToken = accessToken(credentials, "https://www.googleapis.com/auth/userinfo.profile")
        val connection = URL("https://www.googleapis.com/oauth2/v3/userinfo").openConnection() as HttpURLConnection
        val accountId: String
        try {
            connection.connectTimeout = 10000; connection.readTimeout = 10000; connection.instanceFollowRedirects = false
            connection.setRequestProperty("Authorization", "Bearer $profileToken")
            if (connection.responseCode != 200) throw KeepFailure("Не удалось определить аккаунт для Google Tasks.")
            accountId = JSONObject(connection.inputStream.bufferedReader().use { it.readText().take(16384) }).optString("sub")
            if (!accountId.matches(Regex("[0-9]{10,30}"))) throw KeepFailure("Google не вернул идентификатор аккаунта для Tasks.")
        } finally { connection.disconnect() }
        return KeepTasks(credentials, accessToken(credentials, "https://www.googleapis.com/auth/tasks"), accountId)
    }

    fun loadReminders(credentials: KeepCredentials): KeepTaskState = taskService(credentials).read()

    fun saveReminder(credentials: KeepCredentials, note: KeepNote, draft: ReminderDraft): KeepResult {
        val current = loadNotes(credentials)
        val fresh = current.notes.firstOrNull { it.id == note.id } ?: throw KeepFailure("Заметка больше не существует.")
        val serverId = current.raw[note.id]?.optString("serverId").orEmpty()
        if (serverId.isBlank()) throw KeepFailure("Сначала сохраните текст или название заметки.")
        taskService(credentials).save(fresh, serverId, draft)
        val deleted = draft.action != "SAVE"
        if ((draft.taskId in fresh.taskIds) == !deleted) return current
        val root = taskReferenceChange(current.raw.getValue(note.id), draft.taskId, deleted, timestamp())
        var error: IOException? = null
        try { changes(credentials, accessToken(credentials), requestBody(JSONArray().put(root)).put("targetVersion", current.version)) }
        catch (e: IOException) { error = e }
        repeat(3) {
            val loaded = loadNotes(credentials)
            if ((loaded.notes.firstOrNull { it.id == note.id }?.taskIds?.contains(draft.taskId) == true) == !deleted) return loaded
        }
        throw KeepSaveIssue("Задача обновлена в Google Tasks, но связь с заметкой ещё не подтверждена. Повторная проверка не создаст новую задачу." + (error?.message?.let { "\n$it" } ?: ""), true)
    }

    fun saveNote(credentials: KeepCredentials, original: KeepResult, note: KeepNote, edit: KeepEdit): KeepResult {
        val current = loadNotes(credentials)
        if (matchesEdit(current, note.id, edit)) return current
        val fresh = current.notes.firstOrNull { it.id == note.id }
        val baseline = if (fresh != null && sameContent(fresh, note)) current else original
        val now = timestamp()
        val updates = buildChanges(baseline.raw, current.raw, note, edit.title, edit.text, edit.items, now,
            edit.pinned, edit.archived, edit.labelIds, edit.invitees, edit.trashed)
        if (updates.length() == 0) return current
        return writeAndVerify(note, edit, {
            val response = changes(credentials, accessToken(credentials), requestBody(updates).put("targetVersion", current.version))
            val results = response.optJSONArray("writeResults") ?: JSONArray()
            val failed = (0 until results.length()).mapNotNull { results.optJSONObject(it) }
                .firstOrNull { it.optString("status") !in listOf("SUCCESS", "") }
            if (failed != null) throw KeepFailure("Google отклонил изменение: " + failed.optString("status").takeIf { it.matches(Regex("[A-Z_]{1,60}")) }.orEmpty())
        }, { loadNotes(credentials) })
    }

    fun checkSaved(credentials: KeepCredentials, note: KeepNote, edit: KeepEdit): KeepResult =
        verifySaved(note, edit, { loadNotes(credentials) })

    fun createNote(credentials: KeepCredentials, note: KeepNote, edit: KeepEdit, moveChecked: Boolean): KeepResult {
        val current = loadNotes(credentials)
        if (matchesEdit(current, note.id, edit)) return current
        if (current.raw.containsKey(note.id)) throw KeepSaveIssue("Заметка уже появилась на сервере, но её содержимое отличается. Сначала проверьте сохранение.", true)
        val nodes = newNoteChanges(note, edit, moveChecked, timestamp(), current.notes.maxOfOrNull { it.order } ?: 0)
        return writeAndVerify(note, edit, {
            changes(credentials, accessToken(credentials), requestBody(nodes).put("targetVersion", current.version))
        }, { loadNotes(credentials) })
    }

    fun createLabel(credentials: KeepCredentials, name: String): KeepResult = saveLabel(credentials, null, name, false)

    fun saveLabel(credentials: KeepCredentials, id: String?, name: String, delete: Boolean): KeepResult {
        val current = loadNotes(credentials)
        val change = labelChange(current, id, name, delete, timestamp())
        if (change.length() == 0) return current
        val labelId = change.getJSONObject("userInfo").getJSONArray("labels").let { array ->
            id ?: array.getJSONObject(array.length() - 1).getString("mainId")
        }
        val body = requestBody(change.getJSONArray("nodes")).put("targetVersion", current.version).put("userInfo", change.getJSONObject("userInfo"))
        var writeError: IOException? = null
        try { changes(credentials, accessToken(credentials), body) } catch (e: IOException) { writeError = e }
        val loaded = loadNotes(credentials)
        val confirmed = if (delete) loaded.labels.none { it.id == labelId } && loaded.notes.none { labelId in it.labelIds }
            else loaded.labels.any { it.id == labelId && it.name == name.trim() }
        if (!confirmed) throw KeepFailure(writeError?.message ?: "Изменение ярлыка не подтвердилось. Обновите список ярлыков перед повтором.")
        return loaded
    }

    fun saveSetting(credentials: KeepCredentials, key: String, value: Boolean): KeepResult {
        val current = loadNotes(credentials)
        val userInfo = settingChange(current.userInfo, key, value, timestamp())
        changes(credentials, accessToken(credentials), requestBody(JSONArray()).put("targetVersion", current.version).put("userInfo", userInfo))
        val loaded = loadNotes(credentials)
        if (readSettings(loaded.userInfo)[key] != value) throw KeepFailure("Google Keep не подтвердил изменение настройки.")
        return loaded
    }

    private fun requestBody(nodes: JSONArray) = JSONObject().put("nodes", nodes).put("clientTimestamp", timestamp())
        .put("requestHeader", JSONObject().put("clientSessionId", "s--${System.currentTimeMillis()}--${UUID.randomUUID()}")
            .put("clientPlatform", "ANDROID")
            .put("clientVersion", JSONObject().put("major", "9").put("minor", "9").put("build", "9").put("revision", "9"))
            .put("capabilities", JSONArray().apply {
                listOf("NC", "PI", "LB", "AN", "SH", "DR", "TR", "IN", "SNB", "MI", "CO").forEach { put(JSONObject().put("type", it)) }
            }))

    private fun changes(credentials: KeepCredentials, token: String, body: JSONObject): JSONObject {
        val connection = URL("https://www.googleapis.com/notes/v1/changes").openConnection() as HttpURLConnection
        try {
            connection.requestMethod = "POST"; connection.doOutput = true; connection.instanceFollowRedirects = false
            connection.connectTimeout = 20000; connection.readTimeout = 30000
            connection.setRequestProperty("Authorization", "OAuth $token")
            connection.setRequestProperty("Content-Type", "application/json; charset=utf-8")
            connection.outputStream.use { it.write(body.toString().toByteArray(Charsets.UTF_8)) }
            val code = connection.responseCode
            if (code !in 200..299) {
                val error = connection.errorStream?.bufferedReader()?.use { it.readText().take(16384) }.orEmpty()
                throw KeepFailure(GoogleApiError.describe(code, error, credentials.email, token, credentials.masterToken))
            }
            return JSONObject(connection.inputStream.bufferedReader().use { it.readText() })
        } finally { connection.disconnect() }
    }

    private fun timestamp() = SimpleDateFormat("yyyy-MM-dd'T'HH:mm:ss.SSS'Z'", Locale.US).apply {
        timeZone = TimeZone.getTimeZone("UTC")
    }.format(Date())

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

        private fun cleanNode(source: JSONObject) = JSONObject(source.toString()).apply {
            listOf("clientChanges", "serverChanges", "xplatModel", "representation", "mergeConflict").forEach { remove(it) }
        }

        fun activeTaskIds(node: JSONObject): Set<String> {
            val tasks = node.optJSONArray("tasks") ?: JSONArray()
            return (0 until tasks.length()).mapNotNull { tasks.optJSONObject(it) }
                .filterNot { it.optBoolean("deleted") }.map { it.optString("taskId") }.filter { it.isNotBlank() }.toSet()
        }

        fun taskReferenceChange(source: JSONObject, taskId: String, removed: Boolean, now: String): JSONObject {
            val root = cleanNode(source)
            val tasks = root.optJSONArray("tasks") ?: JSONArray()
            val records = (0 until tasks.length()).mapNotNull { tasks.optJSONObject(it) }.filterNot { it.optString("taskId") == taskId }
            root.put("tasks", JSONArray(records + JSONObject().put("taskId", taskId).put("deleted", removed)))
            root.getJSONObject("timestamps").put("updated", now)
            return root
        }

        fun labelChange(current: KeepResult, id: String?, name: String, delete: Boolean, now: String): JSONObject {
            val trimmed = name.trim()
            if (!delete && (trimmed.isEmpty() || trimmed.length > 50)) throw KeepFailure("Название ярлыка должно содержать от 1 до 50 символов.")
            if (!delete && current.labels.any { it.id != id && it.name.equals(trimmed, true) }) throw KeepFailure("Ярлык с таким названием уже существует.")
            if (id != null && current.labels.none { it.id == id }) {
                if (delete) return JSONObject()
                throw KeepFailure("Ярлык уже удалён. Обновите список ярлыков.")
            }
            val source = current.userInfo.optJSONArray("labels") ?: JSONArray()
            val labels = JSONArray(source.toString())
            val label = if (id == null) JSONObject().put("mainId", "tag.${UUID.randomUUID().toString().replace("-", "").take(12)}.${System.currentTimeMillis().toString(16)}")
                .put("name", trimmed).put("timestamps", JSONObject().put("kind", "notes#timestamps").put("created", now))
                .put("lastMerged", "1970-01-01T00:00:00.000Z").also { labels.put(it) }
            else (0 until labels.length()).mapNotNull { labels.optJSONObject(it) }.firstOrNull { it.optString("mainId") == id }
                ?: throw KeepFailure("Google не вернул данные ярлыка для изменения.")
            val stamps = label.optJSONObject("timestamps") ?: JSONObject().also { label.put("timestamps", it) }
            stamps.put("updated", now)
            if (delete) stamps.put("deleted", now) else { label.put("name", trimmed); stamps.put("userEdited", now) }
            val nodes = JSONArray()
            if (delete) current.notes.filter { id in it.labelIds }.forEach { note ->
                val root = cleanNode(current.raw.getValue(note.id))
                val refs = root.optJSONArray("labelIds") ?: JSONArray()
                for (i in 0 until refs.length()) refs.optJSONObject(i)?.takeIf { it.optString("labelId") == id }?.put("deleted", now)
                root.getJSONObject("timestamps").put("updated", now)
                nodes.put(root)
            }
            val info = JSONObject(current.userInfo.toString()).put("labels", labels)
            val infoStamps = info.optJSONObject("timestamps") ?: JSONObject().also { info.put("timestamps", it) }
            infoStamps.put("updated", now)
            return JSONObject().put("nodes", nodes).put("userInfo", info)
        }

        private val settingFields = mapOf(
            "addToEnd" to ("GLOBAL_NEW_LIST_ITEM_PLACEMENT" to "globalNewListItemPlacementValue"),
            "moveChecked" to ("GLOBAL_CHECKED_LIST_ITEMS_POLICY" to "globalCheckedListItemsPolicyValue"),
            "sharing" to ("SHARING_ENABLED" to "sharingEnabledValue"),
            "linkPreviews" to ("WEB_EMBEDS_ENABLED" to "webEmbedsEnabledValue")
        )

        fun readSettings(info: JSONObject): Map<String, Boolean> {
            val rows = info.optJSONObject("settings")?.optJSONArray("singleSettings") ?: JSONArray()
            return settingFields.mapNotNull { (key, fields) ->
                val row = (0 until rows.length()).mapNotNull { rows.optJSONObject(it) }.firstOrNull { it.optString("type") == fields.first }
                    ?: return@mapNotNull null
                key to when (key) {
                    "addToEnd" -> row.optString(fields.second) == "BOTTOM"
                    "moveChecked" -> row.optString(fields.second) == "GRAVEYARD"
                    else -> row.optBoolean(fields.second)
                }
            }.toMap()
        }

        fun settingChange(source: JSONObject, key: String, value: Boolean, now: String): JSONObject {
            val fields = settingFields[key] ?: throw KeepFailure("Неизвестная настройка.")
            val info = JSONObject(source.toString()).apply { remove("labels") }
            val settings = info.optJSONObject("settings") ?: JSONObject().also { info.put("settings", it) }
            val rows = settings.optJSONArray("singleSettings") ?: JSONArray().also { settings.put("singleSettings", it) }
            val row = (0 until rows.length()).mapNotNull { rows.optJSONObject(it) }.firstOrNull { it.optString("type") == fields.first }
                ?: JSONObject().put("type", fields.first).also { rows.put(it) }
            row.put(fields.second, when (key) { "addToEnd" -> if (value) "BOTTOM" else "TOP"; "moveChecked" -> if (value) "GRAVEYARD" else "DEFAULT"; else -> value })
            val stamps = info.optJSONObject("timestamps") ?: JSONObject().also { info.put("timestamps", it) }
            stamps.put("updated", now)
            return info
        }

        fun newId() = "${System.currentTimeMillis().toString(16)}.${UUID.randomUUID().toString().replace("-", "").take(16)}"

        private fun newListItem(id: String, noteId: String, parentServerId: Any?, now: String) =
            JSONObject().put("id", id).put("kind", "notes#node").put("type", "LIST_ITEM")
                .put("parentId", noteId).put("parentServerId", parentServerId ?: JSONObject.NULL)
                .put("timestamps", JSONObject().put("kind", "notes#timestamps").put("created", now).put("updated", now).put("userEdited", now))
                .put("nodeSettings", JSONObject().put("newListItemPlacement", "BOTTOM").put("graveyardState", "COLLAPSED").put("checkedListItemsPolicy", "GRAVEYARD"))
                .put("annotationsGroup", JSONObject().put("kind", "notes#annotationsGroup"))

        fun newNoteChanges(note: KeepNote, edit: KeepEdit, moveChecked: Boolean, now: String, highestOrder: Long): JSONArray {
            if (note.type !in listOf("NOTE", "LIST")) throw KeepFailure("Неизвестный тип заметки.")
            if (note.type == "LIST" && edit.items.any { '\n' in it.text || '\r' in it.text })
                throw KeepFailure("Перенос строки должен создавать отдельный пункт списка.")
            val root = JSONObject().put("id", note.id).put("kind", "notes#node").put("type", note.type).put("parentId", "root")
                .put("title", edit.title).put("isPinned", edit.pinned).put("isArchived", edit.archived).put("color", "DEFAULT")
                .put("sortValue", highestOrder + 1000000L)
                .put("timestamps", JSONObject().put("kind", "notes#timestamps").put("created", now).put("updated", now).put("userEdited", now))
                .put("nodeSettings", JSONObject().put("newListItemPlacement", "BOTTOM").put("graveyardState", "COLLAPSED")
                    .put("checkedListItemsPolicy", if (moveChecked) "GRAVEYARD" else "DEFAULT"))
                .put("annotationsGroup", JSONObject().put("kind", "notes#annotationsGroup"))
                .put("labelIds", JSONArray(edit.labelIds.map { JSONObject().put("labelId", it).put("deleted", "1970-01-01T00:00:00.000Z") }))
            if (edit.invitees.isNotEmpty()) root.put("shareRequests", JSONArray(edit.invitees.map { JSONObject().put("email", it).put("type", "WR") }))
            val nodes = JSONArray().put(root)
            val children = if (note.type == "LIST") edit.items else if (edit.text.isNotEmpty()) listOf(KeepItem(edit.text, false, 0, newId())) else emptyList()
            children.forEachIndexed { index, item ->
                nodes.put(newListItem(item.id, note.id, null, now).put("text", item.text).put("checked", item.checked)
                    .put("superListItemId", item.parentItemId).put("sortValue", (children.size - index).toLong() * 1000000L))
            }
            return nodes
        }

        fun sameContent(a: KeepNote, b: KeepNote): Boolean = a.id == b.id && a.type == b.type && a.title == b.title &&
            a.pinned == b.pinned && a.archived == b.archived && a.trashed == b.trashed && a.labelIds == b.labelIds &&
            (if (a.type == "LIST") a.items == b.items else a.text == b.text)

        fun matchesEdit(result: KeepResult, id: String, edit: KeepEdit): Boolean {
            val saved = result.notes.firstOrNull { it.id == id } ?: return false
            return saved.title == edit.title && saved.pinned == edit.pinned && saved.archived == edit.archived &&
                saved.trashed == edit.trashed && saved.labelIds == edit.labelIds && saved.collaborators.containsAll(edit.invitees) && if (saved.type == "LIST") saved.items == edit.items else saved.text == edit.text
        }

        fun writeAndVerify(note: KeepNote, edit: KeepEdit, write: () -> Unit, read: () -> KeepResult): KeepResult {
            var error: IOException? = null
            try { write() } catch (e: IOException) { error = e }
            catch (_: org.json.JSONException) { error = IOException("Google вернул неожиданный ответ на запись.") }
            return verifySaved(note, edit, read, error)
        }

        fun verifySaved(note: KeepNote, edit: KeepEdit, read: () -> KeepResult, writeError: IOException? = null): KeepResult {
            var last: KeepResult? = null
            repeat(3) {
                try {
                    last = read()
                    if (matchesEdit(last!!, note.id, edit)) return last!!
                } catch (_: IOException) { }
            }
            val saved = last?.notes?.firstOrNull { it.id == note.id }
            if (saved != null && sameContent(saved, note)) throw KeepSaveIssue(
                "Изменения не сохранены: Google вернул прежнее содержимое заметки. Правки остались в редакторе. Можно повторить сохранение." +
                    (writeError?.message?.let { "\n$it" } ?: ""), false)
            if (last != null) throw KeepSaveIssue(
                "Содержимое в Google Keep отличается от ваших правок: сохранение подтверждено не полностью либо заметку изменили на другом устройстве. Правки остались в редакторе. Сначала проверьте состояние на сервере; повторная отправка автоматически не выполняется.", true)
            throw KeepSaveIssue("Не удалось связаться с Google Keep для проверки результата. Правки остались в редакторе. Нажмите «Проверить на сервере»: эта кнопка только загружает заметку и не отправляет её повторно.", true)
        }

        private fun deleted(value: String) = value.isNotBlank() && value != "null" && value != "0" &&
            !value.matches(Regex("1970-01-01T00:00:00(?:\\.0+)?Z")) && value > "1970-01-01"

        fun parseLabels(array: JSONArray): List<KeepLabel> = (0 until array.length()).mapNotNull { array.optJSONObject(it) }
            .filterNot { deleted(it.optJSONObject("timestamps")?.optString("deleted", "").orEmpty()) }
            .filter { it.optString("mainId").isNotBlank() && it.optString("name").isNotBlank() }
            .map { KeepLabel(it.getString("mainId"), it.getString("name")) }.sortedBy { it.name.lowercase() }

        private fun parseLabelIds(array: JSONArray): Set<String> = (0 until array.length()).mapNotNull { array.optJSONObject(it) }
            .filterNot { deleted(it.optString("deleted", "")) }.map { it.optString("labelId") }.filter { it.isNotBlank() }.toSet()

        fun buildChanges(original: Map<String, JSONObject>, current: Map<String, JSONObject>, note: KeepNote,
                         title: String, text: String, edits: List<KeepItem>, now: String,
                         pinned: Boolean = note.pinned, archived: Boolean = note.archived, labelIds: Set<String> = note.labelIds, invitees: Set<String> = emptySet(), trashed: Boolean = note.trashed): JSONArray {
            val changed = linkedMapOf<String, JSONObject>()
            fun edit(id: String): JSONObject {
                changed[id]?.let { return it }
                val before = original[id] ?: throw KeepFailure("Заметка изменилась. Обновите список и повторите.")
                val fresh = current[id] ?: throw KeepFailure("Заметка удалена или изменилась. Обновите список.")
                val fields = listOf("baseVersion", "title", "text", "checked", "superListItemId", "parentId", "sortValue", "isPinned", "isArchived", "labelIds", "timestamps")
                if (fields.any { before.opt(it)?.toString() != fresh.opt(it)?.toString() })
                    throw KeepFailure("Заметка изменилась на другом устройстве. Обновите список и повторите.")
                val node = cleanNode(fresh)
                val stamps = node.optJSONObject("timestamps") ?: JSONObject().also { node.put("timestamps", it) }
                stamps.put("updated", now).put("userEdited", now)
                changed[id] = node
                return node
            }
            if (invitees.isNotEmpty()) {
                val root = edit(note.id)
                val requests = root.optJSONArray("shareRequests") ?: JSONArray()
                val pending = (0 until requests.length()).mapNotNull { requests.optJSONObject(it) }
                    .filterNot { it.optString("email") in invitees }
                root.put("shareRequests", JSONArray(pending + invitees.map { JSONObject().put("email", it).put("type", "WR") }))
            }
            if (labelIds != note.labelIds) {
                val root = edit(note.id)
                val old = root.optJSONArray("labelIds") ?: JSONArray()
                val references = (0 until old.length()).mapNotNull { old.optJSONObject(it) }.associateBy { it.optString("labelId") }
                root.put("labelIds", JSONArray((references.keys + labelIds).map { id ->
                    JSONObject(references[id]?.toString() ?: "{}").put("labelId", id)
                        .put("deleted", if (id in labelIds) "1970-01-01T00:00:00.000Z" else now)
                }))
            }
            if (trashed != note.trashed) {
                val root = edit(note.id)
                root.put("trashState", if (trashed) 1 else -1)
                root.getJSONObject("timestamps").put("trashed", if (trashed) now else "1970-01-01T00:00:00.000Z")
            }
            if (title != note.title) edit(note.id).put("title", title)
            if (pinned != note.pinned) edit(note.id).put("isPinned", pinned)
            if (archived != note.archived) edit(note.id).put("isArchived", archived)
            if (note.type == "NOTE" && text != note.text) {
                val children = original.values.filter { it.optString("parentId") == note.id && it.optString("type") == "LIST_ITEM" }
                val child = children.singleOrNull()?.takeIf { it.optString("text") == note.text }
                    ?: throw KeepFailure("Не удалось однозначно определить текстовый блок заметки; изменения не отправлены.")
                edit(child.getString("id")).put("text", text)
                edit(note.id)
            }
            if (note.type == "LIST" && edits != note.items) {
                if (edits.any { '\n' in it.text || '\r' in it.text } || edits.map { it.id }.toSet().size != edits.size)
                    throw KeepFailure("Некорректные пункты списка; изменения не отправлены.")
                val existing = note.items.associateBy { it.id }
                if (!edits.map { it.id }.containsAll(existing.keys))
                    throw KeepFailure("Удаление пунктов этим редактором не поддерживается.")
                val parents = mutableMapOf<String, KeepItem>()
                for (item in edits) {
                    val parent = parents[item.parentItemId]
                    if (item.id.isBlank() || (item.parentItemId.isNotBlank() && parent == null) ||
                        item.depth != (parent?.depth?.plus(1) ?: 0))
                        throw KeepFailure("Некорректная вложенность списка; изменения не отправлены.")
                    parents[item.id] = item
                }
                val reordered = edits.map { it.id } != note.items.map { it.id }
                if (reordered) {
                    val freshItems = parseNotes(JSONArray(current.values.toList())).firstOrNull { it.id == note.id }?.items
                    if (freshItems != note.items) throw KeepFailure("Список изменился на другом устройстве. Обновите заметки.")
                }
                val root = edit(note.id)
                edits.forEachIndexed { index, item ->
                    val before = existing[item.id]
                    if (before == item && !reordered) return@forEachIndexed
                    val node = if (before != null) edit(item.id) else {
                        if (original.containsKey(item.id) || current.containsKey(item.id))
                            throw KeepFailure("Конфликт идентификаторов пунктов списка.")
                        newListItem(item.id, note.id, root.opt("serverId"), now)
                            .also { changed[item.id] = it }
                    }
                    node.put("text", item.text).put("checked", item.checked).put("superListItemId", item.parentItemId)
                    if (reordered) node.put("sortValue", (edits.size - index).toLong() * 1000000L)
                }
            }
            return JSONArray(changed.values.toList())
        }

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
                        node.optBoolean("isArchived"), marked(node, "trashed") || node.optString("trashState") == "TRASHED" || node.optInt("trashState") == 1,
                        timestamps?.optString("created", "").orEmpty(), timestamps?.optString("userEdited", timestamps.optString("updated", "")).orEmpty(),
                        node.optLong("sortValue"), nested, node.optString("id"), node.optString("type"),
                        parseLabelIds(node.optJSONArray("labelIds") ?: JSONArray()),
                        activeTaskIds(node).isNotEmpty(),
                        listOf("roleInfo", "shareRequests").flatMap { field ->
                            val array = node.optJSONArray(field) ?: JSONArray()
                            (0 until array.length()).mapNotNull { array.optJSONObject(it) }
                                .filter { it.optString("type") != "RM" }.map { it.optString("email") }
                        }.filter { it.isNotBlank() }.toSet(), activeTaskIds(node))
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
                result.add(KeepItem(node.optString("text"), node.optBoolean("checked"), depth, id,
                    node.optString("superListItemId", "").takeIf { it in ids } ?: ""))
                byParent[id].orEmpty().forEach { add(it, depth + 1) }
            }
            byParent[""].orEmpty().forEach { add(it, 0) }
            items.forEach { add(it, 0) }
            return result
        }
    }
}
