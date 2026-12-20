# Paper — a fully offline Android office suite and file manager

Paper is a **completely offline** Android app: Word / Excel / PowerPoint editing, PDF reading and editing, archive management, and an Apple Files-style file manager.
The APK does not request the `INTERNET` permission. No account, no cloud, no backend server, no telemetry, no ads. Everything works in airplane mode.

- Download: [Paper.apk](https://github.com/Seriloda/Paper/releases/tag/v1.0.0) (release build, signed)
- Requires Android 8.0 (API 26) or later, targets API 35

## Features

- Open and edit Office documents: DOCX / DOC / RTF / ODT / TXT, XLSX / XLS / CSV / ODS, PPTX / PPT
- PDF reading and editing, PDF conversion
- View photos and videos
- Extract and manage archives (zip and more)
- File manager with recents, favorites, trash and drafts
- Liquid Glass design, inspired by Apple Files
- Free, no ads, 100% local — your files never leave your phone

## Project structure

```
app/                     Application, MainActivity, external intents (VIEW/SEND/SEND_MULTIPLE/GET_CONTENT), root navigation
core/common              Format enums, file name/size/date utilities
core/design              Liquid Glass design system (tokens, theme, frosted bars, components, line icons)
core/database            Room: recents, favorites, trash, drafts
core/storage             File repository, SAF/ContentResolver external files, atomic writes, FileProvider sharing, settings (DataStore)
core/navigation          Routing, DocumentSession (source/writability), EditorSaveState (autosave, conflicts, save-as)
core/file-engine         Engines: DOCX/DOC/RTF/ODT/TXT, XLSX/XLS/CSV/ODS, PPTX/PPT, PDF, archives, format detection
feature/home|files|document|spreadsheet|presentation|pdf|archive|settings   Screens
```

## Build

Requires JDK 17 and the Android SDK.

```powershell
.\gradlew.bat :app:assembleDebug :app:assembleRelease
```

## Feedback

Bug reports and suggestions are welcome in [Issues](https://github.com/Seriloda/Paper/issues).
