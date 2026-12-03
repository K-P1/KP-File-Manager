// Path: mobile/app/src/test/java/com/kp/filemanager/domain/SmartRenamePreviewExportTest.kt
// Purpose: Verify the diagnostic export captures all rows, retained filler, and review changes.
// Last changed: 2026-12-03, verify removed codec flags and manually retained filler in exports.
package com.kp.filemanager.domain

import com.kp.filemanager.ui.FileManagerUiState
import com.kp.filemanager.ui.OrganizerWorkflowState
import com.kp.filemanager.ui.canExportSmartRenamePreview
import java.io.StringWriter
import kotlinx.coroutines.runBlocking
import org.junit.Assert.*
import org.junit.Test

class SmartRenamePreviewExportTest {
    private fun file(name: String) = ScannedFile.from(
        sourceUri = "private-source/$name", parentUri = "private-source", parentPath = "", fileName = name, depth = 0, size = 1,
    )

    @Test
    fun `all names and removed flags are exported without altering the plan`() = runBlocking {
        val names = listOf("Abracadabra(MP3_160K).mp3", "Abule Sowo(MP3_160K).mp3", "Été [Official Audio].MP3", "Stable.flac")
        val plan = SmartRenamePlanner().plan(names.map(::file), "private-source", "private-source", names.toSet(), "*")
        val report = StringWriter().also { SmartRenamePreviewExport(plan, "*", false).writeTo(it) }.toString()
        assertTrue(report.contains("Matching files\t4\n"))
        assertTrue(report.contains("mp3 160k\t2/4\n"))
        assertTrue(report.contains("Abracadabra(MP3_160K).mp3\tAbracadabra.mp3\tRENAME\tREADY\t160k; mp3; mp3 160k\t\t160k; mp3; mp3 160k\n"))
        assertTrue(report.contains("Été [Official Audio].MP3\tÉté.MP3"))
        assertTrue(report.contains("Stable.flac\tStable.flac\tSKIP\tUNCHANGED"))
        assertFalse(report.contains("private-source"))
        assertEquals(names.toSet(), plan.operations.map { it.originalName }.toSet())
    }

    @Test
    fun `manual edits and skipped rows are exported and control characters escaped`() = runBlocking {
        val names = listOf("One(MP3_160K).mp3", "Two(MP3_160K).mp3", "Line\tBreak\nName.flac")
        val plan = SmartRenamePlanner().plan(names.map(::file), "source", "destination", emptySet(), "*")
        val edited = plan.copy(operations = plan.operations.map { operation ->
            when (operation.originalName) {
                names[0] -> operation.copy(newName = "One(MP3 160K).mp3", destinationPath = "One(MP3 160K).mp3")
                names[1] -> operation.copy(operationType = OperationType.SKIP, status = OperationStatus.SKIPPED)
                else -> operation
            }
        })
        val report = StringWriter().also { SmartRenamePreviewExport(edited, "*", true).writeTo(it) }.toString()
        assertTrue(report.contains("Manual review changes\ttrue"))
        assertTrue(report.contains("One(MP3_160K).mp3\tOne(MP3 160K).mp3\tMOVE_AND_RENAME\tREADY\t160k; mp3; mp3 160k\t160k; mp3; mp3 160k\t\n"))
        assertTrue(report.contains("Two(MP3_160K).mp3\tTwo.mp3\tSKIP\tSKIPPED"))
        assertTrue(report.contains("Line\\tBreak\\nName.flac"))
    }

    @Test
    fun `export is available only for completed smart review including empty and conflict plans`() {
        val plan = OperationPlan(destinationTreeUri = "destination", operations = emptyList(), smartRename = true)
        val state = FileManagerUiState(mode = OperationMode.SMART_RENAME, activePlan = plan, workflowState = OrganizerWorkflowState.REVIEWING)
        assertTrue(state.canExportSmartRenamePreview)
        assertTrue(state.copy(workflowState = OrganizerWorkflowState.RESOLVING_CONFLICTS).canExportSmartRenamePreview)
        assertFalse(state.copy(isWorking = true).canExportSmartRenamePreview)
        assertFalse(state.copy(activePlan = null).canExportSmartRenamePreview)
        assertFalse(state.copy(mode = OperationMode.BATCH_RENAME).canExportSmartRenamePreview)
        assertFalse(state.copy(workflowState = OrganizerWorkflowState.APPLY_COMPLETE).canExportSmartRenamePreview)
        assertFalse(state.copy(activePlan = plan.copy(smartRename = false)).canExportSmartRenamePreview)
    }
}
