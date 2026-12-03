// Path: mobile/app/src/main/java/com/kp/filemanager/domain/SmartRenamePlanner.kt
// Purpose: Infer repeated filename boilerplate and create extension-preserving rename plans.
// Last changed: 2026-12-03, recognize technical media tags and preserve title spelling.
package com.kp.filemanager.domain

import java.util.Locale
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive

internal object SmartRenameNames {
    private val word = Regex("[\\p{L}\\p{N}]+(?:['’][\\p{L}\\p{N}]+)*")
    private val protected = "a an the and or of in on to for with from by is it i you me my your we our love life night day time live remix mix version edit acoustic instrumental cover part chapter episode season vol volume feat ft featuring remastered deluxe track disc album song".split(' ').toSet()
    private val stopOnly = "a an the and or of in on to for with from by is it i you me my your we our".split(' ').toSet()
    // A codec alone or a bare number can be a genuine title. Require a codec + bitrate.
    private const val CODEC_RATE = """(?:mp3|mp4|m4a|aac|opus|ogg|flac|wav|webm|wma|mkv)[\s_-]+\d{2,4}\s*(?:k(?:bps)?|kb/s)"""
    private const val NOISE = """official\s+(?:(?:music|hd|hq|4k|\d{3,4}p)\s+)*(?:video|audio|lyrics?|visuali[sz]er)|lyrics?\s+video|(?:free\s+)?download|(?:high\s+quality|hq|hd|4k|\d{3,4}p|\d{2,3}\s?kbps)|(?:www\.)?[^\s]+\.(?:com|net|org|ng)|$CODEC_RATE"""
    private val codecRate = Regex(CODEC_RATE, RegexOption.IGNORE_CASE)
    private val privateTail = Regex("""[_\s]+private\s*$""", RegexOption.IGNORE_CASE)
    private val duplicateTail = Regex("""_(\d+)\s*$""")
    private val contraction = Regex("""(?<![\p{L}\p{N}])(?:(?:don|can|won|isn|aren|wasn|weren|didn|doesn|haven|hasn|hadn|couldn|wouldn|shouldn|mustn|ain)_t|(?:i|you|he|she|it|we|they|that|what|who|there|here)_(?:m|s|re|ve|ll|d))(?![\p{L}\p{N}])""", RegexOption.IGNORE_CASE)
    private val possessive = Regex("""(?<=\p{L})_s(?=[\s_])""")
    private val bracketSpacing = Regex("""\s+([)\]}])""")
    private val bracketOpeningSpacing = Regex("""([(\[{])\s+""")
    private val noise = Regex("(?:$NOISE)", RegexOption.IGNORE_CASE)
    private val bracket = Regex("\\(([^()]*)\\)|\\[([^\\[\\]]*)\\]|\\{([^{}]*)\\}")
    private val edgeNoise = Regex("(?:^|\\s+[-|]\\s+|\\s+)(?:$NOISE)\\s*$", RegexOption.IGNORE_CASE)
    private val sitePrefix = Regex("^\\s*(?:https?://)?(?:www\\.)?[\\w.-]+\\.(?:com|net|org|ng)\\s*[-|_]\\s*", RegexOption.IGNORE_CASE)
    private val siteSuffix = Regex("(?:\\s+|[_|])(?:https?://)?(?:www\\.)?[\\w.-]+\\.(?:com|net|org|ng)\\s*$", RegexOption.IGNORE_CASE)
    private val spaces = Regex("\\s+")
    private val separators = Regex("(?<=[\\p{L}])\\.(?=[\\p{L}])|_+")
    private val invalid = Regex("[<>:\"/\\\\|?*\\x00-\\x1f]")
    private val reserved = Regex("(?i)^(?:con|prn|aux|nul|com[1-9]|lpt[1-9])(?:\\.|$)")

    fun suffix(name: String): String = name.lastIndexOf('.').takeIf { it > 0 }?.let(name::substring).orEmpty()
    fun stem(name: String): String = name.removeSuffix(suffix(name))
    private fun normalize(value: String): String = spaces.replace(separators.replace(value, " "), " ").trim()
    private fun key(value: String) = value.lowercase(Locale.ROOT)
    private fun trim(value: String) = value.trim { it.isWhitespace() || it in "-_|." }
    private fun meaningful(value: String) = word.findAll(value).any { key(it.value) !in stopOnly }
    fun phrases(value: String): Set<List<String>> {
        val words = word.findAll(normalize(value)).map { key(it.value) }.toList()
        return buildSet {
            for (length in 1..4) for (start in 0..(words.size - length)) {
                add(words.subList(start, start + length).toList())
            }
        }
    }

