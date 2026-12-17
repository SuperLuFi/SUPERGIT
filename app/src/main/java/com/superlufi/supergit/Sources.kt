// FILE: Sources.kt | ROLE: baca sumber (ZIP/folder/file), validasi path ZIP (anti zip-slip), parseRepoInput()
package com.superlufi.supergit

import android.content.Context
import android.net.Uri
import android.provider.DocumentsContract
import android.provider.OpenableColumns
import java.util.zip.ZipInputStream

internal sealed class UploadSource {
    data class Zip(val uri: Uri) : UploadSource()
    data class Folder(val uri: Uri) : UploadSource()
    data class Files(val uris: List<Uri>) : UploadSource()
}

internal fun displayName(context: Context, uri: Uri): String =
    context.contentResolver.query(uri, null, null, null, null)?.use { cursor ->
        val index = cursor.getColumnIndex(OpenableColumns.DISPLAY_NAME)
        if (index >= 0 && cursor.moveToFirst()) cursor.getString(index) else null
    } ?: "File dipilih"

/** Menerima owner/name, URL github.com, atau URL dengan /tree/... dan mengembalikan owner/name + branch (jika ada). */
internal fun parseRepoInput(input: String): Pair<String, String?> {
    var s = input.trim().removeSuffix("/")
        .removePrefix("https://").removePrefix("http://").removePrefix("www.").removePrefix("github.com/")
    var branch: String? = null
    val parts = s.split('/').filter { it.isNotEmpty() }.toMutableList()
    if (parts.size >= 4 && parts[2] == "tree") branch = parts.subList(3, parts.size).joinToString("/")
    s = parts.take(2).joinToString("/").removeSuffix(".git")
    return s to branch
}

internal fun isValidRepo(repo: String): Boolean =
    Regex("^[A-Za-z0-9_.-]+/[A-Za-z0-9_.-]+$").matches(repo)

private fun validEntry(name: String): Boolean {
    val clean = name.replace('\\', '/').trimStart('/')
    return clean.isNotBlank() && clean != ".git" && !clean.startsWith(".git/")
}

private fun checkEntryPath(raw: String) {
    val n = raw.replace('\\', '/')
    if (n.startsWith("/") || n.matches(Regex("^[A-Za-z]:/.*"))) {
        throw UploadException("ZIP berisi path absolut yang tidak valid: \"$raw\"", "ZIP Tidak Aman")
    }
    if (n.split('/').any { it == ".." }) {
        throw UploadException("ZIP berisi path traversal (../) dan diblokir demi keamanan.", "ZIP Tidak Aman")
    }
}

private fun isZip(context: Context, uri: Uri): Boolean {
    val head = ByteArray(4)
    val n = context.contentResolver.openInputStream(uri)?.use { it.read(head) }
        ?: throw UploadException("Tidak dapat membuka file ZIP yang dipilih.", "ZIP Tidak Dapat Dibuka")
    if (n <= 0) throw UploadException("File yang dipilih kosong (0 byte) atau tidak dapat dibaca.", "File Kosong")
    return n >= 2 && head[0] == 'P'.code.toByte() && head[1] == 'K'.code.toByte()
}

private fun zipRoot(context: Context, uri: Uri): String? {
    var common: String? = null
    context.contentResolver.openInputStream(uri)?.use { raw ->
        ZipInputStream(raw).use { zip ->
            while (true) {
                val entry = zip.nextEntry ?: break
                val name = entry.name.replace('\\', '/').trimStart('/')
                if (!entry.isDirectory && validEntry(name)) {
                    val first = name.substringBefore('/', "")
                    if (first.isEmpty()) return null
                    if (common == null) common = first else if (common != first) return null
                }
            }
        }
    }
    return common
}

internal fun streamZip(context: Context, uri: Uri, stripRoot: Boolean, emit: (String, ByteArray) -> Unit) {
    if (!isZip(context, uri)) {
        throw UploadException("File yang dipilih bukan ZIP yang valid (RAR, 7z, dan non-ZIP tidak didukung).", "Bukan File ZIP")
    }
    val root = if (stripRoot) zipRoot(context, uri) else null
    var total = 0L
    var count = 0
    context.contentResolver.openInputStream(uri)?.use { raw ->
        ZipInputStream(raw).use { zip ->
            while (true) {
                val entry = zip.nextEntry ?: break
                if (!entry.isDirectory) checkEntryPath(entry.name)
                val name = entry.name.replace('\\', '/').trimStart('/')
                if (!entry.isDirectory && validEntry(name)) {
                    val relative = if (root != null) name.removePrefix("$root/") else name
                    if (relative.isNotBlank()) {
                        if (++count > MAX_FILES) throw UploadException("ZIP melebihi batas $MAX_FILES file.", "Terlalu Banyak File")
                        val bytes = zip.readBytes()
                        total += bytes.size
                        if (total > MAX_TOTAL_BYTES) throw UploadException("Ukuran ZIP setelah diekstrak melebihi batas 500 MB.", "ZIP Terlalu Besar")
                        emit(relative, bytes)
                    }
                }
                zip.closeEntry()
            }
        }
    } ?: throw UploadException("Tidak dapat membaca file ZIP.", "ZIP Tidak Dapat Dibuka")
}

internal fun walkFolder(
    context: Context,
    treeUri: Uri,
    documentId: String,
    prefix: String,
    emit: (String, ByteArray) -> Unit
) {
    val childrenUri = DocumentsContract.buildChildDocumentsUriUsingTree(treeUri, documentId)
    val rows = mutableListOf<Triple<String, String, String>>()
    context.contentResolver.query(
        childrenUri,
        arrayOf(
            DocumentsContract.Document.COLUMN_DOCUMENT_ID,
            DocumentsContract.Document.COLUMN_DISPLAY_NAME,
            DocumentsContract.Document.COLUMN_MIME_TYPE
        ), null, null, null
    )?.use { cursor ->
        while (cursor.moveToNext()) rows += Triple(cursor.getString(0), cursor.getString(1), cursor.getString(2))
    }
    rows.forEach { (id, name, mime) ->
        if (name == ".git") return@forEach
        if (mime == DocumentsContract.Document.MIME_TYPE_DIR) {
            walkFolder(context, treeUri, id, "$prefix$name/", emit)
        } else {
            val path = "$prefix$name"
            if (validEntry(path)) {
                val fileUri = DocumentsContract.buildDocumentUriUsingTree(treeUri, id)
                context.contentResolver.openInputStream(fileUri)?.use { input -> emit(path, input.readBytes()) }
            }
        }
    }
}
