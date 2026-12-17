# SUPERGIT — panduan untuk AI (baca ini dulu, jangan baca semua source)

App Android (Kotlin, Compose, JGit): upload ZIP/folder/file ke repo GitHub. Package `com.superlufi.supergit`. Satu commit per sync.

## Cara hemat token
1. `sh tools/map.sh` -> peta fungsi + nomor baris (~70 baris). Jangan `cat` file besar.
2. Baca potongan saja: `sed -n 'A,Bp' file`. UI dinavigasi lewat penanda `// [UI:...]` (`grep -n '\[UI:' ...MainActivity.kt`).
3. Ubah dengan edit kecil (str_replace), jangan tulis ulang file.
4. Build tidak bisa dijalankan lokal tanpa Android SDK. Verifikasi = GitHub Actions (`.github/workflows/build.yml`). Minta user kirim log error build; baca bagian `e:` / `error:` saja.

## Peta file
| File | Tanggung jawab |
|---|---|
| Identity.kt | Nama+email author commit (satu-satunya tempat). Nama tetap `SUPERGIT` |
| GitHubUploader.kt | `prepare()` clone+bandingkan, `push()` commit+push, `mapError()` pesan error |
| GitHubRepoApi.kt | REST: token, daftar repo, daftar branch |
| Sources.kt | Baca ZIP/folder/file, validasi path, `parseRepoInput()` |
| Models.kt | Enum/data class + `RecentPushStore` |
| MainActivity.kt | Seluruh UI + state (`SuperGitScreen`) |

## Alur data
UI (`[UI:AKSI]`) -> `GitHubUploader.prepare()` -> `SyncPlan` -> `[UI:PRATINJAU]` -> `push()` -> `PushResult` -> `[UI:HASIL]`.
Phase: IDLE -> WORKING -> PREVIEW -> WORKING -> DONE; error selalu kembali ke IDLE lewat `fail()`.

## Gejala -> lokasi
| Gejala | Lihat |
|---|---|
| Commit dikreditkan ke akun salah | Identity.kt (email harus terverifikasi di akun pemilik repo) |
| Dialog error / teks pesan | `mapError()` di GitHubUploader.kt |
| Token/repo/branch gagal dimuat | GitHubRepoApi.kt + `[UI:AKUN]` |
| ZIP ditolak / file terlewat | Sources.kt (`checkEntryPath`, `streamZip`), `shouldSkipJunk`/`isProtected` di Uploader |
| File lolos staging tapi tak masuk | `git add .` menghormati `.gitignore` repo (batasan diketahui) |
| Push ditolak (workflow) | `workflowError()`; token butuh scope `workflow` |
| Layout/teks tombol | penanda `[UI:...]` |

## Konvensi
- Teks UI & pesan error: Bahasa Indonesia. Kode & komentar teknis: singkat.
- Kelas utilitas `internal`; jangan ubah visibilitas tanpa perlu.
- Jangan commit token/secret. Token disimpan EncryptedSharedPreferences.
- Setiap tambah fitur: tambah baris di tabel Peta file / Gejala di atas bila relevan.
- Status: kode belum pernah dikompilasi lokal; andalkan log Actions.
