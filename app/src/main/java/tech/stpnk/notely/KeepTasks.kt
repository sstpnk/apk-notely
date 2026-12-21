package tech.stpnk.notely

import org.json.JSONArray
import org.json.JSONObject
import java.io.IOException
import java.net.HttpURLConnection
import java.net.URL
import java.util.Calendar
import java.util.TimeZone
import java.util.UUID

data class KeepReminder(val id: String, val listId: String, val revision: String, val title: String,
    val date: List<Int>, val time: List<Int>, val zone: String, val deleted: Boolean, val completed: Boolean,
    val noteServerIds: Set<String>, val seriesId: String)
data class KeepTaskList(val id: String, val revision: String)
data class KeepTaskState(val tasks: Map<String, KeepReminder>, val lists: Map<String, KeepTaskList>,
    val defaultList: String, val cursor: JSONArray)
data class ReminderDraft(val taskId: String, val year: Int, val month: Int, val day: Int, val hour: Int,
    val minute: Int, val zone: String, val daily: Boolean = false, val action: String = "SAVE",
    val seriesId: String = "", val expectedRevision: String = "") {
    val date get() = listOf(year, month, day)
    val time get() = listOf(hour, minute, 0)
    fun epochSeconds(): Long = Calendar.getInstance(TimeZone.getTimeZone(zone)).apply {
        isLenient = false; clear(); set(year, month - 1, day, hour, minute, 0)
    }.timeInMillis / 1000
}

class KeepTasks(private val credentials: KeepCredentials, private val token: String, private val accountId: String) {
    fun read(): KeepTaskState = parse(post(request(accountId, null, null)))

    fun save(note: KeepNote, serverId: String, draft: ReminderDraft): KeepTaskState {
        val state = read()
        val existing = state.tasks[draft.taskId]
        if (matches(existing, serverId, draft)) return state
        if (draft.action != "SAVE" && existing == null) return state
        if (existing != null && draft.expectedRevision.isNotBlank() && existing.revision != draft.expectedRevision)
            throw KeepFailure("Напоминание изменилось в Google Tasks. Закройте окно и откройте его заново, чтобы не перезаписать новые данные.")
        if (existing != null && existing.deleted && draft.action == "SAVE")
            throw KeepFailure("Задача уже удалена в Google Tasks. Закройте окно и загрузите напоминания заново.")
        val ops = mutations(state, existing, note.title.ifBlank { note.text.lineSequence().firstOrNull().orEmpty() }.take(1024), serverId, draft)
        var writeError: IOException? = null
        try { post(request(accountId, state.cursor, ops)) } catch (e: IOException) { writeError = e }
        var latest: KeepTaskState? = null
        repeat(3) {
            try {
                latest = read()
                if (matches(latest!!.tasks[draft.taskId], serverId, draft)) return latest!!
            } catch (_: IOException) { }
        }
        throw KeepSaveIssue("Результат операции с напоминанием пока не подтверждён. Закройте это сообщение и нажмите ту же кнопку ещё раз: сначала будет прочитано состояние Google Tasks; существующая задача с тем же идентификатором повторно не создаётся." +
            (writeError?.message?.let { "\n$it" } ?: ""), true)
    }

    private fun post(body: JSONArray): JSONArray {
        val connection = URL("https://tasks-pa.clients6.google.com/\$rpc/google.internal.tasks.v1.TasksApiService/Sync").openConnection() as HttpURLConnection
        try {
            connection.requestMethod = "POST"; connection.doOutput = true; connection.instanceFollowRedirects = false
            connection.connectTimeout = 20000; connection.readTimeout = 30000
            connection.setRequestProperty("Authorization", "Bearer $token")
            connection.setRequestProperty("Content-Type", "application/json+protobuf")
            connection.outputStream.use { it.write(body.toString().toByteArray(Charsets.UTF_8)) }
            val code = connection.responseCode
            if (code !in 200..299) {
                val error = connection.errorStream?.bufferedReader()?.use { it.readText().take(16384) }.orEmpty()
                throw KeepFailure(GoogleApiError.describe(code, error, credentials.email, token, credentials.masterToken, service = "Google Tasks"))
            }
            val response = connection.inputStream.bufferedReader().use { it.readText() }
            return try { JSONArray(response) } catch (_: org.json.JSONException) { throw KeepFailure("Google Tasks вернул неожиданный формат ответа.") }
        } finally { connection.disconnect() }
    }