    fun clean(original: String, recurring: Set<List<String>>, extension: String = ""): String {
        // Downloader suffixes are interpreted only immediately after a recognized codec block.
        var input = original
        val lastBracket = bracket.findAll(input).lastOrNull()
        if (lastBracket != null && codecRate.matches(lastBracket.value.drop(1).dropLast(1).trim())) {
            val tail = input.substring(lastBracket.range.last + 1)
            val prefix = input.substring(0, lastBracket.range.last + 1)
            if (extension.equals(".lrc", ignoreCase = true) && privateTail.matches(tail)) {
                input = prefix
            } else {
                duplicateTail.matchEntire(tail)?.let { input = "$prefix (${it.groupValues[1]})" }
            }
        }
        input = contraction.replace(input) { it.value.replace('_', '\'') }
        input = possessive.replace(input, "'s")
        val withoutBrackets = bracket.replace(input) { match ->
            val inside = match.groupValues.drop(1).firstOrNull { it.isNotEmpty() }.orEmpty()
            if (noise.matches(inside.trim()) || noise.matches(normalize(inside))) " " else match.value
        }
        var text = normalize(siteSuffix.replace(sitePrefix.replace(withoutBrackets, ""), ""))
        while (true) {
            val candidate = trim(edgeNoise.replace(text, ""))
            if (candidate == text || !word.containsMatchIn(candidate)) break
            text = candidate
        }
        for (iteration in 0 until 8) {
            val tokens = word.findAll(text).toList()
            var next: String? = null
            search@ for (length in minOf(4, tokens.size - 1) downTo 1) {
                for (leading in listOf(true, false)) {
                    val group = if (leading) tokens.take(length) else tokens.takeLast(length)
                    val phrase = group.map { key(it.value) }
                    if (phrase !in recurring || phrase.any { it in protected || it.any(Char::isDigit) }) continue
                    val start = group.first().range.first
                    val end = group.last().range.last + 1
                    val edge = if (leading) text.substring(0, start) else text.substring(end)
                    if (trim(edge).isNotEmpty() || text.substring(start, end).any { it in "()[]{}" }) continue
                    val candidate = trim(if (leading) text.substring(end) else text.substring(0, start))
                    if (meaningful(candidate)) {
                        next = candidate
                        break@search
                    }
                }
            }
            if (next == null) break
            text = checkNotNull(next)
        }
        text = trim(spaces.replace(text, " "))
        text = bracketOpeningSpacing.replace(bracketSpacing.replace(text, "$1"), "$1")
        if (!word.containsMatchIn(text)) return original
        return text.takeUnless { invalid.containsMatchIn(it) || reserved.containsMatchIn(it) } ?: original
    }
}

class SmartRenamePlanner {
    suspend fun plan(
        files: List<ScannedFile>,
        sourceTree: String,
        destinationTree: String,
        destinationNames: Set<String>,
        extensionFilter: String,
        reporter: ProgressReporter? = null,
    ): OperationPlan {
        val filter = extensionFilter.trim().trimStart('.').lowercase(Locale.ROOT)
        val matches = files.filter { !it.fileName.startsWith('.') && (filter in listOf("", "*") || it.extension == filter) }
            .sortedWith(compareBy({ it.fileName.lowercase(Locale.ROOT) }, { it.fileName }))
        reporter?.begin(OrganizationPhase.MATCHING_TITLES, matches.size * 2)
        val counts = mutableMapOf<List<String>, Int>()
        matches.forEach { file ->
            currentCoroutineContext().ensureActive()
            SmartRenameNames.phrases(SmartRenameNames.stem(file.fileName)).forEach { phrase ->
                counts[phrase] = (counts[phrase] ?: 0) + 1
            }
            reporter?.completePhaseItem(file.fileName)
        }
        val recurring = counts.filterValues { it >= 2 && it.toLong() * 5 > matches.size }.keys
        val sameTree = sourceTree == destinationTree
        val reserved = destinationNames.mapTo(mutableSetOf()) { it.lowercase(Locale.ROOT) }
        val operations = matches.map { file ->
            currentCoroutineContext().ensureActive()
            val original = file.fileName
            val suffix = SmartRenameNames.suffix(original)
            val stem = SmartRenameNames.clean(SmartRenameNames.stem(original), recurring, suffix)
            var name = stem + suffix
            if (sameTree && name.equals(original, ignoreCase = true)) name = original
            if (!sameTree || name != original) {
                var number = 2
                while (name.lowercase(Locale.ROOT) in reserved) name = "$stem (${number++})$suffix"
                reserved += name.lowercase(Locale.ROOT)
            }
            val type = when {
                sameTree && name == original -> OperationType.SKIP
                sameTree -> OperationType.RENAME
                name == original -> OperationType.MOVE
                else -> OperationType.MOVE_AND_RENAME
            }
            reporter?.completePhaseItem(original)
            PlannedFileOperation(
                sourceUri = file.sourceUri,
                sourceParentUri = file.parentUri,
                sourcePath = file.sourcePath,
                destinationTreeUri = destinationTree,
                destinationPath = name,
                originalName = original,
                newName = name,
                mediaType = file.fileType,
                operationType = type,
                reason = "Smart Rename: review inferred title and original extension.",
                status = if (type == OperationType.SKIP) OperationStatus.UNCHANGED else OperationStatus.READY,
                verifySourceIdentity = true,
                expectedSourceSize = file.size,
                expectedSourceModified = file.lastModified,
            )
        }
        return OperationPlan(
            destinationTreeUri = destinationTree,
            operations = operations,
            existingDestinationPaths = destinationNames.mapTo(mutableSetOf()) { "$destinationTree\u0000$it" },
            sourceAndDestinationAreSame = sameTree,
            sourceTreeUri = sourceTree,
            smartRename = true,
            repeatedPhrases = recurring.sortedWith(compareByDescending<List<String>> { counts.getValue(it) }.thenBy { it.joinToString(" ") })
                .map { "${it.joinToString(" ")}: ${counts.getValue(it)}/${matches.size}" },
        )
    }
}
