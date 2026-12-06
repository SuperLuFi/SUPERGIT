package com.example.zip2repo

import android.util.Base64
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import org.json.JSONArray
import org.json.JSONObject
import java.io.IOException
import java.util.concurrent.TimeUnit

class ApiException(val code: Int, message: String) : IOException(message)

/**
 * Upload banyak file sebagai SATU commit lewat GitHub Git Data API.
 * File dibaca & di-upload satu per satu (hemat memori).
 */
class GitHubUploader(private val token: String, private val repo: String) {

    companion object {
        const val MAX_FILES = 50_000
        const val MAX_TOTAL_BYTES = 500L * 1024 * 1024
    }

    private val client = OkHttpClient.Builder()
        .connectTimeout(30, TimeUnit.SECONDS)
        .readTimeout(120, TimeUnit.SECONDS)
        .writeTimeout(120, TimeUnit.SECONDS)
        .build()

    private fun call(method: String, path: String, body: JSONObject? = null): JSONObject {
        val requestBody = when {
            body != null -> body.toString().toRequestBody("application/json".toMediaType())
            method == "GET" -> null
            else -> "".toRequestBody()
        }
        val request = Request.Builder()
            .url("https://api.github.com/repos/$repo$path")
            .header("Authorization", "Bearer $token")
            .header("Accept", "application/vnd.github+json")
            .header("X-GitHub-Api-Version", "2022-11-28")
            .method(method, requestBody)
            .build()
        client.newCall(request).execute().use { resp ->
            val text = resp.body?.string().orEmpty()
            if (!resp.isSuccessful) {
                val msg = try { JSONObject(text).optString("message", text) } catch (e: Exception) { text }
                val friendly = if (resp.code == 401) "Token GitHub tidak valid" else msg
                throw ApiException(resp.code, "GitHub ${resp.code}: $friendly")
            }
            return if (text.isBlank()) JSONObject() else JSONObject(text)
        }
    }

    /** Sha ujung branch, atau null kalau branch belum ada / repo kosong. */
    private fun refSha(branch: String): String? = try {
        call("GET", "/git/ref/heads/$branch").getJSONObject("object").getString("sha")
    } catch (e: ApiException) {
        if (e.code == 404 || e.code == 409) null else throw e
    }

    private fun uploadBlob(data: ByteArray): String {
        val body = JSONObject()
            .put("content", Base64.encodeToString(data, Base64.NO_WRAP))
            .put("encoding", "base64")
        var last: Exception? = null
        repeat(3) { attempt ->
            try {
                return call("POST", "/git/blobs", body).getString("sha")
            } catch (e: ApiException) {
                val retryable = e.code >= 500 || e.code == 403 || e.code == 429
                if (!retryable) throw e
                last = e
            } catch (e: IOException) {
                last = e
            }
            Thread.sleep(1500L * (attempt + 1))
        }
        throw IOException("Gagal upload file setelah 3 percobaan: ${last?.message}")
    }

    /**
     * @param branch kosong = branch default. Kalau belum ada, dibuat baru dari branch default.
     * @param targetFolder folder tujuan di repo (opsional).
     * @param produce memanggil `add(path, isi)` untuk setiap file.
     */
    fun upload(
        message: String,
        branch: String,
        targetFolder: String,
        log: (String) -> Unit,
        produce: ((String, ByteArray) -> Unit) -> Unit
    ): String {
        log("Memeriksa repo & izin...")
        val info = call("GET", "")
        val canPush = info.optJSONObject("permissions")?.optBoolean("push", true) ?: true
        if (!canPush) throw IOException("Token tidak punya izin push ke repo ini")

        val defaultBranch = info.getString("default_branch")
        val target = branch.trim().ifEmpty { defaultBranch }

        var baseSha = refSha(defaultBranch)
        if (baseSha == null) {
            log("Repo kosong, membuat README awal...")
            call(
                "PUT", "/contents/README.md",
                JSONObject()
                    .put("message", "Initial commit")
                    .put(
                        "content",
                        Base64.encodeToString("# ${repo.substringAfter('/')}\n".toByteArray(), Base64.NO_WRAP)
                    )
            )
            baseSha = refSha(defaultBranch) ?: throw IOException("Gagal menginisialisasi repo kosong")
        }

        var headSha = refSha(target)
        val isNewBranch = headSha == null
        if (isNewBranch) {
            log("Branch '$target' belum ada, akan dibuat dari '$defaultBranch'")
            headSha = baseSha
        }
        val parent: String = headSha!!
        val baseTree = call("GET", "/git/commits/$parent").getJSONObject("tree").getString("sha")

        val folder = targetFolder.trim().trim('/')
        val prefix = if (folder.isEmpty()) "" else "$folder/"
        val entries = LinkedHashMap<String, JSONObject>()
        var total = 0L

        val add: (String, ByteArray) -> Unit = add@{ rawPath, data ->
            val clean = rawPath.trim().trim('/')
            if (clean.isEmpty()) return@add
            if (entries.size >= MAX_FILES) throw IOException("Jumlah file melebihi batas $MAX_FILES")
            total += data.size
            if (total > MAX_TOTAL_BYTES) throw IOException("Total ukuran melebihi batas 500MB")
            val path = prefix + clean
            log("Upload ${entries.size + 1}: $path")
            entries[path] = JSONObject()
                .put("path", path)
                .put("mode", "100644")
                .put("type", "blob")
                .put("sha", uploadBlob(data))
        }
        produce(add)
        if (entries.isEmpty()) throw IOException("Tidak ada file yang bisa dibaca")

        log("Membuat commit...")
        val tree = JSONArray()
        entries.values.forEach { tree.put(it) }
        val newTree = call(
            "POST", "/git/trees",
            JSONObject().put("base_tree", baseTree).put("tree", tree)
        )
        val commit = call(
            "POST", "/git/commits",
            JSONObject()
                .put("message", message)
                .put("tree", newTree.getString("sha"))
                .put("parents", JSONArray().put(parent))
        )
        val commitSha = commit.getString("sha")
        if (isNewBranch) {
            call("POST", "/git/refs", JSONObject().put("ref", "refs/heads/$target").put("sha", commitSha))
        } else {
            call("PATCH", "/git/refs/heads/$target", JSONObject().put("sha", commitSha))
        }
        return "https://github.com/$repo/commit/$commitSha"
    }
}
