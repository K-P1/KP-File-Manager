// Path: mobile/app/src/test/java/com/kp/filemanager/data/OperationExecutorTest.kt
// Purpose: Verifies approved execution, failure isolation, persistent journal recreation and retryable undo.
// Last changed: 2026-12-03, integrate Smart Rename analysis, review or undo.
package com.kp.filemanager.data

import com.kp.filemanager.domain.DocumentEntry
import com.kp.filemanager.domain.IndexedDirectory
import com.kp.filemanager.domain.MediaFileType
import com.kp.filemanager.domain.MediaIndex
import com.kp.filemanager.domain.OperationPlan
import com.kp.filemanager.domain.OperationStatus
import com.kp.filemanager.domain.OperationType
import com.kp.filemanager.domain.PlannedFileOperation
import java.io.IOException
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class OperationExecutorTest {
    @Test
    fun `smart rename journal survives executor recreation and clears after undo`() {
        val store = object : SmartRenameJournalStore {
            var saved: UndoJournal? = null
            override fun load() = saved
            override fun save(journal: UndoJournal?) { saved = journal }
        }
        val gateway = FakeMutationGateway(existingSources = mutableSetOf("source-a", "source-b"))
        val executor = OperationExecutor(gateway, smartHistory = store)
        val result = executor.execute(plan(operation("source-a", "A.mkv"), operation("source-b", "B.mkv")).copy(smartRename = true))
        assertEquals(2, result.completedCount)
        assertEquals(2, store.saved?.mutations?.size)
        val reopened = OperationExecutor(gateway, smartHistory = store)
        assertTrue(reopened.canUndo())
        assertEquals(2, reopened.undoLast().completedCount)
        assertFalse(reopened.canUndo())
        assertEquals(null, store.saved)
    }

    @Test
    fun `executor applies the approved plan without reparsing and isolates failures`() {
        val gateway = FakeMutationGateway(existingSources = mutableSetOf("source-a", "source-b"))
        gateway.failOnApply += "source-b"
        val plan = plan(operation("source-a", "A.mkv"), operation("source-b", "B.mkv"))

        val result = OperationExecutor(gateway).execute(plan)

        assertEquals(listOf("source-a"), gateway.appliedSources)
        assertEquals(1, result.completedCount)
        assertEquals(1, result.failedOperations.size)
        assertEquals(
            listOf(OperationStatus.COMPLETED, OperationStatus.FAILED),
            result.plan.operations.map(PlannedFileOperation::status),
        )
    }

    @Test
    fun `executor blocks a destination that appeared after preview`() {
        val gateway = FakeMutationGateway(existingSources = mutableSetOf("source-a"))
        gateway.destinations += "Movies/A/A.mkv"
        val operation = operation("source-a", "A.mkv")

        val result = OperationExecutor(gateway).execute(plan(operation))

        assertTrue(result.completedOperations.isEmpty())
        assertEquals("The destination now exists.", result.failedOperations.single().reason)
        assertTrue(gateway.appliedSources.isEmpty())
    }

    @Test
    fun `undo restores successful operations in reverse order and removes only empty created folders`() {
        val gateway = FakeMutationGateway(existingSources = mutableSetOf("source-a", "source-b"))
        val executor = OperationExecutor(gateway)
        executor.execute(plan(operation("source-a", "A.mkv"), operation("source-b", "B.mkv")))

        val result = executor.undoLast()

        assertEquals(listOf("source-b", "source-a"), gateway.undoneSources)
        assertEquals(2, result.completedCount)
        assertFalse(executor.canUndo())
        assertTrue(gateway.cleanedDirectories.isNotEmpty())
    }

    @Test
    fun `undo restores every file before removing created destination folders`() {
        val gateway = FakeMutationGateway(existingSources = mutableSetOf("source-a", "source-b"))
        val executor = OperationExecutor(gateway)
        executor.execute(
            plan(
                operation("source-a", "A.mkv"),
                operation("source-b", "B.mkv").copy(destinationPath = "Movies/B/B.mkv"),
            ),
        )

        executor.undoLast()

        assertEquals(
            listOf("undo:source-b", "undo:source-a"),
            gateway.events.take(2),
        )
    }

    @Test
    fun `created folder cleanup can be retried without restoring a file twice`() {
        val gateway = FakeMutationGateway(existingSources = mutableSetOf("source-a"))
        val executor = OperationExecutor(gateway)
        executor.execute(plan(operation("source-a", "A.mkv")))
        gateway.failOnCleanup += "created:Movies/A"

        val firstUndo = executor.undoLast()

        assertEquals(1, firstUndo.completedCount)
        assertEquals(1, firstUndo.cleanupFailures.size)
        assertTrue(executor.canUndo())
        gateway.failOnCleanup.clear()

        val cleanupRetry = executor.undoLast()

        assertEquals(0, cleanupRetry.completedCount)
        assertTrue(cleanupRetry.cleanupFailures.isEmpty())
        assertEquals(listOf("source-a"), gateway.undoneSources)
        assertFalse(executor.canUndo())
    }

    @Test
    fun `failed undo entries remain available for retry`() {
        val gateway = FakeMutationGateway(existingSources = mutableSetOf("source-a", "source-b"))
        val executor = OperationExecutor(gateway)
        executor.execute(plan(operation("source-a", "A.mkv"), operation("source-b", "B.mkv")))
        gateway.failOnUndo += "source-a"

        val firstUndo = executor.undoLast()

        assertEquals(1, firstUndo.failedOperations.size)
        assertTrue(executor.canUndo())
        gateway.failOnUndo.clear()
        val retry = executor.undoLast()
        assertEquals(1, retry.completedCount)
        assertFalse(executor.canUndo())
    }

    @Test
    fun `executor resolves a shared destination directory only once`() {
        val gateway = FakeMutationGateway(existingSources = mutableSetOf("source-a", "source-b"))
        val executor = OperationExecutor(gateway)

        executor.execute(plan(operation("source-a", "A.mkv"), operation("source-b", "B.mkv")))

        assertEquals(listOf("Movies/A"), gateway.preparedDirectoryPaths)
    }

    @Test
    fun `executor prepares the same relative directory separately for different output roots`() {
        val gateway = FakeMutationGateway(existingSources = mutableSetOf("source-a", "source-b"))
        val executor = OperationExecutor(gateway)

        executor.execute(
            plan(
                operation("source-a", "A.mkv").copy(destinationTreeUri = "movies-root"),
                operation("source-b", "B.mkv").copy(destinationTreeUri = "tv-root"),
            ),
        )

        assertEquals(
            listOf("movies-root:Movies/A", "tv-root:Movies/A"),
            gateway.preparedDirectoryRequests,
        )
    }

    @Test
    fun `executor cleans verified empty folders even when a relocation fails`() {
        val gateway = FakeMutationGateway(existingSources = mutableSetOf("source-a", "source-b"))
        gateway.failOnApply += "source-b"

        OperationExecutor(gateway).execute(
            plan(operation("source-a", "A.mkv"), operation("source-b", "B.mkv"))
                .copy(mediaIndex = indexWithOldEmptyDirectory()),
        )

        assertTrue("old-empty" in gateway.cleanedDirectories)
    }

    @Test
    fun `executor does not report completion when empty folder cleanup fails`() {
        val gateway = FakeMutationGateway(existingSources = mutableSetOf("source-a"))
        gateway.failOnCleanup += "old-empty"

        val result = OperationExecutor(gateway).execute(
            plan(operation("source-a", "A.mkv"))
                .copy(mediaIndex = indexWithOldEmptyDirectory()),
        )

        assertFalse(result.isComplete)
        assertEquals(1, result.cleanupFailures.size)
    }

    private fun operation(uri: String, newName: String) = PlannedFileOperation(
        sourceUri = uri,
        sourceParentUri = "root",
        sourcePath = "$uri.mkv",
        destinationTreeUri = "destination",
        destinationPath = "Movies/A/$newName",
        originalName = "$uri.mkv",
        newName = newName,
        mediaType = MediaFileType.VIDEO,
        operationType = OperationType.MOVE_AND_RENAME,
        reason = "test",
        status = OperationStatus.READY,
    )

    private fun plan(vararg operations: PlannedFileOperation) =
        OperationPlan("destination", operations.toList())

    private fun indexWithOldEmptyDirectory() = MediaIndex(
        root = DocumentEntry("root", "", "Downloads", true, 0),
        directories = listOf(IndexedDirectory("old-empty", "root", "Old", "Old", 1)),
        items = emptyList(),
    )

    private class FakeMutationGateway(
        private val existingSources: MutableSet<String>,
    ) : DocumentMutationGateway {
        val destinations = mutableSetOf<String>()
        val failOnApply = mutableSetOf<String>()
        val failOnUndo = mutableSetOf<String>()
        val failOnCleanup = mutableSetOf<String>()
        val appliedSources = mutableListOf<String>()
        val undoneSources = mutableListOf<String>()
        val cleanedDirectories = mutableListOf<String>()
        val preparedDirectoryPaths = mutableListOf<String>()
        val preparedDirectoryRequests = mutableListOf<String>()
        val events = mutableListOf<String>()

        override fun documentExists(uri: String) = uri in existingSources

        override fun documentExistsInParent(uri: String, parentUri: String) = uri in existingSources

        override fun destinationExists(treeUri: String, relativePath: String, excludingUri: String?) =
            relativePath in destinations

        override fun ensureDirectoryPath(treeUri: String, relativePath: String): PreparedDirectory {
            preparedDirectoryPaths += relativePath
            preparedDirectoryRequests += "$treeUri:$relativePath"
            return PreparedDirectory("prepared:$relativePath", listOf("created:$relativePath"))
        }

        override fun apply(operation: PlannedFileOperation, targetParentUri: String): DocumentMutation {
            if (operation.sourceUri in failOnApply) error("provider failure")
            appliedSources += operation.sourceUri
            existingSources -= operation.sourceUri
            destinations += operation.destinationPath
            return DocumentMutation(
                beforeUri = operation.sourceUri,
                beforeParentUri = operation.sourceParentUri,
                beforeName = operation.originalName,
                afterUri = "after:${operation.sourceUri}",
                afterParentUri = targetParentUri,
                afterName = operation.newName,
                createdDirectoryUris = listOf("created:${operation.destinationDirectoryPath}"),
                operation = operation,
            )
        }

        override fun undo(mutation: DocumentMutation) {
            if (mutation.beforeUri in failOnUndo) error("restore failure")
            events += "undo:${mutation.beforeUri}"
            undoneSources += mutation.beforeUri
            existingSources += mutation.beforeUri
            destinations -= mutation.operation.destinationPath
        }

        override fun deleteDirectoryIfEmpty(uri: String, parentUri: String?): Boolean {
            if (uri in failOnCleanup) throw IOException("provider failure")
            events += "cleanup:$uri"
            cleanedDirectories += uri
            return true
        }
    }
}
