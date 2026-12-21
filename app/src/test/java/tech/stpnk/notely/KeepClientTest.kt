package tech.stpnk.notely

import org.json.JSONArray
import org.junit.Assert.assertEquals
import org.junit.Test

class KeepClientTest {
    @Test fun textNoteChangesOnlyExistingTextNodeAndTitle() {
        val note = org.json.JSONObject("""{"id":"n","type":"NOTE","parentId":"root","title":"Old","timestamps":{}}""")
        val body = org.json.JSONObject("""{"id":"body","type":"LIST_ITEM","parentId":"n","text":"Before","timestamps":{}}""")
        val source = mapOf("n" to note, "body" to body)
        val model = KeepNote("Old", "Before", false, id = "n", type = "NOTE")
        val changes = KeepClient.buildChanges(source, source, model, "New", "After", emptyList(), "2026")
        assertEquals(2, changes.length())
        assertEquals("Before", body.getString("text"))
        assertEquals("After", (0 until changes.length()).map { changes.getJSONObject(it) }.first { it.getString("id") == "body" }.getString("text"))
        assertEquals(0, KeepClient.buildChanges(source, source, model, "Old", "Before", emptyList(), "2026").length())
    }
    @Test fun editPreservesListMetadataAndRejectsConcurrentChanges() {
        val note = org.json.JSONObject("""{"id":"n","type":"LIST","parentId":"root","title":"Old","baseVersion":"a","color":"BLUE","timestamps":{"updated":"2024"}}""")
        val item = org.json.JSONObject("""{"id":"i","type":"LIST_ITEM","parentId":"n","superListItemId":"parent","text":"Old item","checked":false,"baseVersion":"b","timestamps":{"updated":"2024"}}""")
        val parent = org.json.JSONObject("""{"id":"parent","type":"LIST_ITEM","parentId":"n","text":"Parent","sortValue":30}""")
        val source = mapOf("n" to note, "i" to item, "parent" to parent)
        val model = KeepNote("Old", "", false, items = listOf(KeepItem("Parent", false, 0, "parent"), KeepItem("Old item", false, 1, "i", "parent")), id = "n", type = "LIST")
        val edits = listOf(model.items[0], KeepItem("New item", true, 1, "i", "parent"))
        val changes = KeepClient.buildChanges(source, source, model, "New", "", edits, "2026")
        assertEquals(2, changes.length())
        val root = (0 until changes.length()).map { changes.getJSONObject(it) }.first { it.getString("id") == "n" }
        val child = (0 until changes.length()).map { changes.getJSONObject(it) }.first { it.getString("id") == "i" }
        assertEquals("BLUE", root.getString("color"))
        assertEquals("parent", child.getString("superListItemId"))
        assertEquals("New item", child.getString("text"))
        assertEquals(true, child.getBoolean("checked"))
        val updated = org.json.JSONObject(item.toString()).put("baseVersion", "changed")
        try {
            KeepClient.buildChanges(source, source + ("i" to updated), model, "New", "", edits, "2026")
            org.junit.Assert.fail("A concurrent edit must not be overwritten")
        } catch (_: KeepFailure) { }
    }
    @Test fun listItemsFollowParentsAndPreserveIndentation() {
        val nodes = JSONArray("""[
            {"id":"n","type":"LIST","title":"List"},
            {"id":"sub","type":"LIST_ITEM","parentId":"n","superListItemId":"p","text":"Child","sortValue":30},
            {"id":"other","type":"LIST_ITEM","parentId":"n","text":"Other","sortValue":10},
            {"id":"p","type":"LIST_ITEM","parentId":"n","text":"Parent","sortValue":20},
            {"id":"checked","type":"LIST_ITEM","parentId":"n","superListItemId":"p","text":"Done","checked":true,"sortValue":15}
        ]""")
        val list = KeepClient.parseNotes(nodes).single().items
        assertEquals(listOf("Parent", "Child", "Done", "Other"), list.map { it.text })
        assertEquals(listOf(0, 1, 1, 0), list.map { it.depth })
        assertEquals(true, list[2].checked)
        assertEquals("p", list[1].parentItemId)
    }

