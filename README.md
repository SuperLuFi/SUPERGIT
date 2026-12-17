# SUPERGIT

**ZIP · SYNC · COMMIT** — Android app for uploading ZIP archives, folders, or selected files to GitHub.

## Features (v1.1.0 — paritas fitur dengan Zip2Git)
- Uji token (menampilkan akun + scope) dan muat daftar repo; pilih branch dari daftar
- Input repo berupa `owner/name` atau URL GitHub (termasuk `/tree/branch`), validasi format token
- **Bandingkan & Pratinjau** sebelum push: file baru / diubah / dihapus / tidak berubah
- Peringatan scope `workflow` bila sumber berisi `.github/workflows`
- Mirror Sync + opsi **Lindungi file penting** (README, LICENSE, .github/, .gitignore)
- Deteksi "repository berubah saat sinkronisasi" (tidak ada yang tertimpa)
- Progres per tahap + tombol **Batalkan**
- Hasil: salin / bagikan / buka commit, tombol **Sinkron Lagi**
- Riwayat 10 push terakhir
- Dialog error spesifik (token, izin push, rate limit, repo/branch tidak ditemukan, ZIP tidak aman, memori, batas 50.000 file / 500 MB)
- Repo kosong diinisialisasi otomatis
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

Fitur Zip2Git yang sengaja tidak ditiru: iklan AdMob, video reward sebelum push, dan pemeriksaan lisensi Play.

This is a behavioral reconstruction, not the original app developer's exact source.

Baca `AGENTS.md` dulu bila kamu AI/agen kode.
