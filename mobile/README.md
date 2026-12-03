<!--
Path: mobile/README.md
Purpose: Android setup, features and validation instructions.
Last changed: 2026-12-03, document local Smart Rename performance and verification.
-->

# KP File Manager for Android

This is a native, single-activity Android app built with Kotlin and Jetpack Compose. Its regular file-manager features use the system Storage Access Framework without root or broad storage permission. The optional Protected Export feature uses the Shizuku companion service to access a restricted MovieBox download directory.

## Requirements

- Android Studio with JDK 17 or newer.
- Android SDK 36.
- Android 7.0 (API 24) or newer device.

## Build and verify

From this directory:

```powershell
run_checks.bat
```

The debug APK is produced at `app/build/outputs/apk/debug/app-debug.apk`.

## Core workflow

1. Choose a source folder using Android’s system picker.
2. Select Organize, Smart Rename, Batch Rename, or Find & Replace.
3. For organization, keep the source folder as the default output root or choose another output root.
4. Optionally choose existing Movies and TV library folders directly; otherwise their configured paths are created or reused under the output root.
5. Configure the remaining scan or filename options.
6. Generate and review the complete plan.
7. Apply the retained plan only after conflicts are resolved.
8. Use Undo before closing the app to restore successful changes and remove empty folders created by the operation.

Media organization recursively scans to a configurable depth (default 4), detects movies, TV episodes, subtitles, artwork, and NFO metadata, then proposes normalized `Movies/` and `TV Shows/` paths. Existing destination folders are reused and missing paths are created. Direct library overrides place normalized content relative to the selected Movies or TV folder, avoiding duplicate library-name nesting. Scanning and preview never mutate files. Folder grants are persisted by Android. Smart Rename persists the latest undo journal in private app storage; other regular tools retain their existing session-only undo.

Undo restores files before it cleans destination folders. Only folders created by that operation are considered, and they are removed only while empty. If a provider temporarily refuses cleanup, the app keeps a cleanup-only retry available instead of attempting to restore the same file twice.

Batch Rename and Find & Replace use the same preview, conflict detection, overwrite protection, execution, and undo infrastructure. Generic category sorting is not part of the Android application. Smart Rename provides filename-based cleanup for music and other files.

## Smart Rename

Open Smart Rename, select a source folder, optionally select a destination folder, and set an extension filter (`*` includes all non-hidden files). The direct children of the source folder are analyzed. The preview reports repeated phrases and all proposed filenames. Tap a changed row to edit its name or skip the file; the exact original extension is mandatory. Apply only the reviewed plan. The progress bar reports scan, analysis, execution and undo progress.

For temporary diagnostics, select **Export preview** in the top app bar after building a Smart Rename preview. Save the UTF-8 text report through the Android document picker. It includes every matching filename, proposed name, status, repeated phrase frequency and phrases retained or removed. It reflects the current reviewed plan, not executed changes, and does not modify media. Exported filenames may be private.

The latest completed Smart Rename journal survives a normal restart, provided the document-provider grants remain valid. A subsequent successful regular file operation replaces the last undo record. See [feature details](../docs/FEATURES.md#smart-rename).

### Smart Rename performance validation

For Android's local storage provider, Smart Rename reuses directory listings within the current execution, updates them after successful mutations, and refreshes them every 32 successful cached mutations or after a failed mutation of an affected folder. Source identity and the exact renamed filename are still checked for every rename. Other providers retain fresh destination checks. Persistent undo is still written after each successful change. Avoid modifying the selected folders from other apps while an operation runs: cached listings may not immediately reflect external additions, including differently cased names. The provider's own collision handling and exact-name verification remain in place.

Use 100 or more disposable local files to compare in-place rename and cross-folder move/rename times separately. Verify the approved filenames, restart and undo, and test a destination collision that exists before Apply. With a debug build, inspect `MediaPipeline` run logs for organization time, query count, renames, moves and copy/delete fallbacks. Copy/delete fallback and slow providers can still dominate elapsed time. The run counters exclude preview queries.

### Cross-folder Smart Rename validation

Use disposable copies of files in two separately selected sibling folders on the same document provider. Preview a title cleanup that changes the names, apply it to the other folder, and verify that the original files are absent from the source, the destination names match the preview exactly, and file contents are unchanged. Restart the app and use Undo; verify that both the original names and locations are restored. Also test a move without a name change and a rename using the source folder as output.

If an earlier failed operation moved files without renaming them, inspect both folders before retrying. Select the folder containing the moved files as the source and choose **Use source folder** if they are already in the intended destination. Generate a fresh preview. Failed operations that were never recorded as completed cannot be recovered through the successful-operation undo journal.

## Storage limitations

On Android 11 and newer, the system does not allow apps to select storage roots, the `Download` root, `Android/data`, or `Android/obb`. A document provider may decline a rename or move. When native move is unavailable, the app attempts a copy/delete fallback and reports failures without hiding successful items.

## Protected Media Export (Shizuku)

The **Export** tab adds a protected-source MovieBox media exporter. It uses Shizuku for filesystem access and KP's existing media organization engine to sort selected movies, episodes and subtitles into public `Movies` and `TV Shows` folders. It provides file-by-file destination review, separate copy and completion progress, metadata-only moves where supported, verified-copy fallback, collision protection, persistent history and selective restore. See [`../docs/PROTECTED_EXPORT.md`](../docs/PROTECTED_EXPORT.md) for paths, setup, safety details and test procedures.
