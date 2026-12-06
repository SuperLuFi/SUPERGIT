# SUPERGIT

**ZIP · SYNC · COMMIT** — Android app for uploading ZIP archives, folders, or selected files to GitHub.

## Features
- Authenticated repository picker (public/private) and branch selection
- ZIP, folder, and multi-file source selection
- Optional root-folder stripping for ZIP archives
- Normal sync and destructive Mirror Sync mode
- Optional junk-file filtering
- One Git commit per sync and pack-based push through Eclipse JGit
- Direct commit/repository link with copy action
- Encrypted local token storage
- AMOLED black + neon magenta Compose UI and custom launcher icon

## App identity
- Application ID: `com.superlufi.supergit`
- Namespace: `com.superlufi.supergit`
- Display name: `SUPERGIT`

## Build
Open this project in Android Studio with JDK 17 and Android SDK installed, or run:

```bash
gradle assembleDebug --no-daemon
```

GitHub Actions builds `SUPERGIT-debug` on push or manual dispatch.

## Important
Mirror Sync deletes files in the selected destination that are not present in the uploaded source. Review the destination and selected folder before enabling it.

This is a behavioral reconstruction, not the original app developer's exact source.
