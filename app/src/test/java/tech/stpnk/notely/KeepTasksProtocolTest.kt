package tech.stpnk.notely

import org.json.JSONArray
import org.json.JSONObject
import org.junit.Assert.*
import org.junit.Test

class KeepTasksProtocolTest {
    private val capture = JSONObject(javaClass.getResourceAsStream("/tasks-sync-capture.json")!!.bufferedReader().use { it.readText() })
    private fun response(entry: Int) = capture.getJSONObject(entry.toString()).getJSONArray("response")
    private fun operations(entry: Int): JSONArray {
        val batches = capture.getJSONObject(entry.toString()).getJSONArray("request").getJSONArray(0).getJSONArray(1).getJSONArray(2)
        return JSONArray().apply {
            for (i in 0 until batches.length()) {
                val rows = batches.getJSONArray(i).getJSONArray(0)
                for (j in 0 until rows.length()) put(rows.getJSONArray(j))
            }
        }
    }
    private fun state(entry: Int): KeepTaskState {
        val first = KeepTasks.parse(response(13))
        return KeepTasks.parse(response(entry)).copy(lists = first.lists, defaultList = first.defaultList)
    }
    private fun draft(task: KeepReminder, action: String = "SAVE", daily: Boolean = false, series: String = "") =
        ReminderDraft(task.id, task.date[0], task.date[1], task.date[2], task.time.getOrElse(0) { 0 }, task.time.getOrElse(1) { 0 }, task.zone, daily, action, series)

    private fun canonical(op: JSONArray): JSONObject {
        val row = JSONArray(op.toString())
        row.put(0, "operation")
        row.put(9, JSONArray("[1,0]"))
        // Request ordinal can have gaps in the captured web client; it is not an entity version.
        row.put(26, JSONObject.NULL)
        row.optJSONArray(11)?.optJSONArray(1)?.optJSONArray(0)?.optJSONArray(2)?.let { time ->
            while (time.length() < 3) time.put(0)
        }
        row.optJSONArray(15)?.optJSONArray(0)?.optJSONArray(6)?.let { time -> while (time.length() < 3) time.put(0) }
        return JSONObject().put("operation", row)
    }
    private fun compare(expected: JSONArray, actual: JSONArray) {
        assertEquals(expected.length(), actual.length())
        for (i in 0 until expected.length()) assertTrue("Captured operation $i differs: " + actual.getJSONArray(i),
            canonical(expected.getJSONArray(i)).similar(canonical(actual.getJSONArray(i))))
    }

    @Test fun initialReadEnvelopeMatchesCapturedQueriesWithoutCapturedIdentityOrHeaders() {
        val actual = KeepTasks.request("123456789012345678901", null, null)
        val expected = capture.getJSONObject("13").getJSONArray("request")
        assertTrue(expected.getJSONArray(0).similar(actual.getJSONArray(0)))
        assertEquals("123456789012345678901", actual.getJSONArray(2).getJSONArray(1).getString(0))
        val state = KeepTasks.parse(response(13))
        assertTrue(state.lists.containsKey(state.defaultList))
    }

    @Test fun creationMatchesTheFourCapturedCreationOperations() {
        val first = KeepTasks.parse(response(13))
        val created = KeepTasks.parse(response(14)).tasks.values.single()
        val spec = draft(created)
        val captured = operations(14)
        val actual = KeepTasks.mutations(first, null, "Title", "note-server", spec, captured.getJSONArray(0).getJSONArray(9))
        compare(captured, JSONArray((0 until 4).map { actual.getJSONArray(it) }))
    }

    @Test fun linkUsesCapturedNestedKeepExtensionMaskAndPreservesTaskIdentity() {
        val first = state(14)
        val task = first.tasks.values.single()
        val linked = KeepTasks.parse(response(18)).tasks.values.single()
        val expected = operations(18)
        val actual = KeepTasks.mutations(first, task, task.title, linked.noteServerIds.single(), draft(task), expected.getJSONArray(0).getJSONArray(9))
        compare(expected, JSONArray(listOf(actual.getJSONArray(0), actual.getJSONArray(1))))
    }

    @Test fun dateAndTimeChangeMatchesCapturedPatchAndReminderSchedule() {
        val first = state(38)
        val old = first.tasks.values.single()
        val target = KeepTasks.parse(response(49)).tasks.values.single()
        val expected = operations(49)
        val actual = KeepTasks.mutations(first, old, target.title, target.noteServerIds.single(), draft(target), expected.getJSONArray(0).getJSONArray(9))
        compare(expected, actual)
        assertTrue(KeepTasks.matches(target, target.noteServerIds.single(), draft(target)))
    }

    @Test fun dailySeriesMatchesCapturedTemplateRuleMoveAndAnchor() {
        val first = state(18)
        val old = first.tasks.values.single()
        val target = KeepTasks.parse(response(29)).tasks.values.first()
        val expected = operations(29)
        val actual = KeepTasks.mutations(first, old, target.title, target.noteServerIds.single(), draft(target, daily = true, series = target.seriesId), expected.getJSONArray(0).getJSONArray(9))
        compare(expected, actual)
        assertTrue(KeepTasks.matches(target, target.noteServerIds.single(), draft(target, daily = true)))
    }

    @Test fun deletingTaskAndUnlinkingNoteAreDifferentCapturedOperations() {
        val first = state(49)
        val task = first.tasks.values.single()
        val expected = operations(52)
        val listVersion = expected.getJSONArray(1).getJSONArray(27).getString(1)
        val withListVersion = first.copy(lists = first.lists + (task.listId to KeepTaskList(task.listId, listVersion)))
        compare(expected, KeepTasks.mutations(withListVersion, task, task.title, task.noteServerIds.single(), draft(task, "DELETE"), expected.getJSONArray(0).getJSONArray(9)))
        val deleted = KeepTasks.parse(response(52)).tasks.values.single()
        assertTrue(deleted.deleted)
        assertTrue(KeepTasks.matches(deleted, task.noteServerIds.single(), draft(task, "DELETE")))

        val recurring = state(29)
        val linked = recurring.tasks.values.first()
        val unlink = operations(61)
        compare(unlink, KeepTasks.mutations(recurring, linked, linked.title, linked.noteServerIds.single(), draft(linked, "UNLINK"), unlink.getJSONArray(0).getJSONArray(9)))
        val unlinked = KeepTasks.parse(response(61)).tasks.values.single()
        assertFalse(unlinked.deleted)
        assertEquals(linked.seriesId, unlinked.seriesId)
        assertTrue(KeepTasks.matches(unlinked, linked.noteServerIds.single(), draft(linked, "UNLINK")))
    }

    @Test fun mutationEnvelopeHasOneOperationBatchWithFreshNonceAndServerCursor() {
        val state = state(18)
        val ops = operations(28)
        val request = KeepTasks.request("123456789012345678901", state.cursor, ops)
        assertTrue(state.cursor.similar(request.getJSONArray(0).getJSONArray(1).getJSONArray(0)))
        assertTrue(ops.similar(request.getJSONArray(0).getJSONArray(1).getJSONArray(2).getJSONArray(0).getJSONArray(0)))
        assertFalse(request.toString().contains("authorization"))
    }
}
