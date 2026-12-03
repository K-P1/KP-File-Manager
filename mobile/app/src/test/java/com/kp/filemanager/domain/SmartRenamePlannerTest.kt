// Path: mobile/app/src/test/java/com/kp/filemanager/domain/SmartRenamePlannerTest.kt
// Purpose: Verify Smart Rename frequency thresholds, protection, extensions, and destination planning.
// Last changed: 2026-12-03, add Smart Rename domain regression tests.
package com.kp.filemanager.domain

import kotlinx.coroutines.runBlocking
import org.junit.Assert.*
import org.junit.Test

class SmartRenamePlannerTest {
    @Test
    fun `frequency threshold is strictly above twenty percent and extension case survives`() = runBlocking {
        val names = listOf("Site Alpha.MP3", "Site Beta.mp3", "Site Gamma.mp3", "Delta.flac", "Epsilon.wav", "Rare Zeta.mp3", "Rare Theta.mp3", "Eta.mp3", "Kappa.mp3", "Lambda.mp3")
        val plan = SmartRenamePlanner().plan(names.map(::file), "source", "source", names.toSet(), "*")
        assertTrue("site: 3/10" in plan.repeatedPhrases)
        assertFalse("rare: 2/10" in plan.repeatedPhrases)
        assertEquals(setOf("Alpha.MP3", "Beta.mp3", "Gamma.mp3"), plan.operations.filter { it.status == OperationStatus.READY }.map { it.newName }.toSet())
    }

    @Test
    fun `known filler is removed while versions and meaningful words survive`() {
        assertEquals("Love (Live Remix)", SmartRenameNames.clean("Love_(Live Remix)_[Official_Audio]", emptySet()))
        assertEquals("Midnight", SmartRenameNames.clean("www.example.com - Midnight [320kbps]", emptySet()))
        assertEquals("The Night", SmartRenameNames.clean("The Night", setOf(listOf("the"), listOf("night"))))
        assertEquals("Official Audio", SmartRenameNames.clean("Official Audio", emptySet()))
    }

    @Test
    fun `external destination uses unique names and preserves extension through review`() = runBlocking {
        val names = listOf("Sunrise [Official Audio].MP3", "Sunrise [Official Video].MP3")
        val plan = SmartRenamePlanner().plan(names.map(::file), "source", "destination", setOf("Sunrise.MP3"), "*")
        assertEquals(setOf("Sunrise (2).MP3", "Sunrise (3).MP3"), plan.operations.map { it.newName }.toSet())
        assertTrue(plan.operations.all { it.operationType == OperationType.MOVE_AND_RENAME })
        assertThrows(IllegalArgumentException::class.java) {
            PlanConflictResolver().rename(plan, plan.operations.first().sourceUri, "Changed.mp3")
        }
        Unit
    }

    @Test
    fun `analysis emits determinate progress for four hundred files`() = runBlocking {
        val names = (0 until 400).map { "Publisher - Track_$it [Official Audio].MP3" }
        val events = mutableListOf<OrganizationProgress>()
        val plan = SmartRenamePlanner().plan(names.map(::file), "source", "source", names.toSet(), "*", ProgressReporter(events::add))
        assertEquals(400, plan.readyCount)
        assertEquals(800, events.last().processedItems)
        assertEquals(100, events.last().percent)
    }

    private fun file(name: String) = ScannedFile.from(
        sourceUri = "source/$name", parentUri = "source", parentPath = "", fileName = name, depth = 0, size = 1,
    )
}