    companion object {
        fun id() = UUID.randomUUID().toString().replace("-", "").take(16)
        private fun a(vararg values: Any?): JSONArray = JSONArray().apply { values.forEach { put(it ?: JSONObject.NULL) } }
        private fun JSONArray.array(index: Int) = optJSONArray(index)
        private fun JSONArray.string(index: Int) = if (isNull(index)) "" else optString(index, "")
        private fun ints(array: JSONArray?): List<Int> = if (array == null) emptyList() else (0 until array.length()).map { array.optInt(it) }

        fun request(accountId: String, cursor: JSONArray?, operations: JSONArray?): JSONArray {
            val sync = if (operations == null) {
                val queries = JSONArray("[[null,[]],[[]],[null,null,[]],[null,null,null,[]],[null,null,null,null,null,[]],[null,null,null,null,[null,null,[null,1,null,1,1,1]]],[null,null,null,null,[null,null,[1,null,null,1,1,1]]]]")
                a(queries, a())
            } else a(null, a(cursor, null, a(a(operations, a()))))
            return a(sync, null, a(null, a(accountId)), null, a(id(), a(null, 4)), a())
        }

        fun parse(response: JSONArray): KeepTaskState {
            val tasks = linkedMapOf<String, KeepReminder>()
            val lists = linkedMapOf<String, KeepTaskList>()
            var defaultList = ""
            val events = response.array(0) ?: JSONArray()
            for (i in 0 until events.length()) {
                val event = events.optJSONArray(i) ?: continue
                event.array(1)?.let { prefs -> if (prefs.string(0).isNotBlank()) defaultList = prefs.string(0) }
                event.array(3)?.let { list ->
                    if (list.string(0).isNotBlank()) lists[list.string(0)] = KeepTaskList(list.string(0), list.array(6)?.string(1).orEmpty())
                }
                val task = event.array(2) ?: continue
                val taskId = task.string(0)
                if (taskId.isBlank()) continue
                val fields = task.array(1) ?: JSONArray()
                val timing = task.array(8)?.array(0)
                val references = fields.array(7)?.array(8) ?: JSONArray()
                tasks[taskId] = KeepReminder(taskId, task.string(3), task.array(7)?.string(1).orEmpty(), fields.string(1),
                    ints(timing?.array(1) ?: fields.array(3)), ints(timing?.array(2)), timing?.string(3).orEmpty(),
                    fields.optInt(5) == 1, fields.optInt(0) == 1,
                    (0 until references.length()).map { references.optString(it) }.filter { it.isNotBlank() }.toSet(), fields.string(9))
            }
            val rawCursor = response.array(2)?.array(0) ?: throw KeepFailure("Google Tasks не вернул отметку синхронизации.")
            val seconds = rawCursor.optString(0).toLongOrNull() ?: throw KeepFailure("Google Tasks вернул некорректную отметку синхронизации.")
            val cursor = JSONArray(rawCursor.toString()).put(0, seconds)
            return KeepTaskState(tasks, lists, defaultList, cursor)
        }

        fun matches(task: KeepReminder?, serverId: String, draft: ReminderDraft): Boolean = when (draft.action) {
            "DELETE" -> task == null || task.deleted
            "UNLINK" -> task == null || task.deleted || serverId !in task.noteServerIds
            else -> task != null && !task.deleted && serverId in task.noteServerIds && task.date == draft.date &&
                task.time.getOrElse(0) { 0 } == draft.hour && task.time.getOrElse(1) { 0 } == draft.minute &&
                task.zone == draft.zone && (!draft.daily || task.seriesId.isNotBlank())
        }

        fun mutations(state: KeepTaskState, task: KeepReminder?, title: String, serverId: String, draft: ReminderDraft,
                      now: JSONArray = a(System.currentTimeMillis() / 1000, (System.currentTimeMillis() % 1000) * 1000000)): JSONArray {
            val ops = JSONArray()
            val local = mutableMapOf<String, Int>()
            fun op(entity: Int, entityId: String, revision: String = ""): JSONArray {
                val count = local[entityId] ?: 0
                val row = a(id(), entity, entityId, if (count == 0) a(1) else a(1, count))
                row.put(9, now); row.put(25, 1)
                if (ops.length() > 0) row.put(26, ops.length())
                if (count > 0) row.put(27, if (count == 1) a(1) else a(1, count - 1))
                else if (revision.isNotBlank()) row.put(27, a(null, revision))
                ops.put(row); local[entityId] = count + 1
                return row
            }
            val listId = task?.listId?.takeIf { it.isNotBlank() } ?: state.defaultList
            val list = state.lists[listId] ?: throw KeepFailure("Google Tasks не вернул основной список задач.")
            val date = JSONArray(draft.date); val time = JSONArray(draft.time)
            val timing = a(a(null, date, time, draft.zone, null, a(draft.epochSeconds())))
            val extension = JSONArray().put(8, a(serverId))
            val revision = task?.revision.orEmpty()
            when (draft.action) {
                "DELETE" -> {
                    op(3, draft.taskId, revision).put(6, a(a(null, a(6, 13)), JSONArray().put(5, 1).put(12, now)))
                    op(4, listId, list.revision).put(8, JSONArray().put(0, draft.taskId).put(7, 1))
                }
                "UNLINK" -> {
                    op(3, draft.taskId, revision).put(6, a(a(null, a(8, 6, 13)), a()))
                    op(3, draft.taskId).put(18, a())
                }
                else -> {
                    if (task == null) {
                        val patch = JSONArray().put(3, date).put(7, JSONArray().put(8, a()))
                        op(3, draft.taskId).put(6, a(JSONArray("[[[8,[null,[9]]]],[4,6,13]]"), patch))
                        op(3, draft.taskId).put(11, a(a(null, a(1)), timing))
                        op(4, listId, list.revision).put(8, JSONArray().put(0, draft.taskId).put(6, 1))
                        op(3, draft.taskId).put(10, a(null, listId))
                    }
                    if (task == null || serverId !in task.noteServerIds) {
                        op(3, draft.taskId, revision).put(6, a(JSONArray("[[[8,[[[9,[null,[1]]]]]]],[6,13]]"), JSONArray().put(7, extension)))
                        op(3, draft.taskId).put(18, a())
                    }
                    val patch = JSONArray().put(1, title).put(3, date)
                    op(3, draft.taskId, revision).put(6, a(a(null, a(2, 4, 1, 6, 5, 13)), patch))
                    op(3, draft.taskId).put(18, a())
                    op(3, draft.taskId).put(11, a(a(null, a(1)), timing))
                    if (draft.daily && task?.seriesId.isNullOrBlank()) {
                        val seriesId = draft.seriesId.ifBlank { throw KeepFailure("Не задан идентификатор серии напоминаний.") }
                        val template = JSONArray(patch.toString()).put(7, extension)
                        op(6, seriesId).put(16, a(JSONArray("[[[1,[null,[2,3,8,18]]]]]"), a(template)))
                        op(6, seriesId).put(15, a(a(a(), null, null, null, 1, date, time, draft.zone)))
                        op(6, seriesId).put(17, a(null, null, null, listId))
                        op(3, draft.taskId).put(6, a(a(null, a(10, 4)), JSONArray().put(3, date).put(9, seriesId)))
                        op(6, seriesId).put(34, a(null, null, null, draft.taskId))
                        op(3, draft.taskId).put(11, a(a(null, a(1)), timing))
                    }
                }
            }
            return ops
        }
    }
}
