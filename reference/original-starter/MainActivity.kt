package com.example.zip2repo

import android.content.Context
import android.net.Uri
import android.os.Bundle
import android.provider.DocumentsContract
import android.provider.OpenableColumns
import androidx.activity.ComponentActivity
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.compose.setContent
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Button
import androidx.compose.material3.Checkbox
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.util.zip.ZipInputStream

class MainActivity : ComponentActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setContent {
            MaterialTheme {
                Surface(Modifier.fillMaxSize()) { Screen() }
            }
        }
    }
}

/** 3 jenis sumber upload: ZIP, Folder, atau beberapa File. */
sealed class Source {
    data class Zip(val uri: Uri) : Source()
    data class Folder(val uri: Uri) : Source()
    data class Files(val uris: List<Uri>) : Source()
}

private fun displayName(ctx: Context, uri: Uri): String =
    ctx.contentResolver.query(uri, null, null, null, null)?.use { c ->
        val i = c.getColumnIndex(OpenableColumns.DISPLAY_NAME)
        if (i >= 0 && c.moveToFirst()) c.getString(i) else null
    } ?: "file"

/** "https://github.com/owner/nama.git" atau "owner/nama" -> "owner/nama" */
private fun normalizeRepo(input: String): String =
    input.trim()
        .removeSuffix("/")
        .removeSuffix(".git")
        .removePrefix("https://github.com/")
        .removePrefix("http://github.com/")
        .removePrefix("github.com/")

private fun validEntry(name: String): Boolean =
    name.isNotBlank() &&
        !name.startsWith("__MACOSX/") &&
        !name.endsWith(".DS_Store") &&
        !name.split('/').contains("..")

/** Nama folder induk kalau semua isi ZIP ada di bawah satu folder yang sama. */
private fun zipCommonRoot(ctx: Context, uri: Uri): String? {
    var root: String? = null
    ctx.contentResolver.openInputStream(uri)!!.use { input ->
        ZipInputStream(input).use { zip ->
            var e = zip.nextEntry
            while (e != null) {
                val name = e.name.trimStart('/')
                if (!e.isDirectory && validEntry(name)) {
                    val first = name.substringBefore('/', "")
                    if (first.isEmpty()) return null
                    if (root == null) root = first else if (root != first) return null
                }
                e = zip.nextEntry
            }
        }
    }
    return root
}

private fun streamZip(ctx: Context, uri: Uri, stripRoot: Boolean, emit: (String, ByteArray) -> Unit) {
    val root = if (stripRoot) zipCommonRoot(ctx, uri) else null
    ctx.contentResolver.openInputStream(uri)!!.use { input ->
        ZipInputStream(input).use { zip ->
            var e = zip.nextEntry
            while (e != null) {
                val name = e.name.trimStart('/')
                if (!e.isDirectory && validEntry(name)) {
                    val path = if (root != null) name.removePrefix("$root/") else name
                    emit(path, zip.readBytes())
                }
                e = zip.nextEntry
            }
        }
    }
}

private fun walkFolder(
    ctx: Context, treeUri: Uri, docId: String, prefix: String,
    emit: (String, ByteArray) -> Unit
) {
    val children = DocumentsContract.buildChildDocumentsUriUsingTree(treeUri, docId)
    val items = mutableListOf<Triple<String, String, String>>()
    ctx.contentResolver.query(
        children,
        arrayOf(
            DocumentsContract.Document.COLUMN_DOCUMENT_ID,
            DocumentsContract.Document.COLUMN_DISPLAY_NAME,
            DocumentsContract.Document.COLUMN_MIME_TYPE
        ),
        null, null, null
    )?.use { c ->
        while (c.moveToNext()) items += Triple(c.getString(0), c.getString(1), c.getString(2))
    }
    for ((id, name, mime) in items) {
        if (mime == DocumentsContract.Document.MIME_TYPE_DIR) {
            if (name == ".git") continue
            walkFolder(ctx, treeUri, id, "$prefix$name/", emit)
        } else {
            val fileUri = DocumentsContract.buildDocumentUriUsingTree(treeUri, id)
            ctx.contentResolver.openInputStream(fileUri)?.use { emit("$prefix$name", it.readBytes()) }
        }
    }
}

