package com.superlufi.supergit

import android.content.Context
import android.content.SharedPreferences
import android.net.Uri
import android.os.Bundle
import android.provider.DocumentsContract
import android.provider.OpenableColumns
import androidx.activity.ComponentActivity
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.compose.setContent
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.Image
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Archive
import androidx.compose.material.icons.filled.Folder
import androidx.compose.material.icons.filled.InsertDriveFile
import androidx.compose.material.icons.filled.Upload
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.Checkbox
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.darkColorScheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalUriHandler
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.unit.dp
import androidx.compose.ui.graphics.Color
import androidx.security.crypto.EncryptedSharedPreferences
import androidx.security.crypto.MasterKey
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.File
import java.util.zip.ZipInputStream

class MainActivity : ComponentActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setContent {
            val colors = darkColorScheme(
                primary = Color(0xFFFF2DB2),
                onPrimary = Color.White,
                secondary = Color(0xFFFF69C9),
                background = Color(0xFF000000),
                onBackground = Color(0xFFF7F4F8),
                surface = Color(0xFF09090D),
                onSurface = Color(0xFFF7F4F8),
                surfaceVariant = Color(0xFF17131A),
                onSurfaceVariant = Color(0xFFD0C5D1),
                outline = Color(0xFF493443),
                error = Color(0xFFFF667A)
            )
            MaterialTheme(colorScheme = colors) {
                Surface(Modifier.fillMaxSize(), color = Color.Black) { SuperGitScreen() }
            }
        }
    }
}

private sealed class UploadSource {
    data class Zip(val uri: Uri) : UploadSource()
    data class Folder(val uri: Uri) : UploadSource()
    data class Files(val uris: List<Uri>) : UploadSource()
}

private fun securePreferences(context: Context): SharedPreferences {
    val masterKey = MasterKey.Builder(context)
        .setKeyScheme(MasterKey.KeyScheme.AES256_GCM)
        .build()
    return EncryptedSharedPreferences.create(
        context,
        "supergit_credentials",
        masterKey,
        EncryptedSharedPreferences.PrefKeyEncryptionScheme.AES256_SIV,
        EncryptedSharedPreferences.PrefValueEncryptionScheme.AES256_GCM
    )
}

private fun displayName(context: Context, uri: Uri): String =
    context.contentResolver.query(uri, null, null, null, null)?.use { cursor ->
        val index = cursor.getColumnIndex(OpenableColumns.DISPLAY_NAME)
        if (index >= 0 && cursor.moveToFirst()) cursor.getString(index) else null
    } ?: "File dipilih"

private fun normalizeRepo(input: String): String = input.trim()
    .removeSuffix("/")
    .removeSuffix(".git")
    .removePrefix("https://github.com/")
    .removePrefix("http://github.com/")
    .removePrefix("github.com/")

private fun validZipEntry(name: String): Boolean {
    val clean = name.replace('\\', '/').trimStart('/')
    return clean.isNotBlank() && !clean.split('/').any { it == ".." || it == "." } &&
        clean != ".git" && !clean.startsWith(".git/")
}

private fun zipRoot(context: Context, uri: Uri): String? {
    var common: String? = null
    context.contentResolver.openInputStream(uri)?.use { raw ->
        ZipInputStream(raw).use { zip ->
            while (true) {
                val entry = zip.nextEntry ?: break
                val name = entry.name.replace('\\', '/').trimStart('/')
                if (!entry.isDirectory && validZipEntry(name)) {
                    val first = name.substringBefore('/', "")
                    if (first.isEmpty()) return null
                    if (common == null) common = first else if (common != first) return null
                }
            }
        }
    }
    return common
}

private fun streamZip(
    context: Context,
    uri: Uri,
    stripRoot: Boolean,
    emit: (String, ByteArray) -> Unit
) {
    val root = if (stripRoot) zipRoot(context, uri) else null
    var total = 0L
    context.contentResolver.openInputStream(uri)?.use { raw ->
        ZipInputStream(raw).use { zip ->
            while (true) {
                val entry = zip.nextEntry ?: break
                val name = entry.name.replace('\\', '/').trimStart('/')
                if (!entry.isDirectory && validZipEntry(name)) {
                    val relative = if (root != null) name.removePrefix("$root/") else name
                    if (relative.isNotBlank()) {
                        val bytes = zip.readBytes()
                        total += bytes.size
                        if (total > 1024L * 1024L * 1024L) error("ZIP melebihi batas 1 GB")
                        emit(relative, bytes)
                    }
                }
                zip.closeEntry()
            }
        }
    } ?: error("Tidak dapat membaca file ZIP")
}

