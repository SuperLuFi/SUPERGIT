package com.superlufi.supergit

import okhttp3.OkHttpClient
import okhttp3.Request
import org.json.JSONArray
import java.util.concurrent.TimeUnit

internal data class GitHubRepoOption(
    val fullName: String,
    val isPrivate: Boolean,
    val defaultBranch: String
)

internal object GitHubRepoApi {
    private val client = OkHttpClient.Builder()
        .connectTimeout(20, TimeUnit.SECONDS)
        .readTimeout(30, TimeUnit.SECONDS)
        .build()

    fun listRepositories(token: String): List<GitHubRepoOption> {
        val result = mutableListOf<GitHubRepoOption>()
        var page = 1
        while (page <= 10) {
            val request = Request.Builder()
                .url("https://api.github.com/user/repos?per_page=100&sort=updated&direction=desc&page=$page")
                .header("Authorization", "Bearer $token")
                .header("Accept", "application/vnd.github+json")
                .header("X-GitHub-Api-Version", "2022-11-28")
                .build()
            client.newCall(request).execute().use { response ->
                val body = response.body?.string().orEmpty()
                if (!response.isSuccessful) {
                    val message = when (response.code) {
                        401 -> "Token GitHub tidak valid atau kedaluwarsa"
                        403 -> "Token tidak memiliki izin membaca repository atau terkena rate limit"
                        else -> "GitHub ${response.code}: $body"
                    }
                    throw IllegalStateException(message)
                }
                val array = JSONArray(body)
                for (i in 0 until array.length()) {
                    val item = array.getJSONObject(i)
                    result += GitHubRepoOption(
                        fullName = item.optString("full_name"),
                        isPrivate = item.optBoolean("private"),
                        defaultBranch = item.optString("default_branch", "main").ifBlank { "main" }
                    )
                }
                if (array.length() < 100) return result
            }
            page++
        }
        return result
    }
}