@Composable
private fun Screen() {
    val ctx = LocalContext.current
    val prefs = remember { ctx.getSharedPreferences("zip2repo", Context.MODE_PRIVATE) }
    val scope = rememberCoroutineScope()

    var token by remember { mutableStateOf(prefs.getString("token", "") ?: "") }
    var repo by remember { mutableStateOf(prefs.getString("repo", "") ?: "") } // repo terakhir
    var branch by remember { mutableStateOf(prefs.getString("branch", "") ?: "") }
    var folder by remember { mutableStateOf(prefs.getString("folder", "") ?: "") }
    var message by remember { mutableStateOf("Upload dari Zip2Repo") }
    var stripRoot by remember { mutableStateOf(prefs.getBoolean("strip", true)) }
    var source by remember { mutableStateOf<Source?>(null) }
    var sourceLabel by remember { mutableStateOf("") }
    var busy by remember { mutableStateOf(false) }
    var log by remember { mutableStateOf("") }

    val zipPicker = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
        if (uri != null) {
            source = Source.Zip(uri)
            sourceLabel = "ZIP: " + displayName(ctx, uri)
        }
    }
    val folderPicker = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocumentTree()) { uri ->
        if (uri != null) {
            source = Source.Folder(uri)
            val id = DocumentsContract.getTreeDocumentId(uri)
            sourceLabel = "Folder: " + id.substringAfterLast(':').substringAfterLast('/').ifEmpty { id }
        }
    }
    val filesPicker = rememberLauncherForActivityResult(ActivityResultContracts.OpenMultipleDocuments()) { uris ->
        if (uris.isNotEmpty()) {
            source = Source.Files(uris)
            sourceLabel = "${uris.size} file dipilih"
        }
    }

    Column(
        Modifier
            .fillMaxSize()
            .verticalScroll(rememberScrollState())
            .padding(16.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp)
    ) {
        Text("Zip2Repo", style = MaterialTheme.typography.headlineSmall)
        Text("Upload ZIP, folder, atau file langsung dari HP ke GitHub", style = MaterialTheme.typography.bodySmall)

        OutlinedTextField(
            value = token, onValueChange = { token = it },
            label = { Text("GitHub token") },
            visualTransformation = PasswordVisualTransformation(),
            singleLine = true, modifier = Modifier.fillMaxWidth()
        )
        OutlinedTextField(
            value = repo, onValueChange = { repo = it },
            label = { Text("Repo (URL atau pemilik/nama)") },
            singleLine = true, modifier = Modifier.fillMaxWidth()
        )
        OutlinedTextField(
            value = branch, onValueChange = { branch = it },
            label = { Text("Branch (kosong = default, baru = dibuat)") },
            singleLine = true, modifier = Modifier.fillMaxWidth()
        )
        OutlinedTextField(
            value = folder, onValueChange = { folder = it },
            label = { Text("Folder tujuan di repo (opsional)") },
            singleLine = true, modifier = Modifier.fillMaxWidth()
        )
        OutlinedTextField(
            value = message, onValueChange = { message = it },
            label = { Text("Pesan commit") },
            modifier = Modifier.fillMaxWidth()
        )

        Text("Pilih sumber upload", style = MaterialTheme.typography.titleSmall)
        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            OutlinedButton(
                onClick = { zipPicker.launch(arrayOf("application/zip", "application/x-zip-compressed", "application/octet-stream")) },
                modifier = Modifier.weight(1f)
            ) { Text("ZIP") }
            OutlinedButton(
                onClick = { folderPicker.launch(null) },
                modifier = Modifier.weight(1f)
            ) { Text("Folder") }
            OutlinedButton(
                onClick = { filesPicker.launch(arrayOf("*/*")) },
                modifier = Modifier.weight(1f)
            ) { Text("File") }
        }
        if (sourceLabel.isNotEmpty()) Text(sourceLabel, style = MaterialTheme.typography.bodyMedium)

        if (source is Source.Zip) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Checkbox(checked = stripRoot, onCheckedChange = { stripRoot = it })
                Text("Buang folder induk di dalam ZIP")
            }
        }

        Button(
            enabled = !busy && source != null && token.isNotBlank() && repo.isNotBlank(),
            modifier = Modifier.fillMaxWidth(),
            onClick = {
                val src = source ?: return@Button
                val repoName = normalizeRepo(repo)
                if (repoName.count { it == '/' } != 1 || repoName.startsWith("/") || repoName.endsWith("/")) {
                    log = "Repo tidak valid. Pakai format pemilik/nama atau URL GitHub."
                    return@Button
                }
                prefs.edit()
                    .putString("token", token.trim())
                    .putString("repo", repoName)
                    .putString("branch", branch.trim())
                    .putString("folder", folder.trim())
                    .putBoolean("strip", stripRoot)
                    .apply()
                repo = repoName
                busy = true
                log = ""
                scope.launch {
                    try {
                        val url = withContext(Dispatchers.IO) {
                            GitHubUploader(token.trim(), repoName).upload(
                                message = message,
                                branch = branch,
                                targetFolder = folder,
                                log = { line -> log += line + "\n" }
                            ) { emit ->
                                when (src) {
                                    is Source.Zip -> streamZip(ctx, src.uri, stripRoot, emit)
                                    is Source.Folder -> walkFolder(
                                        ctx, src.uri, DocumentsContract.getTreeDocumentId(src.uri), "", emit
                                    )
                                    is Source.Files -> src.uris.forEach { u ->
                                        val name = displayName(ctx, u)
                                        ctx.contentResolver.openInputStream(u)?.use { emit(name, it.readBytes()) }
                                    }
                                }
                            }
                        }
                        log += "\nSelesai: $url"
                    } catch (e: Exception) {
                        log += "\nGAGAL: ${e.message}"
                    } finally {
                        busy = false
                    }
                }
            }
        ) { Text(if (busy) "Mengupload..." else "Upload ke GitHub") }

        if (log.isNotEmpty()) Text(log, style = MaterialTheme.typography.bodySmall)
    }
}