private fun walkFolder(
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
        while (cursor.moveToNext()) {
            rows += Triple(cursor.getString(0), cursor.getString(1), cursor.getString(2))
        }
    }
    rows.forEach { (id, name, mime) ->
        if (name == ".git") return@forEach
        if (mime == DocumentsContract.Document.MIME_TYPE_DIR) {
            walkFolder(context, treeUri, id, "$prefix$name/", emit)
        } else {
            val path = "$prefix$name"
            if (validZipEntry(path)) {
                val fileUri = DocumentsContract.buildDocumentUriUsingTree(treeUri, id)
                context.contentResolver.openInputStream(fileUri)?.use { input -> emit(path, input.readBytes()) }
            }
        }
    }
}

@Composable
private fun SuperGitScreen() {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val credentials = remember { securePreferences(context) }
    val settings = remember { context.getSharedPreferences("supergit_settings", Context.MODE_PRIVATE) }

    var token by remember { mutableStateOf(credentials.getString("token", "") ?: "") }
    var repo by remember { mutableStateOf(settings.getString("repo", "") ?: "") }
    var repositories by remember { mutableStateOf<List<GitHubRepoOption>>(emptyList()) }
    var repoMenuExpanded by remember { mutableStateOf(false) }
    var loadingRepositories by remember { mutableStateOf(false) }
    var lastCommitUrl by remember { mutableStateOf("") }
    var repoLoadMessage by remember { mutableStateOf("") }
    val uriHandler = LocalUriHandler.current
    var branch by remember { mutableStateOf(settings.getString("branch", "") ?: "") }
    var targetFolder by remember { mutableStateOf(settings.getString("target_folder", "") ?: "") }
    var commitMessage by remember { mutableStateOf("Update from SUPERGIT") }
    var stripRoot by remember { mutableStateOf(settings.getBoolean("strip_root", true)) }
    var mirrorSync by remember { mutableStateOf(settings.getBoolean("mirror_sync", false)) }
    var excludeJunk by remember { mutableStateOf(settings.getBoolean("exclude_junk", true)) }
    var source by remember { mutableStateOf<UploadSource?>(null) }
    var sourceLabel by remember { mutableStateOf("Belum ada file dipilih") }
    var busy by remember { mutableStateOf(false) }
    val logs = remember { mutableStateListOf<String>() }

    val zipPicker = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
        if (uri != null) {
            runCatching { context.contentResolver.takePersistableUriPermission(uri, android.content.Intent.FLAG_GRANT_READ_URI_PERMISSION) }
            source = UploadSource.Zip(uri)
            sourceLabel = "ZIP · ${displayName(context, uri)}"
        }
    }
    val folderPicker = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocumentTree()) { uri ->
        if (uri != null) {
            runCatching { context.contentResolver.takePersistableUriPermission(uri, android.content.Intent.FLAG_GRANT_READ_URI_PERMISSION or android.content.Intent.FLAG_GRANT_WRITE_URI_PERMISSION) }
            source = UploadSource.Folder(uri)
            val id = DocumentsContract.getTreeDocumentId(uri)
            sourceLabel = "Folder · ${id.substringAfterLast(':').substringAfterLast('/').ifBlank { "Folder dipilih" }}"
        }
    }
    val filesPicker = rememberLauncherForActivityResult(ActivityResultContracts.OpenMultipleDocuments()) { uris ->
        if (uris.isNotEmpty()) {
            uris.forEach { uri -> runCatching { context.contentResolver.takePersistableUriPermission(uri, android.content.Intent.FLAG_GRANT_READ_URI_PERMISSION) } }
            source = UploadSource.Files(uris)
            sourceLabel = "${uris.size} file dipilih"
        }
    }

    Column(
        Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(18.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp)
    ) {
        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp)) {
            Image(painterResource(R.mipmap.ic_launcher), contentDescription = "SUPERGIT", modifier = Modifier.height(54.dp))
            Column {
                Text("SUPERGIT", style = MaterialTheme.typography.headlineSmall, color = Color(0xFFFF2DB2))
                Text("ZIP  ·  SYNC  ·  COMMIT", style = MaterialTheme.typography.bodySmall, color = Color(0xFFBDA7B8))
            }
        }

        Card(Modifier.fillMaxWidth(), colors = CardDefaults.cardColors(containerColor = Color(0xFF101014))) {
            Column(Modifier.padding(14.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                Text("AKUN GITHUB", style = MaterialTheme.typography.titleMedium, color = Color(0xFFFF69C9))
                OutlinedTextField(
                    value = token, onValueChange = { token = it }, label = { Text("Personal access token") },
                    visualTransformation = PasswordVisualTransformation(), singleLine = true, modifier = Modifier.fillMaxWidth()
                )
                OutlinedTextField(
                    value = repo, onValueChange = { repo = it; lastCommitUrl = "" }, label = { Text("Repository (owner/name atau URL)") },
                    singleLine = true, modifier = Modifier.fillMaxWidth()
                )
                Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.CenterVertically) {
                    OutlinedButton(
                        enabled = token.isNotBlank() && !loadingRepositories,
                        onClick = {
                            loadingRepositories = true
                            repoLoadMessage = "Mengambil daftar repository..."
                            scope.launch {
                                try {
                                    val loaded = withContext(Dispatchers.IO) { GitHubRepoApi.listRepositories(token.trim()) }
                                    repositories = loaded
                                    repoLoadMessage = if (loaded.isEmpty()) "Tidak ada repository yang dapat diakses." else "${loaded.size} repository ditemukan."
                                    repoMenuExpanded = loaded.isNotEmpty()
                                } catch (error: Exception) {
                                    repoLoadMessage = error.message ?: "Gagal memuat repository"
                                } finally {
                                    loadingRepositories = false
                                }
                            }
                        }, modifier = Modifier.weight(1f)
                    ) { Text(if (loadingRepositories) "Memuat..." else "Muat Repository") }
                    Box {
                        OutlinedButton(enabled = repositories.isNotEmpty(), onClick = { repoMenuExpanded = true }) {
                            Text("Pilih Repo ▾")
                        }
                        DropdownMenu(expanded = repoMenuExpanded, onDismissRequest = { repoMenuExpanded = false }) {
                            repositories.forEach { item ->
                                DropdownMenuItem(
                                    text = {
                                        Column {
                                            Text(item.fullName)
                                            Text(if (item.isPrivate) "Private · ${item.defaultBranch}" else "Public · ${item.defaultBranch}", style = MaterialTheme.typography.bodySmall)
                                        }
                                    },
                                    onClick = {
                                        repo = item.fullName
                                        branch = item.defaultBranch
                                        lastCommitUrl = ""
                                        repoMenuExpanded = false
                                    }
                                )
                            }
                        }
                    }
                }
                if (repoLoadMessage.isNotBlank()) Text(repoLoadMessage, style = MaterialTheme.typography.bodySmall)
                OutlinedTextField(
                    value = branch, onValueChange = { branch = it }, label = { Text("Branch (kosong = default)") },
                    singleLine = true, modifier = Modifier.fillMaxWidth()
                )
                OutlinedTextField(
                    value = targetFolder, onValueChange = { targetFolder = it }, label = { Text("Folder tujuan (opsional)") },
                    singleLine = true, modifier = Modifier.fillMaxWidth()
                )
                OutlinedTextField(
                    value = commitMessage, onValueChange = { commitMessage = it }, label = { Text("Commit message") },
                    modifier = Modifier.fillMaxWidth()
                )
            }
        }

        Card(Modifier.fillMaxWidth(), colors = CardDefaults.cardColors(containerColor = Color(0xFF101014))) {
            Column(Modifier.padding(14.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                Text("SUMBER UPLOAD", style = MaterialTheme.typography.titleMedium, color = Color(0xFFFF69C9))
                Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    OutlinedButton(onClick = { zipPicker.launch(arrayOf("application/zip", "application/x-zip-compressed", "application/octet-stream")) }, modifier = Modifier.weight(1f)) {
                        androidx.compose.material3.Icon(Icons.Default.Archive, contentDescription = null)
                        Text(" ZIP")
                    }
                    OutlinedButton(onClick = { folderPicker.launch(null) }, modifier = Modifier.weight(1f)) {
                        androidx.compose.material3.Icon(Icons.Default.Folder, contentDescription = null)
                        Text(" Folder")
                    }
                    OutlinedButton(onClick = { filesPicker.launch(arrayOf("*/*")) }, modifier = Modifier.weight(1f)) {
                        androidx.compose.material3.Icon(Icons.Default.InsertDriveFile, contentDescription = null)
                        Text(" File")
                    }
                }
                Text(sourceLabel, style = MaterialTheme.typography.bodySmall)
                if (source is UploadSource.Zip) {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Checkbox(checked = stripRoot, onCheckedChange = { stripRoot = it })
                        Text("Buang satu folder induk ZIP")
                    }
                }
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Checkbox(checked = mirrorSync, onCheckedChange = { mirrorSync = it })
                    Column {
                        Text("Mirror Sync", color = Color(0xFFFF69C9))
                        Text("Hapus file di tujuan yang tidak ada di sumber", style = MaterialTheme.typography.bodySmall)
                    }
                }
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Checkbox(checked = excludeJunk, onCheckedChange = { excludeJunk = it })
                    Column {
                        Text("Abaikan file sampah")
                        Text(".DS_Store, Thumbs.db, __MACOSX, node_modules, .gradle", style = MaterialTheme.typography.bodySmall)
                    }
                }
            }
        }

        Button(
            enabled = !busy && source != null && token.isNotBlank() && repo.isNotBlank(),
            modifier = Modifier.fillMaxWidth(),
            onClick = {
                val selected = source ?: return@Button
                val normalizedRepo = normalizeRepo(repo)
                if (normalizedRepo.count { it == '/' } != 1 || normalizedRepo.startsWith("/") || normalizedRepo.endsWith("/")) {
                    logs.clear(); logs.add("Format repository salah. Gunakan owner/name atau URL GitHub.")
                    return@Button
                }
                credentials.edit().putString("token", token.trim()).apply()
                settings.edit()
                    .putString("repo", normalizedRepo)
                    .putString("branch", branch.trim())
                    .putString("target_folder", targetFolder.trim())
                    .putBoolean("strip_root", stripRoot)
                    .putBoolean("mirror_sync", mirrorSync)
                    .putBoolean("exclude_junk", excludeJunk)
                    .apply()
                repo = normalizedRepo
                logs.clear()
                busy = true
                scope.launch {
                    try {
                        val result = withContext(Dispatchers.IO) {
                            GitHubUploader(token.trim(), normalizedRepo, context.cacheDir).upload(
                                message = commitMessage,
                                branch = branch,
                                targetFolder = targetFolder,
                                mirrorSync = mirrorSync,
                                excludeJunkFiles = excludeJunk,
                                log = { line -> scope.launch(Dispatchers.Main) { logs.add(line) } }
                            ) { emit ->
                                when (selected) {
                                    is UploadSource.Zip -> streamZip(context, selected.uri, stripRoot, emit)
                                    is UploadSource.Folder -> walkFolder(
                                        context, selected.uri, DocumentsContract.getTreeDocumentId(selected.uri), "", emit
                                    )
                                    is UploadSource.Files -> selected.uris.forEach { uri ->
                                        val name = displayName(context, uri)
                                        context.contentResolver.openInputStream(uri)?.use { emit(name, it.readBytes()) }
                                    }
                                }
                            }
                        }
                        lastCommitUrl = result
                        logs.add("Selesai: $result")
                    } catch (error: Exception) {
                        logs.add("GAGAL: ${error.message ?: error.javaClass.simpleName}")
                    } finally {
                        busy = false
                    }
                }
            }
        ) {
            androidx.compose.material3.Icon(Icons.Default.Upload, contentDescription = null)
            Text("  Push ke GitHub")
        }

        if (busy) LinearProgressIndicator(Modifier.fillMaxWidth())
        if (lastCommitUrl.isNotBlank()) {
            Card(Modifier.fillMaxWidth(), colors = CardDefaults.cardColors(containerColor = Color(0xFF101014))) {
                Column(Modifier.padding(14.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                    Text("HASIL UPLOAD", style = MaterialTheme.typography.titleMedium, color = Color(0xFFFF69C9))
                    Text(
                        if (lastCommitUrl.contains("/commit/")) "Commit berhasil dibuat" else "Repository sudah sama dengan sumber",
                        style = MaterialTheme.typography.bodyMedium
                    )
                    Text(
                        if (lastCommitUrl.contains("/commit/")) "Buka Commit ↗" else "Buka Repository ↗",
                        color = MaterialTheme.colorScheme.primary,
                        modifier = Modifier.clickable { uriHandler.openUri(lastCommitUrl) }
                    )
                    Text(lastCommitUrl, style = MaterialTheme.typography.bodySmall)
                    OutlinedButton(onClick = {
                        val clipboard = context.getSystemService(Context.CLIPBOARD_SERVICE) as android.content.ClipboardManager
                        clipboard.setPrimaryClip(android.content.ClipData.newPlainText("GitHub link", lastCommitUrl))
                    }) { Text("Salin Link") }
                }
            }
        }
        if (logs.isNotEmpty()) {
            HorizontalDivider()
            Text("LOG PROSES", style = MaterialTheme.typography.titleMedium, color = Color(0xFFFF69C9))
            Card(Modifier.fillMaxWidth(), colors = CardDefaults.cardColors(containerColor = Color(0xFF101014))) {
                Column(Modifier.padding(12.dp), verticalArrangement = Arrangement.spacedBy(5.dp)) {
                    logs.takeLast(18).forEach { Text(it, style = MaterialTheme.typography.bodySmall) }
                }
            }
        }
    }
}