    @Test fun splitAndReorderProduceIndependentNodesAndRoundTripHierarchy() {
        val source = JSONArray("""[
            {"id":"n","type":"LIST","parentId":"root","title":"List","serverId":"server","timestamps":{}},
            {"id":"p","type":"LIST_ITEM","parentId":"n","text":"Parent","sortValue":30,"timestamps":{}},
            {"id":"c","type":"LIST_ITEM","parentId":"n","superListItemId":"p","text":"Child","sortValue":20,"timestamps":{}},
            {"id":"other","type":"LIST_ITEM","parentId":"n","text":"Other","sortValue":10,"timestamps":{}}
        ]""")
        val raw = (0 until source.length()).map { source.getJSONObject(it) }.associateBy { it.getString("id") }
        val note = KeepClient.parseNotes(source).single()
        val draft = KeepListDraft(note.items)
        val added = draft.split("c", "Before\nAfter").single()
        draft.move("p", "other", true)
        val changes = KeepClient.buildChanges(raw, raw, note, note.title, "", draft.forSave(), "2026")
        val created = (0 until changes.length()).map { changes.getJSONObject(it) }.single { it.getString("id") == added.id }
        assertEquals("LIST_ITEM", created.getString("type"))
        assertEquals("n", created.getString("parentId"))
        assertEquals("server", created.getString("parentServerId"))
        assertEquals("p", created.getString("superListItemId"))
        assertEquals("After", created.getString("text"))
        org.junit.Assert.assertFalse(created.has("serverId"))
        org.junit.Assert.assertFalse(created.has("baseVersion"))
        val merged = raw.toMutableMap()
        KeepClient.mergeNodes(merged, changes)
        assertEquals(draft.forSave(), KeepClient.parseNotes(JSONArray(merged.values.toList())).single().items)
        assertEquals("Child", raw.getValue("c").getString("text"))
        assertEquals(0, KeepClient.buildChanges(raw, raw, note, note.title, "", note.items, "2026").length())
    }

    @Test fun changingOnlyIndentWritesTheParentAndRoundTripsBackToTopLevel() {
        val source = JSONArray("""[
            {"id":"n","type":"LIST","parentId":"root","title":"List","timestamps":{}},
            {"id":"p","type":"LIST_ITEM","parentId":"n","text":"Parent","sortValue":30,"timestamps":{}},
            {"id":"c","type":"LIST_ITEM","parentId":"n","superListItemId":"p","text":"Child","sortValue":20,"timestamps":{}},
            {"id":"other","type":"LIST_ITEM","parentId":"n","text":"Other","sortValue":10,"timestamps":{}}
        ]""")
        val raw = (0 until source.length()).map { source.getJSONObject(it) }.associateBy { it.getString("id") }.toMutableMap()
        for (depth in listOf(1, 0)) {
            val note = KeepClient.parseNotes(JSONArray(raw.values.toList())).single()
            val draft = KeepListDraft(note.items)
            org.junit.Assert.assertTrue(draft.move("other", "other", false, depth))
            val changes = KeepClient.buildChanges(raw, raw, note, note.title, "", draft.forSave(), "2026")
            val changedItem = (0 until changes.length()).map { changes.getJSONObject(it) }.single { it.getString("id") == "other" }
            assertEquals(if (depth == 1) "p" else "", changedItem.getString("superListItemId"))
            assertEquals("n", changedItem.getString("parentId"))
            KeepClient.mergeNodes(raw, changes)
            assertEquals(draft.forSave(), KeepClient.parseNotes(JSONArray(raw.values.toList())).single().items)
        }
    }

