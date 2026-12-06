package com.superlufi.supergit

import okhttp3.OkHttpClient
import okhttp3.Request
import org.eclipse.jgit.api.Git
import org.eclipse.jgit.lib.PersonIdent
import org.eclipse.jgit.lib.Repository
import org.eclipse.jgit.transport.RefSpec
import org.eclipse.jgit.transport.URIish
import org.eclipse.jgit.transport.UsernamePasswordCredentialsProvider
import java.io.File
import java.io.IOException
import java.util.concurrent.TimeUnit

class UploadException(message: String, cause: Throwable? = null) : IOException(message, cause)

/**
 * Upload ZIP/folder contents with JGit's Git smart-HTTP transport.
 * Files are written to a temporary working tree, staged locally, committed once,
 * and pushed as a Git pack instead of REST /git/blobs requests per file.
 */
class GitHubUploader(
    private val token: String,
    private val repo: String,
    private val cacheDir: File
) {
    private val http = OkHttpClient.Builder()
        .connectTimeout(25, TimeUnit.SECONDS)
        .readTimeout(90, TimeUnit.SECONDS)
        .writeTimeout(90, TimeUnit.SECONDS)
        .callTimeout(3, TimeUnit.MINUTES)
        .build()

    private val remoteUrl = "https://github.com/$repo.git"
    private val credentials = UsernamePasswordCredentialsProvider("x-access-token", token)

    private data class RepoInfo(val defaultBranch: String)

    private fun getRepoInfo(): RepoInfo {
        val request = Request.Builder()
            .url("https://api.github.com/repos/$repo")
            .header("Authorization", "Bearer $token")
            .header("Accept", "application/vnd.github+json")
            .header("X-GitHub-Api-Version", "2022-11-28")
            .build()
        http.newCall(request).execute().use { response ->
            val body = response.body?.string().orEmpty()
            if (!response.isSuccessful) {
                val reason = when (response.code) {
                    401 -> "Token GitHub tidak valid atau kedaluwarsa"
                    403 -> "Token tidak memiliki izin atau terkena rate limit"
                    404 -> "Repository tidak ditemukan atau tidak dapat diakses"
                    else -> "GitHub ${response.code}: $body"
                }
                throw UploadException(reason)
            }
            val json = org.json.JSONObject(body)
            val canPush = json.optJSONObject("permissions")?.optBoolean("push", true) ?: true
            if (!canPush) throw UploadException("Token tidak memiliki izin push ke repository ini")
            return RepoInfo(json.optString("default_branch", "main").ifBlank { "main" })
        }
    }

    private fun safeRelativePath(raw: String): String {
        val normalized = raw.replace('\\', '/').trim()
        if (normalized.startsWith('/') || normalized.matches(Regex("^[A-Za-z]:/.*"))) {
            throw UploadException("Path absolut tidak diizinkan: $raw")
        }
        val parts = normalized.split('/').filter { it.isNotEmpty() }
        if (parts.isEmpty() || parts.any { it == ".." || it == "." }) {
            throw UploadException("Path file tidak aman: $raw")
        }
        val clean = parts.joinToString("/")
        if (clean == ".git" || clean.startsWith(".git/")) {
            throw UploadException("ZIP tidak boleh menimpa metadata .git")
        }
        return clean
    }

    private fun shouldSkipJunk(path: String): Boolean {
        val parts = path.split('/')
        val name = parts.lastOrNull().orEmpty()
        val junkNames = setOf(".DS_Store", "Thumbs.db", "desktop.ini", "ehthumbs.db")
        val junkDirs = setOf("__MACOSX", ".gradle", "node_modules", "build")
        return name in junkNames || name.startsWith("._") || parts.any { it in junkDirs }
    }

    private fun deleteRecursively(file: File) {
        if (file.isDirectory) file.listFiles()?.forEach(::deleteRecursively)
        file.delete()
    }

    private fun listWorkingFiles(root: File): List<File> =
        root.walkTopDown().filter { it.isFile && !it.relativeTo(root).path.startsWith(".git${File.separator}") }.toList()

    /**
     * @param produce emits (relative path, bytes). The producer should stream the selected ZIP/folder.
     */
    fun upload(
        message: String,
        branch: String,
        targetFolder: String,
        mirrorSync: Boolean,
        excludeJunkFiles: Boolean,
        log: (String) -> Unit,
        produce: ((String, ByteArray) -> Unit) -> Unit
    ): String {
        val info = getRepoInfo()
        val targetBranch = branch.trim().ifBlank { info.defaultBranch }
        if (!Repository.isValidRefName("refs/heads/$targetBranch")) {
            throw UploadException("Nama branch tidak valid")
        }

        val workDir = File(cacheDir, "supergit-work-${System.currentTimeMillis()}")
        if (!workDir.mkdirs()) throw UploadException("Tidak bisa membuat folder kerja sementara")
        var git: Git? = null

        try {
            log("Memeriksa branch dan repository...")
            val refs = Git.lsRemoteRepository()
                .setRemote(remoteUrl)
                .setHeads(true)
                .setCredentialsProvider(credentials)
                .call()
            val targetExists = refs.any { it.name == "refs/heads/$targetBranch" }
            val defaultExists = refs.any { it.name == "refs/heads/${info.defaultBranch}" }

            if (refs.isEmpty()) {
                log("Repository kosong. Membuat Git repository lokal...")
                git = Git.init().setDirectory(workDir).setInitialBranch(targetBranch).call()
                git.remoteAdd().setName("origin").setUri(URIish(remoteUrl)).call()
            } else {
                val checkoutBranch = if (targetExists) targetBranch else info.defaultBranch
                log("Mengambil branch '$checkoutBranch'...")
                git = Git.cloneRepository()
                    .setURI(remoteUrl)
                    .setDirectory(workDir)
                    .setBranch(checkoutBranch)
                    .setBranchesToClone(listOf("refs/heads/$checkoutBranch"))
                    .setCloneAllBranches(false)
                    .setDepth(1)
                    .setCredentialsProvider(credentials)
                    .call()
                if (!targetExists && targetBranch != checkoutBranch) {
                    log("Membuat branch '$targetBranch'...")
                    git.checkout().setCreateBranch(true).setName(targetBranch)
                        .setStartPoint("origin/$checkoutBranch").call()
                }
            }

            val folder = targetFolder.trim().trim('/').replace('\\', '/')
            if (folder.split('/').any { it == ".." || it == "." }) throw UploadException("Folder tujuan tidak valid")
            val prefix = if (folder.isBlank()) "" else "$folder/"
            val incoming = linkedSetOf<String>()
            var totalBytes = 0L
            var fileCount = 0

            log("Mengekstrak file ke working tree...")
            val addFile: (String, ByteArray) -> Unit = { rawPath, bytes ->
                val safe = safeRelativePath(rawPath)
                val fullPath = safeRelativePath(prefix + safe)
                if (!excludeJunkFiles || !shouldSkipJunk(fullPath)) {
                    totalBytes += bytes.size
                    if (totalBytes > 1024L * 1024L * 1024L) throw UploadException("Ukuran total ZIP melebihi batas 1 GB")
                    if (fileCount >= 100_000) throw UploadException("Jumlah file melebihi batas 100.000")
                    val out = File(workDir, fullPath)
                    val canonicalRoot = workDir.canonicalFile
                    if (!out.canonicalPath.startsWith(canonicalRoot.path + File.separator)) {
                        throw UploadException("Path keluar dari folder kerja: $rawPath")
                    }
                    out.parentFile?.mkdirs()
                    out.outputStream().use { it.write(bytes) }
                    incoming += fullPath
                    fileCount++
                    if (fileCount == 1 || fileCount % 100 == 0) log("File diproses: $fileCount")
                }
            }
            produce(addFile)
            if (fileCount == 0) throw UploadException("Tidak ada file yang dapat diunggah")

            if (mirrorSync) {
                log("Mode mirror aktif: menghapus file repo yang tidak ada di ZIP...")
                val toDelete = listWorkingFiles(workDir).filter { file ->
                    val relative = file.relativeTo(workDir).invariantSeparatorsPath
                    val insideTarget = prefix.isBlank() || relative.startsWith(prefix)
                    insideTarget && relative !in incoming
                }
                toDelete.forEach { file ->
                    file.delete()
                    log("Hapus: ${file.relativeTo(workDir).invariantSeparatorsPath}")
                }
            }

            log("Menyusun perubahan Git...")
            val repoGit: Git = git ?: throw UploadException("Git repository lokal tidak tersedia")
            repoGit.add().addFilepattern(".").call()
            val status = repoGit.status().call()
            val missingFiles = status.missing.toList()
            if (missingFiles.isNotEmpty()) {
                val rm = repoGit.rm()
                missingFiles.forEach { path -> rm.addFilepattern(path) }
                rm.call()
            }
            val afterStage = repoGit.status().call()
            if (afterStage.isClean) {
                log("Tidak ada perubahan. Repository sudah sama dengan ZIP.")
                return "https://github.com/$repo/tree/$targetBranch"
            }

            log("Membuat satu commit untuk seluruh perubahan...")
            val identity = PersonIdent("SUPERGIT", "supergit@users.noreply.github.com")
            val commit = repoGit.commit()
                .setMessage(message.trim().ifBlank { "Update from SUPERGIT" })
                .setAuthor(identity)
                .setCommitter(identity)
                .call()

            log("Mengirim Git pack ke GitHub...")
            val results = repoGit.push()
                .setRemote("origin")
                .setRefSpecs(RefSpec("refs/heads/$targetBranch:refs/heads/$targetBranch"))
                .setCredentialsProvider(credentials)
                .setAtomic(false)
                .call()
            val pushResult = results.firstOrNull()
            val rejected = pushResult?.remoteUpdates?.filter {
                it.status.name.contains("REJECTED") || it.status.name.contains("NON_EXISTING") || it.status.name.contains("NOT_ATTEMPTED")
            }.orEmpty()
            if (rejected.isNotEmpty()) {
                throw UploadException("Push ditolak GitHub: ${rejected.joinToString { "${it.remoteName}: ${it.status}" }}")
            }

            log("Berhasil: $fileCount file, ${totalBytes / 1024} KB sebelum kompresi Git.")
            return "https://github.com/$repo/commit/${commit.name}"
        } catch (e: UploadException) {
            throw e
        } catch (e: Exception) {
            val detail = e.message ?: e.javaClass.simpleName
            throw UploadException("Sinkronisasi gagal: $detail", e)
        } finally {
            try { git?.close() } catch (_: Exception) { }
            deleteRecursively(workDir)
        }
    }
}
