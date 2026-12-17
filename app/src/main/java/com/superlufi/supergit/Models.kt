// FILE: Models.kt | ROLE: enum SyncStep/ChangeStatus, data class hasil, RecentPushStore (riwayat di SharedPreferences)
package com.superlufi.supergit

import org.json.JSONArray
import org.json.JSONObject

internal enum class SyncStep(val label: String) {
    CHECK("Memeriksa repository & izin"),
    FETCH("Mengambil snapshot branch"),
    READ("Membaca & mengekstrak sumber"),
    COMPARE("Membandingkan dengan repository"),
    COMMIT("Membuat commit"),
    PUSH("Mengirim pack ke GitHub"),
    DONE("Selesai")
}

internal enum class ChangeStatus { ADDED, MODIFIED, DELETED }

internal data class FileChange(val path: String, val status: ChangeStatus)

internal data class PushResult(val commitSha: String, val url: String, val filesSynchronized: Int)

internal data class RecentPush(
    val repo: String,
    val branch: String,
    val sha: String,
    val url: String,
    val files: Int,
    val time: Long
)

internal object RecentPushStore {
    private const val KEY = "recent_pushes"
    private const val MAX = 10

    fun load(prefs: android.content.SharedPreferences): List<RecentPush> = runCatching {
        val arr = JSONArray(prefs.getString(KEY, "[]"))
        (0 until arr.length()).map { i ->
            val o = arr.getJSONObject(i)
            RecentPush(
                o.getString("repo"), o.optString("branch"), o.optString("sha"),
                o.getString("url"), o.optInt("files"), o.optLong("time")
            )
        }
    }.getOrDefault(emptyList())

    fun add(prefs: android.content.SharedPreferences, item: RecentPush): List<RecentPush> {
        val list = (listOf(item) + load(prefs)).take(MAX)
        save(prefs, list)
        return list
    }

    fun clear(prefs: android.content.SharedPreferences) = prefs.edit().remove(KEY).apply()

    private fun save(prefs: android.content.SharedPreferences, list: List<RecentPush>) {
        val arr = JSONArray()
        list.forEach {
            arr.put(JSONObject().put("repo", it.repo).put("branch", it.branch).put("sha", it.sha)
                .put("url", it.url).put("files", it.files).put("time", it.time))
        }
        prefs.edit().putString(KEY, arr.toString()).apply()
    }
}
