package tech.stpnk.notely

import org.junit.Assert.*
import org.junit.Test

class KeepListDraftTest {
    private val tree = listOf(
        KeepItem("Parent", false, 0, "p"),
        KeepItem("Child", false, 1, "c", "p"),
        KeepItem("Checked child", true, 1, "done", "p"),
        KeepItem("Other", false, 0, "other")
    )

    @Test fun enterSplitsAtCaretIntoSeparateSiblingWithStableIds() {
        val draft = KeepListDraft(tree)
        val added = draft.split("c", "Before\nAfter")
        assertEquals(1, added.size)
        val item = added.single()
        assertEquals("After", item.text)
        assertEquals(1, item.depth)
        assertEquals("p", item.parentItemId)
        assertFalse(item.id.isBlank())
        assertEquals(listOf("p", "c", item.id, "done", "other"), draft.items.map { it.id })
        assertEquals("Before", draft.items[1].text)
        assertEquals(item.id, draft.forSave()[2].id)
    }

    @Test fun pastedLinesBecomeDistinctItemsAndUnusedPlaceholderIsOmitted() {
        val draft = KeepListDraft(tree)
        draft.split("other", "First\r\nSecond\rThird\n")
        assertEquals(listOf("First", "Second", "Third", ""), draft.items.drop(3).map { it.text })
        assertEquals(6, draft.forSave().size)
        assertTrue(draft.forSave().none { '\n' in it.text || '\r' in it.text })
        assertTrue(draft.forSave().all { it.id.isNotBlank() })
    }

    @Test fun draggingParentMovesEntireBranchIncludingCompletedChildren() {
        val draft = KeepListDraft(tree)
        assertTrue(draft.move("p", "other", true))
        assertEquals(listOf("other", "p", "c", "done"), draft.items.map { it.id })
        assertEquals(tree.take(3), draft.items.drop(1))
        assertFalse(draft.move("p", "c", false))
    }

    @Test fun draggingChildBetweenBranchesChangesItsParentAndDepth() {
        val draft = KeepListDraft(tree)
        assertTrue(draft.move("c", "other", true))
        assertEquals(listOf("p", "done", "other", "c"), draft.items.map { it.id })
        assertEquals("", draft.items.last().parentItemId)
        assertEquals(0, draft.items.last().depth)
        assertTrue(draft.move("c", "done", false))
        assertEquals(1, draft.items[1].depth)
        assertEquals("p", draft.items[1].parentItemId)
    }

    @Test fun movingBranchUnderAnotherChildDoesNotCreateUnsupportedNesting() {
        val draft = KeepListDraft(tree + listOf(KeepItem("Second child", false, 1, "second", "other")))
        val before = draft.items.toList()
        assertFalse(draft.move("p", "second", true))
        assertEquals(before, draft.items)
    }

    @Test fun horizontalDragCanIndentAndOutdentWithoutChangingTargetRow() {
        val draft = KeepListDraft(tree)
        assertTrue(draft.move("other", "other", false, 1))
        assertEquals("p", draft.items.last().parentItemId)
        assertEquals(1, draft.items.last().depth)
        assertTrue(draft.move("c", "c", false, 0))
        assertEquals(listOf("p", "done", "other", "c"), draft.items.map { it.id })
        assertEquals(0, draft.items.last().depth)
        assertEquals("", draft.items.last().parentItemId)
    }

    @Test fun previewDoesNotChangeTheDraftAndDropUsesTheSameHierarchy() {
        val draft = KeepListDraft(tree)
        val preview = draft.previewMove("other", "other", false, 1)!!
        assertEquals(tree, draft.items)
        assertEquals("p", preview.last().parentItemId)
        assertEquals(1, preview.last().depth)
        assertTrue(draft.move("other", "other", false, 1))
        assertEquals(preview, draft.items)
        assertNull(draft.previewMove("p", "p", false, 1))
        assertFalse(draft.move("p", "p", false, 1))
        assertEquals(preview, draft.items)
    }

    @Test fun liftingMiddleChildKeepsTheRemainingSiblingsWithTheirParent() {
        val draft = KeepListDraft(tree)
        assertTrue(draft.move("c", "c", false, 0))
        assertEquals(listOf("p", "done", "c", "other"), draft.items.map { it.id })
        assertEquals("p", draft.items[1].parentItemId)
        assertEquals("", draft.items[2].parentItemId)
        assertEquals(0, draft.items[2].depth)
        assertTrue(draft.move("c", "c", false, 1))
        assertEquals("p", draft.items[2].parentItemId)
        assertEquals(1, draft.items[2].depth)
    }

    @Test fun firstItemCannotBecomeItsOwnParentOrKeepAnUnsupportedIndent() {
        val draft = KeepListDraft(listOf(KeepItem("First", false, 0, "first"), KeepItem("Next", false, 0, "next")))
        assertFalse(draft.move("first", "first", false, 1))
        assertEquals(0, draft.items.first().depth)
        assertEquals("", draft.items.first().parentItemId)
    }

    @Test fun completedChildrenGetReadonlyAncestorContextWithoutDuplicatingRealItems() {
        val draft = KeepListDraft(tree)
        val display = draft.completedRows()
        assertEquals(listOf("p", "done"), display.map { it.first.id })
        assertEquals(listOf(true, false), display.map { it.second })
        assertEquals(tree, draft.forSave())
        draft.update("p", checked = true)
        assertEquals(listOf("p", "done"), draft.completedRows().map { it.first.id })
        assertTrue(draft.completedRows().none { it.second })
    }

    @Test fun topPlacementAddsBeforeExistingBranches() {
        val draft = KeepListDraft(tree)
        val added = draft.add(false)
        assertEquals(added.id, draft.items.first().id)
        assertEquals(tree, draft.forSave())
    }

    @Test fun checkingParentIncludesChildrenAndUncheckingChildUnchecksAncestor() {
        val draft = KeepListDraft(tree)
        draft.setChecked("p", true)
        assertTrue(draft.items.take(3).all { it.checked })
        assertFalse(draft.items.last().checked)
        draft.setChecked("c", false)
        assertFalse(draft.items[0].checked)
        assertFalse(draft.items[1].checked)
        assertTrue(draft.items[2].checked)
    }
}
