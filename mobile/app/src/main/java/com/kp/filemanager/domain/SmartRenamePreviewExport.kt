// Path: mobile/app/src/main/java/com/kp/filemanager/domain/SmartRenamePreviewExport.kt
// Purpose: Write a read-only diagnostic snapshot of the Smart Rename review as UTF-8 text.
// Last changed: 2026-12-03, add complete preview and repeated-phrase diagnostic export.
package com.kp.filemanager.domain

import java.io.Writer

internal class SmartRenamePreviewExport(
    private val plan: OperationPlan,
    private val extensionFilter: String,
    private val hasManualReviewChanges: Boolean,
) {
    init { require(plan.smartRename) }

    // Escape separators and line breaks without changing the original filename spelling.
    private fun escape(value: String) = value.replace("\\", "\\\\")
        .replace("\t", "\\t").replace("\r", "\\r").replace("\n", "\\n")

    fun writeTo(writer: Writer) {
        fun row(vararg values: String) {
            writer.write(values.joinToString("\t", transform = ::escape))
            writer.write("\n")
        }
        row("Smart Rename diagnostic preview", "1")
        row("File extension filter", extensionFilter)
        row("Destination", if (plan.sourceAndDestinationAreSame) "Same folder" else "Different folder")
        row("Manual review changes", hasManualReviewChanges.toString())
        row("Matching files", plan.operations.size.toString())
        row("Ready changes", plan.readyCount.toString())
        OperationStatus.entries.forEach { status ->
            row("Status: ${status.name}", plan.operations.count { it.status == status }.toString())
        }
        row("Scan warning count", plan.scanWarnings.size.toString())
        row("Repeated phrase threshold", "More than 20% of matching files; minimum 2 files")
        row("Note", "Flagged phrases are candidates, not necessarily removed. All names reflect the current review, including edits and skips.")
        row("Note", "Folder paths and document URIs are omitted; filenames may contain personal information.")
        row("Escaping", "Tabs, line breaks and backslashes in values are escaped.")
        row("")
        row("Repeated words and phrases", plan.repeatedPhrases.size.toString())
        row("Phrase", "Files containing phrase / matching files")
        val flags = plan.repeatedPhrases.associate { entry ->
            entry.substringBeforeLast(": ") to entry.substringAfterLast(": ")
        }
        flags.forEach { (phrase, frequency) -> row(phrase, frequency) }
        fun matched(name: String): Set<String> = SmartRenameNames.phrases(SmartRenameNames.stem(name))
            .map { it.joinToString(" ") }.filter { it in flags }.toSortedSet()
        row("")
        row("File preview", plan.operations.size.toString())
        row("Original filename", "Proposed filename", "Operation", "Status", "Flagged phrases in original", "Flagged phrases still in proposed", "Flagged phrases no longer present")
        plan.operations.forEach { operation ->
            val originalFlags = matched(operation.originalName)
            val proposedFlags = matched(operation.newName)
            row(operation.originalName, operation.newName, operation.operationType.name, operation.status.name,
                originalFlags.joinToString("; "), proposedFlags.joinToString("; "),
                (originalFlags - proposedFlags).joinToString("; "))
        }
    }
}
