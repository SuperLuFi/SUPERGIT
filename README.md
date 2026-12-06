# SuperGit (reconstructed source)

Android app for syncing a ZIP archive, folder, or selected files to a GitHub repository.

## Upload architecture

The original source ZIP was a small starter implementation that used the GitHub REST Git Data API and created one `/git/blobs` request per file. This reconstruction switches the transfer layer to Eclipse JGit:

1. Validate repository access with the GitHub API.
2. Discover remote branches with Git smart HTTP.
3. Shallow-clone the selected/default branch (depth 1) to avoid downloading unnecessary history, or initialize an empty local repository.
4. Write selected archive/folder files into a temporary working tree.
5. Optionally mirror the source by deleting files absent from the archive.
6. Stage and create one local Git commit.
7. Push the branch using JGit's pack-based Git transport.

This is why it can reduce request overhead substantially for archives containing many files. Actual speed still depends on archive size, compression, network speed, repository history, and GitHub's processing time.

## Security and behavior

- GitHub token is stored with AndroidX EncryptedSharedPreferences.
- Token is sent only to `api.github.com` / `github.com` for authentication.
- No third-party relay service is used by this implementation.
- Temporary clone/working-tree data is removed after each operation.
- Mirror sync is destructive inside the selected target folder: files missing from the source are deleted from that folder in the repository.
- Junk filtering excludes `.DS_Store`, `Thumbs.db`, `desktop.ini`, `._*`, `__MACOSX`, `.gradle`, `node_modules`, and `build` paths.

## Build

Open this folder in Android Studio, or run:

```bash
gradle assembleDebug --no-daemon
```

The included GitHub Actions workflow also builds a debug APK on push or manual dispatch.

## Important reconstruction note

This is a behavioral reconstruction from the supplied APK, not the original developer's exact source. The APK is compiled and its application classes are obfuscated, so exact source names/comments/layout code cannot be recovered byte-for-byte. The icon is copied from the supplied APK package. The UI intentionally omits ad/loader decoration and keeps the operational controls visible.

## Repository picker and commit link

- Enter a GitHub Personal Access Token, then tap **Muat Repository**.
- Select an accessible repository from **Pilih Repo**. The list is loaded from GitHub's authenticated `/user/repos` API, sorted by most recently updated, with up to 1,000 repositories.
- After a successful push, the result card shows **Buka Commit** with the commit URL and a **Salin Link** action. If no changes were necessary, it links to the target branch instead.
- The token is sent directly to GitHub over HTTPS and is not sent to a third-party service.