    @Test fun rejectsMultilineItemAndRemoteReorderInsteadOfSilentlyOverwriting() {
        val raw = mapOf(
            "n" to org.json.JSONObject("""{"id":"n","type":"LIST","title":"List"}"""),
            "a" to org.json.JSONObject("""{"id":"a","type":"LIST_ITEM","parentId":"n","text":"A","sortValue":20}"""),
            "b" to org.json.JSONObject("""{"id":"b","type":"LIST_ITEM","parentId":"n","text":"B","sortValue":10}""")
        )
        val note = KeepClient.parseNotes(JSONArray(raw.values.toList())).single()
        try {
            KeepClient.buildChanges(raw, raw, note, "List", "", listOf(note.items[0].copy(text = "A\nB"), note.items[1]), "2026")
            org.junit.Assert.fail("A newline must never be sent as list item text")
        } catch (_: KeepFailure) { }
        val remote = raw + ("b" to org.json.JSONObject(raw.getValue("b").toString()).put("sortValue", 30))
        try {
            KeepClient.buildChanges(raw, remote, note, "List", "", note.items.reversed(), "2026")
            org.junit.Assert.fail("A remote reorder must not be overwritten")
        } catch (_: KeepFailure) { }
    }
    @Test fun combinesPagesAndRemovesDeletedNodes() {
        val merged = linkedMapOf<String, org.json.JSONObject>()
        KeepClient.mergeNodes(merged, JSONArray("""[{"id":"n1","type":"NOTE","title":"Test","parentId":"root"}]"""))
        KeepClient.mergeNodes(merged, JSONArray("""[{"id":"i1","type":"LIST_ITEM","parentId":"n1","text":"Body"}]"""))
        assertEquals("Body", KeepClient.parseNotes(JSONArray(merged.values.toList())).single().text)
        KeepClient.mergeNodes(merged, JSONArray("""[{"id":"n1"}]"""))
        assertEquals(0, KeepClient.parseNotes(JSONArray(merged.values.toList())).size)
    }

    @Test fun treatsNullTimestampsAsUnset() {
        val nodes = JSONArray("""[{"id":"n1","type":"NOTE","title":"Visible","timestamps":{"deleted":null,"trashed":null}}]""")
        assertEquals(1, KeepClient.parseNotes(nodes).size)
    }
    @Test fun epochTimestampsMeanActiveRatherThanDeleted() {
        val nodes = JSONArray("""[
            {"id":"n1","type":"NOTE","title":"Active","timestamps":{"deleted":"1970-01-01T00:00:00.000Z","trashed":"1970-01-01T00:00:00.000000Z"}},
            {"id":"i1","type":"LIST_ITEM","parentId":"n1","text":"Body","timestamps":{"deleted":"1970-01-01T00:00:00.000Z"}},
            {"id":"n2","type":"NOTE","title":"Deleted","timestamps":{"deleted":"2020-01-01T00:00:00.000Z"}},
            {"id":"n3","type":"NOTE","title":"Trash","timestamps":{"trashed":"2020-01-01T00:00:00.000Z"}}
        ]""")
        val notes = KeepClient.parseNotes(nodes)
        assertEquals(2, notes.size)
        assertEquals("Body", notes.first { it.title == "Active" }.text)
        assertEquals(false, notes.first { it.title == "Active" }.trashed)
        assertEquals(true, notes.first { it.title == "Trash" }.trashed)
    }
    @Test fun readsNoteChildrenAndExcludesDeletedAndArchived() {
        val nodes = JSONArray("""
            [
              {"id":"n1","type":"NOTE","title":"Заголовок"},
              {"id":"i1","type":"LIST_ITEM","parentId":"n1","text":"Текст"},
              {"id":"n2","type":"LIST","title":"Список","isPinned":true},
              {"id":"i2","type":"LIST_ITEM","parentId":"n2","text":"Купить","checked":true},
              {"id":"i3","type":"LIST_ITEM","parentId":"n2","text":"Удалено","timestamps":{"deleted":"2020-01-01"}},
              {"id":"n3","type":"NOTE","isArchived":true},
              {"id":"n4","type":"NOTE","timestamps":{"trashed":"2020-01-01"}}
            ]
        """.trimIndent())
        val notes = KeepClient.parseNotes(nodes).filter { !it.archived && !it.trashed }
        assertEquals(2, notes.size)
        assertEquals("Список", notes[0].title)
        assertEquals("☑ Купить", notes[0].text)
        assertEquals("Текст", notes[1].text)
    }
}
