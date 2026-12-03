// Path: mobile/app/src/test/java/com/kp/filemanager/domain/SmartRenamePlannerTest.kt
// Purpose: Verify Smart Rename frequency thresholds, protection, extensions, and destination planning.
// Last changed: 2026-12-03, cover codec tags, lyric sidecars, duplicate identifiers, and title spelling.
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
    fun `downloader tags are removed and title spelling is preserved`() {
        val cases = listOf(
            "2002(MP3_160K).mp3" to "2002.mp3",
            "2_30(MP3_160K).mp3" to "2 30.mp3",
            "abcdefu(MP3_160K).mp3" to "abcdefu.mp3",
            "Abracadabra(MP3_160K)_private.lrc" to "Abracadabra.lrc",
            "Private(MP3_160K)_private.mp3" to "Private private.mp3",
            "Personal_private.lrc" to "Personal private.lrc",
            "Because Of You (Official HD Video)(MP3_160K).mp3" to "Because Of You.mp3",
            "Don_t_Call_Me(MP3_160K).mp3" to "Don't Call Me.mp3",
            "Boy_s a liar Pt. 2(MP3_160K).mp3" to "Boy's a liar Pt. 2.mp3",
            "i_m a mess(MP3_160K).mp3" to "i'm a mess.mp3",
            "Faded(MP3_160K)_1.mp3" to "Faded (1).mp3",
            "Dada [Remix](MP3_160K).mp3" to "Dada [Remix].mp3",
            "Happiest Year (Slowed Down Version)(MP3_160K).mp3" to "Happiest Year (Slowed Down Version).mp3",
            "Dernière danse(MP3_160K).MP3" to "Dernière danse.MP3",
            "ЗА БЫВШЕГО(MP3_160K).mp3" to "ЗА БЫВШЕГО.mp3",
            "good 4 u(MP3_160K).mp3" to "good 4 u.mp3",
            "Last Last(MP3_160K).mp3" to "Last Last.mp3",
            "Track (AAC-256kbps).M4A" to "Track.M4A",
            "Film [Official 1080p Video] (MP4 192K).MP4" to "Film.MP4",
            "Title MP3_320K.mp3" to "Title.mp3",
            "Title (160K Mix).flac" to "Title (160K Mix).flac",
            "Song 160K.flac" to "Song 160K.flac",
            "MP3.mp3" to "MP3.mp3",
            "(MP3_160K).mp3" to "(MP3_160K).mp3",
            "Austin (Boots Stop Workin_)(MP3_160K).mp3" to "Austin (Boots Stop Workin).mp3",
        )
        cases.forEach { (original, expected) ->
            val suffix = SmartRenameNames.suffix(original)
            assertEquals(original, expected, SmartRenameNames.clean(SmartRenameNames.stem(original), emptySet(), suffix) + suffix)
        }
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
