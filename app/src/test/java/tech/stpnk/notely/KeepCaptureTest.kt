package tech.stpnk.notely

import org.json.JSONArray
import org.json.JSONObject
import org.junit.Assert.*
import org.junit.Test

class KeepCaptureTest {
    private val capture = JSONObject(javaClass.getResourceAsStream("/keep-metadata-capture.json")!!.bufferedReader().use { it.readText() })
    private val now = "2031-02-03T04:05:06.000Z"
    private fun item(entry: Int, type: String) = capture.getJSONObject(entry.toString()).getJSONObject(type)
    private fun result(entry: Int): KeepResult {
        val response = item(entry, "response")
        val info = response.optJSONObject("userInfo") ?: JSONObject()
        val nodes = response.optJSONArray("nodes") ?: JSONArray()
        val raw = (0 until nodes.length()).map { nodes.getJSONObject(it) }.associateBy { it.getString("id") }
        return KeepResult(KeepClient.parseNotes(nodes), nodes.length(), 1, nodes.length(), raw = raw,
            labels = KeepClient.parseLabels(info.optJSONArray("labels") ?: JSONArray()), userInfo = info)
    }

    @Test fun labelCreationPreservesExistingLabelsAndUsesCapturedUserInfoStructure() {
        val current = result(4)
        val before = current.userInfo.toString()
        val change = KeepClient.labelChange(current, null, "New label", false, now)
        val labels = change.getJSONObject("userInfo").getJSONArray("labels")
        assertEquals(2, labels.length())
        assertTrue(labels.getJSONObject(0).similar(current.userInfo.getJSONArray("labels").getJSONObject(0)))
        assertEquals("New label", labels.getJSONObject(1).getString("name"))
        assertTrue(labels.getJSONObject(1).getString("mainId").startsWith("tag."))
        assertEquals(0, change.getJSONArray("nodes").length())
        assertEquals(before, current.userInfo.toString())
    }

    @Test fun labelRenameKeepsIdentityAndDoesNotTouchNoteContents() {
        val current = result(6)
        val target = current.labels.first()
        val change = KeepClient.labelChange(current, target.id, "Renamed", false, now)
        val labels = change.getJSONObject("userInfo").getJSONArray("labels")
        val changed = (0 until labels.length()).map { labels.getJSONObject(it) }.single { it.getString("mainId") == target.id }
        assertEquals("Renamed", changed.getString("name"))
        assertEquals(2, labels.length())
        assertEquals(0, change.getJSONArray("nodes").length())
    }

    @Test fun labelDeletionMatchesCapturedTombstonesAndRemovesReferencesInSameRequest() {
        val current = result(6)
        val captured = item(9, "request")
        val targetId = captured.getJSONObject("userInfo").getJSONArray("labels").getJSONObject(0).getString("mainId")
        val root = JSONObject(captured.getJSONArray("nodes").getJSONObject(0).toString())
        root.getJSONArray("labelIds").getJSONObject(0).put("deleted", "1970-01-01T00:00:00.000Z")
        val model = KeepClient.parseNotes(JSONArray().put(root)).single()
        val withNote = current.copy(notes = listOf(model), raw = mapOf(model.id to root))
        val changed = KeepClient.labelChange(withNote, targetId, "", true, now)
        val labels = changed.getJSONObject("userInfo").getJSONArray("labels")
        val deleted = (0 until labels.length()).map { labels.getJSONObject(it) }.single { it.getString("mainId") == targetId }
        assertEquals(now, deleted.getJSONObject("timestamps").getString("deleted"))
        assertEquals(current.labels.size - 1, KeepClient.parseLabels(labels).size)
        val note = changed.getJSONArray("nodes").getJSONObject(0)
        assertEquals(now, note.getJSONArray("labelIds").getJSONObject(0).getString("deleted"))
        assertTrue(KeepClient.parseNotes(JSONArray().put(note)).single().labelIds.isEmpty())
        assertEquals(model.title, note.getString("title"))
        assertEquals(model.title, root.getString("title"))
        assertFalse(note.has("clientChanges"))
    }

    @Test fun capturedDeletedTaskReferenceIsNotAnActiveReminder() {
        for (entry in listOf(53, 62)) {
            val loaded = result(entry)
            assertFalse(loaded.notes.single().hasReminder)
            assertTrue(loaded.notes.single().taskIds.isEmpty())
        }
        val root = item(53, "response").getJSONArray("nodes").getJSONObject(0)
        val id = root.getJSONArray("tasks").getJSONObject(0).getString("taskId")
        val linked = KeepClient.taskReferenceChange(root, id, false, now)
        assertEquals(setOf(id), KeepClient.activeTaskIds(linked))
        assertFalse(linked.has("xplatModel"))
        assertTrue(KeepClient.activeTaskIds(root).isEmpty())
    }

    @Test fun capturedTrashAndRestoreUseNumericStateAndEpochTimestamp() {
        val trashed = result(65)
        val note = trashed.notes.single()
        assertTrue(note.trashed)
        val changed = KeepClient.buildChanges(trashed.raw, trashed.raw, note, note.title, note.text, note.items, now, trashed = false)
        val restored = changed.getJSONObject(0)
        assertEquals(-1, restored.getInt("trashState"))
        assertEquals("1970-01-01T00:00:00.000Z", restored.getJSONObject("timestamps").getString("trashed"))
        assertFalse(KeepClient.parseNotes(JSONArray().put(restored)).single().trashed)
        restored.put("trashState", 1)
        assertTrue(KeepClient.parseNotes(JSONArray().put(restored)).single().trashed)
    }

    @Test fun settingsUseCapturedTypesAndPreserveUnrelatedServerSettings() {
        val current = result(4)
        assertEquals(mapOf("addToEnd" to true, "moveChecked" to true, "sharing" to false, "linkPreviews" to false), KeepClient.readSettings(current.userInfo))
        for ((key, value) in KeepClient.readSettings(current.userInfo)) {
            val changed = KeepClient.settingChange(current.userInfo, key, !value, now)
            assertEquals(!value, KeepClient.readSettings(changed)[key])
            KeepClient.readSettings(current.userInfo).filterKeys { it != key }.forEach { (other, old) -> assertEquals(old, KeepClient.readSettings(changed)[other]) }
            assertFalse(changed.has("labels"))
            assertEquals(now, changed.getJSONObject("timestamps").getString("updated"))
        }
    }
}
