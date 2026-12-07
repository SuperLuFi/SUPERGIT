# SUPERGIT — Engineering Notes

SUPERGIT is an Android client for syncing ZIP archives, folders, or selected files to a GitHub repository.

## Upload pipeline

- GitHub repository access is checked through the authenticated GitHub REST API.
- Existing repositories are shallow-cloned at depth 1; empty repositories are initialized locally.
- Source files are written into a temporary working tree, staged, committed once, then pushed through Eclipse JGit Git smart HTTP using pack transfer.
- Optional Mirror Sync deletes files missing from the selected source within the target folder. Treat this option as destructive.
- Temporary working data is removed after each operation.

## v1.1.0 flow (two-stage)

1. `GitHubUploader.prepare()` — check repo/permission, shallow clone (or init), extract source into a temp working tree, apply Mirror Sync, stage, then read `git status` to build the added/modified/deleted preview. Nothing is sent to GitHub.
2. `GitHubUploader.push()` — re-check the remote branch head against the head seen in step 1 (abort with "Repository berubah" if different), one commit, pack push. The temp tree is always deleted.

Known limitation: staging uses `git add .`, so a `.gitignore` already in the repo can silently skip matching incoming files (Zip2Git's REST tree API does not).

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

v1.1.0 code was written without an Android SDK and has NOT been compiled or run. Source package and resource identities have been migrated. Build verification must be performed in Android Studio or GitHub Actions with Android SDK and Gradle dependencies available.
