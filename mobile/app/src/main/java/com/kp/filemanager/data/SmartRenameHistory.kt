// Path: mobile/app/src/main/java/com/kp/filemanager/data/SmartRenameHistory.kt
// Purpose: Persist the latest Smart Rename undo journal in private app storage.
// Last changed: 2026-12-03, add atomic history serialization for completed SAF mutations.
package com.kp.filemanager.data

import android.content.Context
import android.util.AtomicFile
import android.util.Log
import com.kp.filemanager.domain.MediaFileType
import com.kp.filemanager.domain.OperationPlan
import com.kp.filemanager.domain.OperationType
import com.kp.filemanager.domain.PlannedFileOperation
import org.json.JSONArray
import org.json.JSONObject
import java.io.FileNotFoundException
import java.io.IOException

class SmartRenameHistory(context: Context) : SmartRenameJournalStore {
    private val file = AtomicFile(context.filesDir.resolve("smart_rename_history.json"))

    override fun load(): UndoJournal? = try {
        val root = JSONObject(file.readFully().toString(Charsets.UTF_8))
        require(root.getInt("version") == 1)
        val items = root.getJSONArray("mutations")
        val mutations = (0 until items.length()).map { index ->
            val item = items.getJSONObject(index)
            val op = PlannedFileOperation(
                sourceUri = item.getString("beforeUri"),
                sourceParentUri = item.getString("beforeParentUri"),
                sourcePath = item.getString("sourcePath"),
                destinationTreeUri = item.getString("destinationTreeUri"),
                destinationPath = item.getString("destinationPath"),
                originalName = item.getString("beforeName"),
                newName = item.getString("afterName"),
                mediaType = MediaFileType.valueOf(item.getString("mediaType")),
                operationType = OperationType.valueOf(item.getString("operationType")),
                reason = "Restore a saved Smart Rename change.",
                verifySourceIdentity = true,
            )
            DocumentMutation(
                beforeUri = op.sourceUri,
                beforeParentUri = op.sourceParentUri,
                beforeName = op.originalName,
                afterUri = item.getString("afterUri"),
                afterParentUri = item.getString("afterParentUri"),
                afterName = op.newName,
                createdDirectoryUris = emptyList(),
                operation = op,
                beforeTreeUri = item.getString("beforeTreeUri"),
                beforeParentPath = item.getString("beforeParentPath"),
                afterSize = item.optLong("afterSize", -1),
                afterModified = item.optLong("afterModified", 0),
            )
        }
        val dirs = root.getJSONArray("directories")
        UndoJournal(
            plan = OperationPlan(
                destinationTreeUri = root.getString("destinationTreeUri"),
                operations = mutations.map { it.operation },
                sourceTreeUri = root.getString("sourceTreeUri"),
                smartRename = true,
            ),
            mutations = mutations,
            createdDirectoryUris = (0 until dirs.length()).map(dirs::getString),
        ).takeIf { it.mutations.isNotEmpty() || it.createdDirectoryUris.isNotEmpty() }
    } catch (_: FileNotFoundException) {
        null
    } catch (error: Exception) {
        Log.e("SmartRenameHistory", "Could not read the saved undo journal", error)
        null
    }

    override fun save(journal: UndoJournal?) {
        if (journal == null) {
            file.delete()
            return
        }
        val items = JSONArray()
        journal.mutations.forEach { item ->
            items.put(JSONObject().apply {
                put("beforeUri", item.beforeUri)
                put("beforeParentUri", item.beforeParentUri)
                put("beforeName", item.beforeName)
                put("afterUri", item.afterUri)
                put("afterParentUri", item.afterParentUri)
                put("afterName", item.afterName)
                put("beforeTreeUri", item.beforeTreeUri)
                put("beforeParentPath", item.beforeParentPath)
                put("afterSize", item.afterSize)
                put("afterModified", item.afterModified)
                put("sourcePath", item.operation.sourcePath)
                put("destinationTreeUri", item.operation.destinationTreeUri)
                put("destinationPath", item.operation.destinationPath)
                put("mediaType", item.operation.mediaType.name)
                put("operationType", item.operation.operationType.name)
            })
        }
        val bytes = JSONObject().apply {
            put("version", 1)
            put("sourceTreeUri", journal.plan.sourceTreeUri)
            put("destinationTreeUri", journal.plan.destinationTreeUri)
            put("mutations", items)
            put("directories", JSONArray(journal.createdDirectoryUris))
        }.toString().toByteArray(Charsets.UTF_8)
        val output = file.startWrite()
        try {
            output.write(bytes)
            file.finishWrite(output)
        } catch (error: Exception) {
            file.failWrite(output)
            throw IOException("Could not save the Smart Rename undo journal.", error)
        }
    }
}
