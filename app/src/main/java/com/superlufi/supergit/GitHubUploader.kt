// FILE: GitHubUploader.kt | ROLE: logika sync. prepare()=clone+bandingkan (tanpa ubah GitHub), push()=commit+push pack. Error -> mapError()
package com.superlufi.supergit

import okhttp3.OkHttpClient
import okhttp3.Request
import org.eclipse.jgit.api.Git
import org.eclipse.jgit.lib.PersonIdent
import org.eclipse.jgit.lib.ProgressMonitor
import org.eclipse.jgit.lib.Repository
import org.eclipse.jgit.transport.RefSpec
import org.eclipse.jgit.transport.URIish
import org.eclipse.jgit.transport.UsernamePasswordCredentialsProvider
import java.io.Closeable
import java.io.File
import java.io.IOException
import java.util.concurrent.TimeUnit

class UploadException(
    message: String,
    val title: String = "Sinkronisasi Gagal",
    cause: Throwable? = null
) : IOException(message, cause)

internal const val MAX_FILES = 50_000
internal const val MAX_TOTAL_BYTES = 500L * 1024L * 1024L

/** Hasil tahap 1 (bandingkan). Menyimpan working tree sementara sampai di-push atau dibuang. */
internal class SyncPlan(
    val repo: String,
    val branch: String,
    val changes: List<FileChange>,
    val unchanged: Int,
    val fileCount: Int,
    val hasWorkflowFiles: Boolean,
    internal val git: Git,
    internal val workDir: File,
    internal val expectedRemoteId: String?
) : Closeable {
    override fun close() {
        try { git.close() } catch (_: Exception) { }
        workDir.deleteRecursively()
    }
}

/**
 * Dua tahap seperti Zip2Git: prepare() = ambil snapshot + bandingkan (tanpa mengubah GitHub),
 * push() = satu commit + push pack. Proses bisa dibatalkan lewat cancel().
 */
