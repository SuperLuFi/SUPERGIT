# Zip2Git 1.19 APK analysis notes

## Supplied APK identity

- Package: `com.zip2git`
- Version: `1.19`
- Version code: `20`
- Minimum SDK: `32`
- Delivery format: base APK plus configuration splits (`arm64-v8a`, `xxhdpi`)
- Main application classes identified in DEX: `com.zip2git.MainActivity`, `com.zip2git.Zip2GitApp`

## Evidence recovered from the APK

The APK contains Eclipse JGit classes, including Git transport, pack writer/parser, push, clone, and remote-reference APIs. It also contains OkHttp and GitHub-specific UI/state strings. This supports the conclusion that the original app uses a local Git repository and Git smart-HTTP push rather than creating a GitHub REST blob request for every file.

Relevant recovered strings include:

- `Direct Archive to GitHub Repository`
- `Direct GitHub Push`
- `Comparing ZIP contents with repository...`
- `Extracting files from ZIP...`
- `Creating Git commit...`
- `Deletes files in the repo that aren't present in the ZIP.`
- `Auto-excludes build files, node_modules, .gradle, and OS junk (.DS_Store, Thumbs.db).`
- `mirrorSync`, `excludeJunkFiles`, `targetFolder`, `repoBranches`, `syncProgress`, `syncResult`
- Privacy text stating direct communication with `api.github.com`, no cloud relay, encrypted local token storage, and local archive extraction/blob hashing/tree diffing.

The package also contains encrypted-preferences/security-crypto and Tink-related classes. AdMob libraries and ad-related strings are present in the original APK; those are intentionally not included in this reconstruction.

## Why the original can be faster

The supplied starter project `Zip2Repo.zip` uses GitHub's REST Git Data API and calls `POST /git/blobs` serially for every file. Each request includes Base64 JSON. For a ZIP containing many small files, request latency dominates.

JGit's Git smart-HTTP push packs Git objects and sends them as a pack transfer. It avoids a separate REST upload request for each file and is the principal architectural difference implemented here.

## Limits of this analysis

The APK's compiled DEX is obfuscated. This environment did not have JADX/apktool installed and could not fetch decompiler packages, so this report does not claim a complete line-by-line decompilation of the original. Recovered strings and class/library evidence establish the major behavior, but exact screen composition, all edge cases, and internal method flow cannot be asserted as byte-for-byte identical.
