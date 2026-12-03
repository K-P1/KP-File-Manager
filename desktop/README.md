<!--
Path: desktop/README.md
Purpose: Desktop setup, operating instructions and validation.
Last changed: 2026-12-03, document Smart Rename workflow and undo behavior.
-->

# KP File Manager Desktop

The desktop application is a Python package with a PyQt interface, a retained Tk interface, and a CLI.

## Setup

From this directory:

```powershell
python -m venv .venv
.venv\Scripts\Activate.ps1
python -m pip install -e .
```

## Run

```powershell
kp-file-manager-gui
```

The legacy Tk interface can be launched with:

```powershell
python -m kp_file_manager.gui_tk
```

CLI help is available with:

```powershell
kp-file-manager --help
```

Runtime logs are written to `runtime/operation_logs.txt`. Category rules are stored in `config/categories.json`.

The pre-existing packaged Windows executable is retained under `dist/` for archival distribution. It predates the source reorganization and should be rebuilt before publishing a new desktop release.

## Smart Rename (PyQt)

Select **Smart Rename**, choose the source folder, optionally choose an existing destination, and enter `*` or one extension. Review the proposed filenames and frequency report; deselect unwanted changes, keep the reviewed selection, then apply. An empty destination renames in place. The preview, execution and undo use a worker thread and report per-file progress.

Smart Rename keeps pending undo records for successful transfers in `runtime/smart_rename_history.json`; selecting Smart Rename and Undo restores the newest batch first, including after a restart. It refuses occupied paths and changed files. The Tk and CLI entry points retain their existing behavior. See [feature details](../docs/FEATURES.md#smart-rename).

## Checks

```powershell
run_checks.bat
```
