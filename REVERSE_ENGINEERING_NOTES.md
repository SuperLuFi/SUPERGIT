# SUPERGIT — Engineering Notes

SUPERGIT is an Android client for syncing ZIP archives, folders, or selected files to a GitHub repository.

## Upload pipeline

- GitHub repository access is checked through the authenticated GitHub REST API.
- Existing repositories are shallow-cloned at depth 1; empty repositories are initialized locally.
- Source files are written into a temporary working tree, staged, committed once, then pushed through Eclipse JGit Git smart HTTP using pack transfer.
- Optional Mirror Sync deletes files missing from the selected source within the target folder. Treat this option as destructive.
- Temporary working data is removed after each operation.

## UI and identity

- App label: SUPERGIT
- Application ID / namespace: `com.superlufi.supergit`
- Theme: AMOLED black with neon magenta accents.
- Launcher icon: custom Git branch + upload mark.

## Security

- GitHub token is stored with AndroidX EncryptedSharedPreferences.
- Token is sent directly to GitHub over HTTPS. No third-party relay is used.
- Do not commit tokens, signing keys, or local secrets.

## Build

Open in Android Studio or run `gradle assembleDebug --no-daemon` with JDK 17 and Android SDK installed. GitHub Actions builds a debug APK on push or manual dispatch.

## Verification status

Source package and resource identities have been migrated. Build verification must be performed in Android Studio or GitHub Actions with Android SDK and Gradle dependencies available.