internal class GitHubUploader(
    private val token: String,
    private val repo: String,
    private val cacheDir: File
) {
    @Volatile private var cancelled = false
    fun cancel() { cancelled = true }

    private val http = OkHttpClient.Builder()
        .connectTimeout(25, TimeUnit.SECONDS)
        .readTimeout(90, TimeUnit.SECONDS)
        .writeTimeout(90, TimeUnit.SECONDS)
        .callTimeout(3, TimeUnit.MINUTES)
        .build()

    private val remoteUrl = "https://github.com/$repo.git"
    private val credentials = UsernamePasswordCredentialsProvider("x-access-token", token)

    private val monitor = object : ProgressMonitor {
        override fun start(totalTasks: Int) {}
        override fun beginTask(title: String?, totalWork: Int) {}
        override fun update(completed: Int) {}
        override fun endTask() {}
        override fun isCancelled(): Boolean = cancelled
        override fun showDuration(enabled: Boolean) {}
    }

    private fun checkCancelled() {
        if (cancelled) throw UploadException("Sinkronisasi dibatalkan oleh pengguna", "Dibatalkan")
    }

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
                throw when (response.code) {
                    401 -> UploadException("Token GitHub ditolak. Pastikan token aktif dan punya izin repository.", "Token Ditolak")
                    403 -> if (response.header("x-ratelimit-remaining") == "0" || body.contains("rate limit", true))
                        UploadException("Rate limit GitHub tercapai. Tunggu sebentar atau gunakan token dengan kuota tersedia.", "Rate Limit")
                    else UploadException("Token tidak memiliki izin untuk repository ini", "Izin Ditolak")
                    404 -> UploadException(
                        "Repository tidak ditemukan. Periksa URL dan branch. Untuk repo private pastikan token punya akses repository.",
                        "Repository atau Branch Tidak Ditemukan"
                    )
                    else -> UploadException("GitHub ${response.code}: $body")
                }
            }
            val json = org.json.JSONObject(body)
            val canPush = json.optJSONObject("permissions")?.optBoolean("push", true) ?: true
            if (!canPush) throw UploadException(
                "Token tidak punya izin push ke repository ini. Gunakan token dengan scope \"repo\" atau Contents: write.",
                "Izin Push Diperlukan"
            )
            return RepoInfo(json.optString("default_branch", "main").ifBlank { "main" })
        }
    }

    private fun safeRelativePath(raw: String): String {
        val normalized = raw.replace('\\', '/').trim()
        if (normalized.startsWith('/') || normalized.matches(Regex("^[A-Za-z]:/.*"))) {
            throw UploadException("Path absolut tidak diizinkan: $raw", "ZIP Tidak Aman")
        }
        val parts = normalized.split('/').filter { it.isNotEmpty() }
        if (parts.isEmpty() || parts.any { it == ".." || it == "." }) {
            throw UploadException("Path file tidak aman: $raw", "ZIP Tidak Aman")
        }
        val clean = parts.joinToString("/")
        if (clean == ".git" || clean.startsWith(".git/")) {
            throw UploadException("Sumber tidak boleh menimpa metadata .git", "ZIP Tidak Aman")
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

    /** README, LICENSE, .github/, .gitignore di root target tidak dihapus oleh Mirror Sync (opsional). */
    private fun isProtected(relativeToTarget: String): Boolean {
        val lower = relativeToTarget.lowercase()
        return lower.startsWith("readme") || lower.startsWith("license") ||
            lower.startsWith("licence") || lower.startsWith(".github/") || lower == ".gitignore"
    }

    private fun listWorkingFiles(root: File): List<File> =
        root.walkTopDown().filter { it.isFile && !it.relativeTo(root).invariantSeparatorsPath.startsWith(".git/") }.toList()

    fun prepare(
        branch: String,
        targetFolder: String,
        mirrorSync: Boolean,
        keepProtected: Boolean,
        excludeJunkFiles: Boolean,
        progress: (SyncStep, String) -> Unit,
        produce: ((String, ByteArray) -> Unit) -> Unit
    ): SyncPlan {
        val workDir = File(cacheDir, "supergit-work-${System.currentTimeMillis()}")
        if (!workDir.mkdirs()) throw UploadException("Tidak bisa membuat folder kerja sementara")
        var git: Git? = null
        try {
            progress(SyncStep.CHECK, "Memeriksa repository & izin...")
            val info = getRepoInfo()
            checkCancelled()
            val targetBranch = branch.trim().ifBlank { info.defaultBranch }
            if (!Repository.isValidRefName("refs/heads/$targetBranch")) {
                throw UploadException("Nama branch tidak valid: $targetBranch", "Branch Tidak Valid")
            }
            progress(SyncStep.CHECK, "Memeriksa branch \"$targetBranch\"...")
            val refs = Git.lsRemoteRepository()
                .setRemote(remoteUrl).setHeads(true).setCredentialsProvider(credentials).call()
            val targetRef = refs.firstOrNull { it.name == "refs/heads/$targetBranch" }
            val targetExists = targetRef != null
            checkCancelled()

            progress(SyncStep.FETCH, "Mengambil snapshot branch...")
            if (refs.isEmpty()) {
                progress(SyncStep.FETCH, "Repository baru terdeteksi. Akan diinisialisasi saat sinkronisasi.")
                git = Git.init().setDirectory(workDir).setInitialBranch(targetBranch).call()
                git.remoteAdd().setName("origin").setUri(URIish(remoteUrl)).call()
            } else {
                val checkoutBranch = if (targetExists) targetBranch else info.defaultBranch
                git = Git.cloneRepository()
                    .setURI(remoteUrl).setDirectory(workDir).setBranch(checkoutBranch)
                    .setBranchesToClone(listOf("refs/heads/$checkoutBranch"))
                    .setCloneAllBranches(false).setDepth(1)
                    .setProgressMonitor(monitor)
                    .setCredentialsProvider(credentials).call()
                if (!targetExists && targetBranch != checkoutBranch) {
                    progress(SyncStep.FETCH, "Membuat branch \"$targetBranch\"...")
                    git.checkout().setCreateBranch(true).setName(targetBranch)
                        .setStartPoint("origin/$checkoutBranch").call()
                }
            }
            checkCancelled()

            val folder = targetFolder.trim().trim('/').replace('\\', '/')
            if (folder.split('/').any { it == ".." || it == "." }) {
                throw UploadException("Folder tujuan tidak valid", "Folder Tidak Valid")
            }
            val prefix = if (folder.isBlank()) "" else "$folder/"
            val incoming = linkedSetOf<String>()
            var totalBytes = 0L
            var fileCount = 0
            val canonicalRoot = workDir.canonicalFile

            progress(SyncStep.READ, "Mengekstrak file...")
            val addFile: (String, ByteArray) -> Unit = { rawPath, bytes ->
                checkCancelled()
                val safe = safeRelativePath(rawPath)
                val fullPath = safeRelativePath(prefix + safe)
                if (!excludeJunkFiles || !shouldSkipJunk(fullPath)) {
                    totalBytes += bytes.size
                    if (totalBytes > MAX_TOTAL_BYTES) throw UploadException("Ukuran total melebihi batas 500 MB.", "Terlalu Besar")
                    if (fileCount >= MAX_FILES) throw UploadException("Jumlah file melebihi batas $MAX_FILES file.", "Terlalu Banyak File")
                    val out = File(workDir, fullPath)
                    if (!out.canonicalPath.startsWith(canonicalRoot.path + File.separator)) {
                        throw UploadException("Path keluar dari folder kerja: $rawPath", "ZIP Tidak Aman")
                    }
                    out.parentFile?.mkdirs()
                    out.outputStream().use { it.write(bytes) }
                    incoming += fullPath
                    fileCount++
                    if (fileCount == 1 || fileCount % 100 == 0) progress(SyncStep.READ, "File diproses: $fileCount")
                }
            }
            try {
                produce(addFile)
            } catch (oom: OutOfMemoryError) {
                throw UploadException(
                    "Memori perangkat habis saat memproses file. Tutup aplikasi lain atau unggah file lebih sedikit/lebih kecil.",
                    "Memori Tidak Cukup"
                )
            }
            if (fileCount == 0) throw UploadException(
                "Sumber tidak berisi file yang valid (hanya folder kosong atau file sistem yang diabaikan).",
                "Tidak Ada File"
            )

            progress(SyncStep.COMPARE, "Membandingkan dengan repository...")
            if (mirrorSync) {
                listWorkingFiles(workDir).forEach { file ->
                    val relative = file.relativeTo(workDir).invariantSeparatorsPath
                    val insideTarget = prefix.isBlank() || relative.startsWith(prefix)
                    if (insideTarget && relative !in incoming &&
                        !(keepProtected && isProtected(relative.removePrefix(prefix)))
                    ) file.delete()
                }
            }
            val repoGit: Git = git ?: throw UploadException("Git repository lokal tidak tersedia")
            repoGit.add().addFilepattern(".").call()
            val missing = repoGit.status().call().missing.toList()
            if (missing.isNotEmpty()) {
                val rm = repoGit.rm()
                missing.forEach { rm.addFilepattern(it) }
                rm.call()
            }
            val status = repoGit.status().call()
            val changes = (status.added.map { FileChange(it, ChangeStatus.ADDED) } +
                status.changed.map { FileChange(it, ChangeStatus.MODIFIED) } +
                status.removed.map { FileChange(it, ChangeStatus.DELETED) }).sortedBy { it.path }
            val unchanged = (incoming.size - changes.count { it.status != ChangeStatus.DELETED }).coerceAtLeast(0)
            val hasWorkflow = incoming.any { it.startsWith(".github/workflows/") }

            val plan = SyncPlan(
                repo, targetBranch, changes, unchanged, fileCount, hasWorkflow,
                repoGit, workDir, targetRef?.objectId?.name
            )
            git = null // kepemilikan pindah ke plan
            return plan
        } catch (e: Throwable) {
            try { git?.close() } catch (_: Exception) { }
            workDir.deleteRecursively()
            throw mapError(e)
        }
    }

    fun push(plan: SyncPlan, message: String, progress: (SyncStep, String) -> Unit): PushResult {
        try {
            checkCancelled()
            progress(SyncStep.CHECK, "Memeriksa repository...")
            val current = Git.lsRemoteRepository()
                .setRemote(remoteUrl).setHeads(true).setCredentialsProvider(credentials).call()
                .firstOrNull { it.name == "refs/heads/${plan.branch}" }?.objectId?.name
            if (current != plan.expectedRemoteId) {
                throw UploadException(
                    "Repository berubah saat sinkronisasi. Tidak ada yang dikirim. Silakan bandingkan ulang.",
                    "Repository Berubah"
                )
            }
            checkCancelled()

            progress(SyncStep.COMMIT, "Membuat commit...")
            val identity = PersonIdent(COMMIT_AUTHOR_NAME, COMMIT_AUTHOR_EMAIL) // lihat Identity.kt
            val commit = plan.git.commit()
                .setMessage(message.trim().ifBlank { "Update from SUPERGIT" })
                .setAuthor(identity).setCommitter(identity).call()
            checkCancelled()

            progress(SyncStep.PUSH, "Mengirim pack ke GitHub...")
            val results = plan.git.push()
                .setRemote("origin")
                .setRefSpecs(RefSpec("refs/heads/${plan.branch}:refs/heads/${plan.branch}"))
                .setProgressMonitor(monitor)
                .setCredentialsProvider(credentials)
                .setAtomic(false).call()
            val rejected = results.flatMap { it.remoteUpdates }.filter {
                val s = it.status.name
                s.contains("REJECTED") || s.contains("NON_EXISTING") || s.contains("NOT_ATTEMPTED")
            }
            if (rejected.isNotEmpty()) {
                val detail = rejected.joinToString { "${it.remoteName}: ${it.status}${it.message?.let { m -> " ($m)" } ?: ""}" }
                if (detail.contains("workflow", true)) throw workflowError()
                if (rejected.any { it.status.name == "REJECTED_REMOTE_CHANGED" || it.status.name == "REJECTED_NONFASTFORWARD" }) {
                    throw UploadException(
                        "Commit baru masuk ke branch remote saat sinkronisasi. Tidak ada file yang ditimpa. Silakan sinkronkan ulang.",
                        "Repository Berubah"
                    )
                }
                throw UploadException("Remote menolak update branch ($detail)", "Push Ditolak")
            }
            progress(SyncStep.DONE, "Berhasil.")
            return PushResult(commit.name, "https://github.com/${plan.repo}/commit/${commit.name}", plan.fileCount)
        } catch (e: Throwable) {
            throw mapError(e)
        } finally {
            plan.close()
        }
    }

    private fun workflowError() = UploadException(
        "GitHub memblokir push karena proyek berisi file .github/workflows. " +
            "Edit Personal Access Token di GitHub dan centang scope \"workflow\".",
        "Izin Workflow Diperlukan"
    )

    private fun mapError(e: Throwable): UploadException {
        if (cancelled) return UploadException("Sinkronisasi dibatalkan oleh pengguna", "Dibatalkan")
        if (e is UploadException) return e
        if (e is OutOfMemoryError) return UploadException(
            "Memori perangkat habis. Tutup aplikasi lain atau unggah file lebih sedikit.", "Memori Tidak Cukup"
        )
        val msg = e.message ?: e.javaClass.simpleName
        return when {
            msg.contains("workflow", true) -> workflowError()
            msg.contains("rate limit", true) -> UploadException(
                "Rate limit GitHub tercapai. Tunggu sebentar atau gunakan token dengan kuota tersedia.", "Rate Limit", e
            )
            msg.contains("not authorized", true) || msg.contains("401") -> UploadException(
                "Token GitHub ditolak. Pastikan token aktif dan punya izin repository.", "Token Ditolak", e
            )
            msg.contains("403") || msg.contains("Permission denied", true) -> UploadException(
                "Token tidak punya izin push ke repository ini. Gunakan scope \"repo\" atau Contents: write.", "Izin Push Diperlukan", e
            )
            msg.contains("not found", true) || msg.contains("404") -> UploadException(
                "Repository atau branch tidak ditemukan di GitHub. Periksa URL dan nama branch.", "Repository atau Branch Tidak Ditemukan", e
            )
            else -> UploadException("Sinkronisasi gagal: $msg", cause = e)
        }
    }
}
