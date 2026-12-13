package tech.stpnk.notely

import org.json.JSONArray
import org.junit.Assert.assertEquals
import org.junit.Test

class KeepClientTest {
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
