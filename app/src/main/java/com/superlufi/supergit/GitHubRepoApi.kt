// FILE: GitHubRepoApi.kt | ROLE: REST API ringan: validateToken(), listRepositories(), listBranches(), isValidTokenFormat()
package com.superlufi.supergit

import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.Response
import org.json.JSONArray
import org.json.JSONObject
import java.util.concurrent.TimeUnit

internal data class GitHubRepoOption(
    val fullName: String,
    val isPrivate: Boolean,
    val defaultBranch: String
)

internal data class GitHubUser(val login: String, val scopes: String)

internal object GitHubRepoApi {
    private val client = OkHttpClient.Builder()
        .connectTimeout(20, TimeUnit.SECONDS)
        .readTimeout(30, TimeUnit.SECONDS)
        .build()

    /** Token PAT hanya boleh berisi karakter ASCII yang dapat dicetak, tanpa spasi. */
    fun isValidTokenFormat(token: String): Boolean = token.isNotEmpty() && token.all { it.code in 0x21..0x7E }

    private fun explain(response: Response, body: String): String = when (response.code) {
        401 -> "Token GitHub tidak valid atau kedaluwarsa"
        403 -> if (response.header("x-ratelimit-remaining") == "0" || body.contains("rate limit", true))
            "Rate limit GitHub tercapai. Tunggu sebentar atau gunakan token dengan kuota tersedia."
        else "Token tidak memiliki izin yang dibutuhkan"
        404 -> "Repository atau branch tidak ditemukan"
        else -> "GitHub ${response.code}: $body"
    }

    private fun <T> get(url: String, token: String, handle: (Response, String) -> T): T {
        val request = Request.Builder()
            .url(url)
            .header("Authorization", "Bearer $token")
            .header("Accept", "application/vnd.github+json")
            .header("X-GitHub-Api-Version", "2022-11-28")
            .build()
        client.newCall(request).execute().use { response ->
            val body = response.body?.string().orEmpty()
            if (!response.isSuccessful) throw IllegalStateException(explain(response, body))
            return handle(response, body)
        }
    }

    /** Uji token: GET /user. Scope classic PAT dikembalikan lewat header X-OAuth-Scopes. */
    fun validateToken(token: String): GitHubUser = get("https://api.github.com/user", token) { response, body ->
        GitHubUser(
            login = JSONObject(body).optString("login"),
            scopes = response.header("X-OAuth-Scopes").orEmpty()
        )
    }

    fun listRepositories(token: String): List<GitHubRepoOption> {
        val result = mutableListOf<GitHubRepoOption>()
        var page = 1
        while (page <= 10) {
            val count = get(
                "https://api.github.com/user/repos?per_page=100&sort=updated&direction=desc&page=$page", token
            ) { _, body ->
                val array = JSONArray(body)
                for (i in 0 until array.length()) {
                    val item = array.getJSONObject(i)
                    result += GitHubRepoOption(
                        fullName = item.optString("full_name"),
                        isPrivate = item.optBoolean("private"),
                        defaultBranch = item.optString("default_branch", "main").ifBlank { "main" }
                    )
                }
                array.length()
            }
            if (count < 100) return result
            page++
        }
        return result
    }

    fun listBranches(token: String, repo: String): List<String> {
        val names = mutableListOf<String>()
        var page = 1
        while (page <= 5) {
            val count = get("https://api.github.com/repos/$repo/branches?per_page=100&page=$page", token) { _, body ->
                val array = JSONArray(body)
                for (i in 0 until array.length()) names += array.getJSONObject(i).optString("name")
                array.length()
            }
            if (count < 100) break
            page++
        }
        return names
    }
}
