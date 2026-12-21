package tech.stpnk.notely

import org.json.JSONArray
import org.json.JSONObject
import org.junit.Assert.*
import org.junit.Test

class KeepMetadataTest {
    @Test fun labelsRespectTombstonesAndPreserveUnknownMetadataDuringAssignment() {
        val root = JSONObject("""{"id":"n","type":"NOTE","title":"Note","labelIds":[{"labelId":"old","deleted":"1970-01-01T00:00:00Z","revision":"keep"}],"background":{"name":"keep"}}""")
        val raw = mapOf("n" to root)
        val note = KeepClient.parseNotes(JSONArray().put(root)).single()
        assertEquals(setOf("old"), note.labelIds)
        val changes = KeepClient.buildChanges(raw, raw, note, "Note", "", emptyList(), "2026-12-14T00:00:00Z", labelIds = setOf("new"))
        val changed = changes.getJSONObject(0)
        assertEquals("keep", changed.getJSONObject("background").getString("name"))
        val labels = changed.getJSONArray("labelIds")
        assertEquals(2, labels.length())
        assertEquals(setOf("new"), KeepClient.parseNotes(JSONArray().put(changed)).single().labelIds)
        assertEquals(setOf("old"), KeepClient.parseNotes(JSONArray().put(root)).single().labelIds)
    }

    @Test fun readsLabelsRemindersAndCollaboratorsWithoutLocalNoteStorage() {
        val labels = JSONArray("""[{"mainId":"live","name":"Work","timestamps":{"deleted":"1970-01-01T00:00:00.000Z"}},{"mainId":"gone","name":"Deleted","timestamps":{"deleted":"2026-01-01T00:00:00Z"}}]""")
        assertEquals(listOf(KeepLabel("live", "Work")), KeepClient.parseLabels(labels))
        val note = KeepClient.parseNotes(JSONArray("""[{"id":"n","type":"NOTE","tasks":[{"taskId":"r"}],"roleInfo":[{"email":"owner@example.com","role":"O"}],"shareRequests":[{"email":"pending@example.com","type":"WR"},{"email":"removed@example.com","type":"RM"}]}]""")).single()
        assertTrue(note.hasReminder)
        assertEquals(setOf("owner@example.com", "pending@example.com"), note.collaborators)
    }

    @Test fun newListAndTextNotesHaveIndependentNodesAndRoundTripWithoutCredentials() {
        val note = KeepNote("", "", false, id = "new", type = "LIST")
        val edit = KeepEdit("Title", "", listOf(KeepItem("Parent", false, 0, "p"), KeepItem("Child", true, 1, "c", "p")), true, false, setOf("work"))
        val changes = KeepClient.newNoteChanges(note, edit, false, "2026-12-14T00:00:00Z", 100)
        val root = changes.getJSONObject(0)
        assertEquals(1000100L, root.getLong("sortValue"))
        assertEquals("DEFAULT", root.getJSONObject("nodeSettings").getString("checkedListItemsPolicy"))
        assertEquals(3, changes.length())
        val loaded = KeepClient.parseNotes(changes).single()
        assertTrue(KeepClient.matchesEdit(KeepResult(listOf(loaded), 3, 1, 1), note.id, edit))
        assertFalse(root.has("serverId"))
        assertFalse(root.has("baseVersion"))
        val textEdit = edit.copy(text = "Line one\nLine two", items = emptyList())
        val text = KeepClient.parseNotes(KeepClient.newNoteChanges(note.copy(type = "NOTE"), textEdit, true, "2026", 0)).single()
        assertEquals(textEdit.text, text.text)
        assertTrue(text.items.isEmpty())
    }
}
