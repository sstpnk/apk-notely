package tech.stpnk.notely

import java.io.IOException
import org.junit.Assert.*
import org.junit.Test

class KeepSaveTest {
    private val before = KeepNote("Before", "Old text", false, id = "n", type = "NOTE")
    private val edit = KeepEdit("After", "New text", emptyList(), false, false)
    private val saved = before.copy(title = edit.title, text = edit.text)
    private fun result(note: KeepNote) = KeepResult(listOf(note), 1, 1, 1)

    @Test fun absentOrIncompleteWriteAcknowledgementIsResolvedByActualServerContent() {
        var writes = 0
        val loaded = KeepClient.writeAndVerify(before, edit, { writes++ }, { result(saved) })
        assertEquals(saved, loaded.notes.single())
        assertEquals(1, writes)
    }

    @Test fun lostWriteResponseDoesNotCauseASecondWriteWhenServerAlreadySaved() {
        var writes = 0
        val loaded = KeepClient.writeAndVerify(before, edit, { writes++; throw IOException("Timeout") }, { result(saved) })
        assertEquals(saved, loaded.notes.single())
        assertEquals(1, writes)
    }

    @Test fun malformedWriteResponseStillChecksActualSavedContent() {
        val loaded = KeepClient.writeAndVerify(before, edit, { throw org.json.JSONException("Malformed response") }, { result(saved) })
        assertEquals(saved, loaded.notes.single())
    }

    @Test fun unchangedServerContentIsReportedAsNotSavedAndAllowsManualRetry() {
        var writes = 0
        try {
            KeepClient.writeAndVerify(before, edit, { writes++ }, { result(before) })
            fail("Missing changes must not be reported as saved")
        } catch (issue: KeepSaveIssue) { assertFalse(issue.verificationOnly) }
        assertEquals(1, writes)
    }

    @Test fun partialWriteAndUnavailableServerRequireVerificationInsteadOfAutomaticReplay() {
        for (read in listOf<() -> KeepResult>({ result(before.copy(title = edit.title)) }, { throw IOException("Offline") })) {
            var writes = 0
            try {
                KeepClient.writeAndVerify(before, edit, { writes++ }, read)
                fail("Unverified save must remain pending")
            } catch (issue: KeepSaveIssue) { assertTrue(issue.verificationOnly) }
            assertEquals(1, writes)
        }
    }

    @Test fun eventualSyncIsVerifiedAndCheckOnlyNeverWrites() {
        var reads = 0
        val loaded = KeepClient.verifySaved(before, edit, { reads++; result(if (reads < 3) before else saved) })
        assertEquals(3, reads)
        assertEquals(saved, loaded.notes.single())
    }

    @Test fun confirmationIncludesLabelsAndPendingCollaboratorRequests() {
        val withMetadata = edit.copy(labelIds = setOf("tag"), invitees = setOf("reader@example.com"))
        assertFalse(KeepClient.matchesEdit(result(saved), "n", withMetadata))
        assertTrue(KeepClient.matchesEdit(result(saved.copy(labelIds = setOf("tag"), collaborators = setOf("reader@example.com"))), "n", withMetadata))
    }
}
