// FILE: MainActivity.kt | ROLE: seluruh UI (Compose) + state; 1 composable besar SuperGitScreen. Navigasi bagian: grep '\[UI:'
package com.superlufi.supergit

import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.content.Intent
import android.content.SharedPreferences
import android.os.Bundle
import android.provider.DocumentsContract
import androidx.activity.ComponentActivity
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.compose.setContent
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.Image
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Archive
import androidx.compose.material.icons.filled.ContentCopy
import androidx.compose.material.icons.filled.Folder
import androidx.compose.material.icons.filled.InsertDriveFile
import androidx.compose.material.icons.filled.Share
import androidx.compose.material.icons.filled.Upload
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.Checkbox
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.darkColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalUriHandler
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.unit.dp
import androidx.security.crypto.EncryptedSharedPreferences
import androidx.security.crypto.MasterKey
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

private val Magenta = Color(0xFFFF2DB2)
private val MagentaSoft = Color(0xFFFF69C9)
private val CardBg = Color(0xFF101014)
private val Added = Color(0xFF4DFFB0)
private val Modified = Color(0xFFFFD166)
private val Deleted = Color(0xFFFF667A)

class MainActivity : ComponentActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setContent {
            val colors = darkColorScheme(
                primary = Magenta,
                onPrimary = Color.White,
                secondary = MagentaSoft,
                background = Color(0xFF000000),
                onBackground = Color(0xFFF7F4F8),
                surface = Color(0xFF09090D),
                onSurface = Color(0xFFF7F4F8),
                surfaceVariant = Color(0xFF17131A),
                onSurfaceVariant = Color(0xFFD0C5D1),
                outline = Color(0xFF493443),
                error = Deleted
            )
            MaterialTheme(colorScheme = colors) {
                Surface(Modifier.fillMaxSize(), color = Color.Black) { SuperGitScreen() }
            }
        }
    }
}

// [STATE] Phase: IDLE -> WORKING -> PREVIEW -> WORKING -> DONE (error -> IDLE)

private enum class Phase { IDLE, WORKING, PREVIEW, DONE }

private fun securePreferences(context: Context): SharedPreferences {
    val masterKey = MasterKey.Builder(context).setKeyScheme(MasterKey.KeyScheme.AES256_GCM).build()
    return EncryptedSharedPreferences.create(
        context, "supergit_credentials", masterKey,
        EncryptedSharedPreferences.PrefKeyEncryptionScheme.AES256_SIV,
        EncryptedSharedPreferences.PrefValueEncryptionScheme.AES256_GCM
    )
}

@Composable
private fun SectionCard(title: String, content: @Composable () -> Unit) {
    Card(Modifier.fillMaxWidth(), colors = CardDefaults.cardColors(containerColor = CardBg)) {
        Column(Modifier.padding(14.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
            Text(title, style = MaterialTheme.typography.titleMedium, color = MagentaSoft)
            content()
        }
    }
}

@Composable
private fun CheckRow(checked: Boolean, enabled: Boolean = true, title: String, subtitle: String? = null, onChange: (Boolean) -> Unit) {
    Row(verticalAlignment = Alignment.CenterVertically) {
        Checkbox(checked = checked, enabled = enabled, onCheckedChange = onChange)
        Column {
            Text(title, color = if (enabled) MaterialTheme.colorScheme.onSurface else Color.Gray)
            if (subtitle != null) Text(subtitle, style = MaterialTheme.typography.bodySmall)
        }
    }
}

@Composable
private fun SuperGitScreen() {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val uriHandler = LocalUriHandler.current
    val credentials = remember { securePreferences(context) }
    val settings = remember { context.getSharedPreferences("supergit_settings", Context.MODE_PRIVATE) }

    var token by remember { mutableStateOf(credentials.getString("token", "") ?: "") }
    var repo by remember { mutableStateOf(settings.getString("repo", "") ?: "") }
    var branch by remember { mutableStateOf(settings.getString("branch", "") ?: "") }
    var targetFolder by remember { mutableStateOf(settings.getString("target_folder", "") ?: "") }
    var commitMessage by remember { mutableStateOf("Update from SUPERGIT") }
    var stripRoot by remember { mutableStateOf(settings.getBoolean("strip_root", true)) }
    var mirrorSync by remember { mutableStateOf(settings.getBoolean("mirror_sync", false)) }
    var keepProtected by remember { mutableStateOf(settings.getBoolean("keep_protected", true)) }
    var excludeJunk by remember { mutableStateOf(settings.getBoolean("exclude_junk", true)) }

    var repositories by remember { mutableStateOf<List<GitHubRepoOption>>(emptyList()) }
    var repoMenuExpanded by remember { mutableStateOf(false) }
    var branches by remember { mutableStateOf<List<String>>(emptyList()) }
    var branchMenuExpanded by remember { mutableStateOf(false) }
    var loadingRepos by remember { mutableStateOf(false) }
    var loadingBranches by remember { mutableStateOf(false) }
    var statusMessage by remember { mutableStateOf("") }

    var source by remember { mutableStateOf<UploadSource?>(null) }
    var sourceLabel by remember { mutableStateOf("Belum ada file dipilih") }

    var phase by remember { mutableStateOf(Phase.IDLE) }
    var plan by remember { mutableStateOf<SyncPlan?>(null) }
    var planKey by remember { mutableStateOf("") }
    var activeUploader by remember { mutableStateOf<GitHubUploader?>(null) }
    var step by remember { mutableStateOf(SyncStep.CHECK) }
    var stepText by remember { mutableStateOf("") }
    var result by remember { mutableStateOf<PushResult?>(null) }
    var errorDialog by remember { mutableStateOf<Pair<String, String>?>(null) }
    var showAllChanges by remember { mutableStateOf(false) }
    var recent by remember { mutableStateOf(RecentPushStore.load(settings)) }
    val logs = remember { mutableStateListOf<String>() }

    DisposableEffect(Unit) { onDispose { plan?.close() } }

    fun discardPlan() { plan?.close(); plan = null }

    fun currentKey(): String = listOf(
        repo, branch, targetFolder, mirrorSync, keepProtected, excludeJunk, stripRoot, source.toString()
    ).joinToString("|")

    fun fail(e: Throwable) {
        val ex = e as? UploadException
        errorDialog = (ex?.title ?: "Terjadi Kesalahan") to (e.message ?: e.javaClass.simpleName)
        logs.add("GAGAL: ${e.message}")
    }

    val progressCallback: (SyncStep, String) -> Unit = { s, text ->
        scope.launch(Dispatchers.Main) { step = s; stepText = text; logs.add(text) }
    }

    val zipPicker = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
        if (uri != null) {
            runCatching { context.contentResolver.takePersistableUriPermission(uri, Intent.FLAG_GRANT_READ_URI_PERMISSION) }
            discardPlan(); phase = Phase.IDLE
            source = UploadSource.Zip(uri)
            sourceLabel = "ZIP · ${displayName(context, uri)}"
        }
    }
    val folderPicker = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocumentTree()) { uri ->
        if (uri != null) {
            runCatching {
                context.contentResolver.takePersistableUriPermission(
                    uri, Intent.FLAG_GRANT_READ_URI_PERMISSION or Intent.FLAG_GRANT_WRITE_URI_PERMISSION
                )
            }
            discardPlan(); phase = Phase.IDLE
            source = UploadSource.Folder(uri)
            val id = DocumentsContract.getTreeDocumentId(uri)
            sourceLabel = "Folder · ${id.substringAfterLast(':').substringAfterLast('/').ifBlank { "Folder dipilih" }}"
        }
    }
    val filesPicker = rememberLauncherForActivityResult(ActivityResultContracts.OpenMultipleDocuments()) { uris ->
        if (uris.isNotEmpty()) {
            uris.forEach { runCatching { context.contentResolver.takePersistableUriPermission(it, Intent.FLAG_GRANT_READ_URI_PERMISSION) } }
            discardPlan(); phase = Phase.IDLE
            source = UploadSource.Files(uris)
            mirrorSync = false
            sourceLabel = "${uris.size} file dipilih"
        }
    }

    val isFiles = source is UploadSource.Files
    val busy = phase == Phase.WORKING

    // [UI:ERROR_DIALOG] dialog error umum
    errorDialog?.let { (title, message) ->
        AlertDialog(
            onDismissRequest = { errorDialog = null },
            confirmButton = { TextButton(onClick = { errorDialog = null }) { Text("Tutup") } },
            title = { Text(title) },
            text = { Text(message) },
            containerColor = Color(0xFF17131A)
        )
    }

    Column(
        Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(18.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp)
    ) {
        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp)) {
            Image(painterResource(R.mipmap.ic_launcher), contentDescription = "SUPERGIT", modifier = Modifier.height(54.dp))
            Column {
                Text("SUPERGIT", style = MaterialTheme.typography.headlineSmall, color = Magenta)
                Text("ZIP  ·  SYNC  ·  COMMIT", style = MaterialTheme.typography.bodySmall, color = Color(0xFFBDA7B8))
            }
        }

        // [UI:AKUN] token, repo, branch (+ tombol Uji Token & Muat Repo)
        SectionCard("AKUN GITHUB") {
            OutlinedTextField(
                value = token, onValueChange = { token = it }, label = { Text("Personal access token") },
                visualTransformation = PasswordVisualTransformation(), singleLine = true, modifier = Modifier.fillMaxWidth()
            )
            OutlinedTextField(
                value = repo, onValueChange = { repo = it; branches = emptyList() },
                label = { Text("Repository (owner/name atau URL GitHub)") },
                singleLine = true, modifier = Modifier.fillMaxWidth()
            )
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.CenterVertically) {
                OutlinedButton(
                    enabled = token.isNotBlank() && !loadingRepos && !busy,
                    onClick = {
                        val t = token.trim()
                        if (!GitHubRepoApi.isValidTokenFormat(t)) {
                            errorDialog = "Format Token Tidak Valid" to
                                "Token berisi karakter tidak didukung atau spasi. Salin ulang hanya teks tokennya."
                            return@OutlinedButton
                        }
                        loadingRepos = true
                        statusMessage = "Menguji token..."
                        scope.launch {
                            try {
                                val user = withContext(Dispatchers.IO) { GitHubRepoApi.validateToken(t) }
                                val loaded = withContext(Dispatchers.IO) { GitHubRepoApi.listRepositories(t) }
                                repositories = loaded
                                credentials.edit().putString("token", t).apply()
                                val scopeNote = when {
                                    user.scopes.isBlank() -> "fine-grained token"
                                    "workflow" in user.scopes -> "scope: ${user.scopes}"
                                    else -> "scope: ${user.scopes} (tanpa 'workflow')"
                                }
                                statusMessage = "Terhubung sebagai @${user.login} · $scopeNote · ${loaded.size} repository"
                                repoMenuExpanded = loaded.isNotEmpty()
                            } catch (e: Exception) {
                                statusMessage = e.message ?: "Gagal menguji token"
                            } finally {
                                loadingRepos = false
                            }
                        }
                    }, modifier = Modifier.weight(1f)
                ) { Text(if (loadingRepos) "Memuat..." else "Uji Token & Muat Repo") }
                Box {
                    OutlinedButton(enabled = repositories.isNotEmpty(), onClick = { repoMenuExpanded = true }) { Text("Pilih Repo ▾") }
                    DropdownMenu(expanded = repoMenuExpanded, onDismissRequest = { repoMenuExpanded = false }) {
                        repositories.forEach { item ->
                            DropdownMenuItem(
                                text = {
                                    Column {
                                        Text(item.fullName)
                                        Text(
                                            if (item.isPrivate) "Private · ${item.defaultBranch}" else "Public · ${item.defaultBranch}",
                                            style = MaterialTheme.typography.bodySmall
                                        )
                                    }
                                },
                                onClick = {
                                    repo = item.fullName; branch = item.defaultBranch; branches = emptyList()
                                    repoMenuExpanded = false
                                }
                            )
                        }
                    }
                }
            }
            if (statusMessage.isNotBlank()) Text(statusMessage, style = MaterialTheme.typography.bodySmall)

            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.CenterVertically) {
                OutlinedTextField(
                    value = branch, onValueChange = { branch = it }, label = { Text("Branch (kosong = default)") },
                    singleLine = true, modifier = Modifier.weight(1f)
                )
                Box {
                    OutlinedButton(
                        enabled = token.isNotBlank() && repo.isNotBlank() && !loadingBranches && !busy,
                        onClick = {
                            val (parsed, _) = parseRepoInput(repo)
                            if (!isValidRepo(parsed)) {
                                errorDialog = "URL Repository Tidak Valid" to "Masukkan owner/name atau URL seperti https://github.com/owner/repository."
                                return@OutlinedButton
                            }
                            loadingBranches = true
                            scope.launch {
                                try {
                                    branches = withContext(Dispatchers.IO) { GitHubRepoApi.listBranches(token.trim(), parsed) }
                                    branchMenuExpanded = branches.isNotEmpty()
                                    if (branches.isEmpty()) statusMessage = "Repository belum punya branch. Branch baru akan dibuat saat sinkronisasi."
                                } catch (e: Exception) {
                                    statusMessage = e.message ?: "Gagal memuat branch"
                                } finally {
                                    loadingBranches = false
                                }
                            }
                        }
                    ) { Text(if (loadingBranches) "..." else "Branch ▾") }
                    DropdownMenu(expanded = branchMenuExpanded, onDismissRequest = { branchMenuExpanded = false }) {
                        branches.forEach { name ->
                            DropdownMenuItem(text = { Text(name) }, onClick = { branch = name; branchMenuExpanded = false })
                        }
                    }
                }
            }
            OutlinedTextField(
                value = targetFolder, onValueChange = { targetFolder = it }, label = { Text("Folder tujuan di repo (opsional)") },
                singleLine = true, modifier = Modifier.fillMaxWidth()
            )
            OutlinedTextField(
                value = commitMessage, onValueChange = { commitMessage = it }, label = { Text("Commit message") },
                modifier = Modifier.fillMaxWidth()
            )
        }

        // [UI:SUMBER] pilih ZIP/folder/file + opsi mirror/junk/strip root
        SectionCard("SUMBER UPLOAD") {
            Text("Pilih ZIP, folder proyek, atau file kode dari perangkat.", style = MaterialTheme.typography.bodySmall)
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                OutlinedButton(enabled = !busy, onClick = {
                    zipPicker.launch(arrayOf("application/zip", "application/x-zip-compressed", "application/octet-stream"))
                }, modifier = Modifier.weight(1f)) { Icon(Icons.Default.Archive, null); Text(" ZIP") }
                OutlinedButton(enabled = !busy, onClick = { folderPicker.launch(null) }, modifier = Modifier.weight(1f)) {
                    Icon(Icons.Default.Folder, null); Text(" Folder")
                }
                OutlinedButton(enabled = !busy, onClick = { filesPicker.launch(arrayOf("*/*")) }, modifier = Modifier.weight(1f)) {
                    Icon(Icons.Default.InsertDriveFile, null); Text(" File")
                }
            }
            Text(sourceLabel, style = MaterialTheme.typography.bodySmall)
            if (source is UploadSource.Zip) {
                CheckRow(stripRoot, title = "Buang satu folder induk ZIP") { stripRoot = it }
            }
            CheckRow(
                mirrorSync, enabled = !isFiles, title = "Mirror Sync (persis sama)",
                subtitle = if (isFiles) "Tidak tersedia untuk upload file satuan, hanya ZIP/folder proyek"
                else "Hapus file di repo yang tidak ada di sumber"
            ) { mirrorSync = it }
            if (mirrorSync && !isFiles) {
                CheckRow(
                    keepProtected, title = "Lindungi file penting",
                    subtitle = "Tetap simpan README, LICENSE, .github/, .gitignore meski tidak ada di sumber"
                ) { keepProtected = it }
            }
            CheckRow(
                excludeJunk, title = "Abaikan file sampah",
                subtitle = "build, node_modules, .gradle, .DS_Store, Thumbs.db, __MACOSX"
            ) { excludeJunk = it }
        }

        // [UI:AKSI] tombol sesuai Phase: IDLE/DONE=Bandingkan, WORKING=Batal, PREVIEW=Push (panggil GitHubUploader.prepare/push)
        // ---- Tombol aksi ----
        when (phase) {
            Phase.IDLE, Phase.DONE -> Button(
                enabled = source != null && token.isNotBlank() && repo.isNotBlank(),
                modifier = Modifier.fillMaxWidth(),
                onClick = {
                    val selected = source ?: return@Button
                    val t = token.trim()
                    if (!GitHubRepoApi.isValidTokenFormat(t)) {
                        errorDialog = "Format Token Tidak Valid" to "Token berisi karakter non-ASCII atau spasi. Salin ulang hanya teks tokennya."
                        return@Button
                    }
                    val (parsedRepo, urlBranch) = parseRepoInput(repo)
                    if (!isValidRepo(parsedRepo)) {
                        errorDialog = "URL Repository Tidak Valid" to "Masukkan owner/name atau URL seperti https://github.com/owner/repository."
                        return@Button
                    }
                    if (branch.isBlank() && urlBranch != null) branch = urlBranch
                    repo = parsedRepo
                    credentials.edit().putString("token", t).apply()
                    settings.edit()
                        .putString("repo", parsedRepo).putString("branch", branch.trim())
                        .putString("target_folder", targetFolder.trim())
                        .putBoolean("strip_root", stripRoot).putBoolean("mirror_sync", mirrorSync)
                        .putBoolean("keep_protected", keepProtected).putBoolean("exclude_junk", excludeJunk)
                        .apply()
                    discardPlan(); result = null; logs.clear(); showAllChanges = false
                    phase = Phase.WORKING; step = SyncStep.CHECK; stepText = "Menyiapkan sinkronisasi..."
                    val uploader = GitHubUploader(t, parsedRepo, context.cacheDir)
                    activeUploader = uploader
                    scope.launch {
                        try {
                            val newPlan = withContext(Dispatchers.IO) {
                                uploader.prepare(
                                    branch = branch, targetFolder = targetFolder,
                                    mirrorSync = mirrorSync && !isFiles, keepProtected = keepProtected,
                                    excludeJunkFiles = excludeJunk, progress = progressCallback
                                ) { emit ->
                                    when (selected) {
                                        is UploadSource.Zip -> streamZip(context, selected.uri, stripRoot, emit)
                                        is UploadSource.Folder -> walkFolder(
                                            context, selected.uri, DocumentsContract.getTreeDocumentId(selected.uri), "", emit
                                        )
                                        is UploadSource.Files -> selected.uris.forEach { uri ->
                                            val name = displayName(context, uri)
                                            context.contentResolver.openInputStream(uri)?.use { emit(name, it.readBytes()) }
                                                ?: throw UploadException("File \"$name\" kosong atau tidak dapat dibaca dari penyedia file.", "File Tidak Terbaca")
                                        }
                                    }
                                }
                            }
                            plan = newPlan
                            planKey = currentKey()
                            step = SyncStep.COMPARE
                            phase = Phase.PREVIEW
                        } catch (e: Throwable) {
                            fail(e); phase = Phase.IDLE
                        }
                    }
                }
            ) {
                Icon(Icons.Default.Upload, null)
                Text("  Bandingkan & Pratinjau")
            }

            Phase.WORKING -> OutlinedButton(
                modifier = Modifier.fillMaxWidth(),
                onClick = { activeUploader?.cancel(); stepText = "Membatalkan..." }
            ) { Text("Batalkan Sinkronisasi") }

            Phase.PREVIEW -> {
                val p = plan
                Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    OutlinedButton(onClick = { discardPlan(); phase = Phase.IDLE }, modifier = Modifier.weight(1f)) { Text("Batal") }
                    Button(
                        enabled = p != null && p.changes.isNotEmpty(),
                        modifier = Modifier.weight(2f),
                        onClick = {
                            val current = plan ?: return@Button
                            if (planKey != currentKey()) {
                                discardPlan(); phase = Phase.IDLE
                                errorDialog = "Bandingkan Ulang" to "Pengaturan berubah sejak perbandingan. Jalankan perbandingan file lagi sebelum sinkronisasi."
                                return@Button
                            }
                            phase = Phase.WORKING; step = SyncStep.CHECK
                            val uploader = GitHubUploader(token.trim(), current.repo, context.cacheDir)
                            activeUploader = uploader
                            scope.launch {
                                try {
                                    val pushed = withContext(Dispatchers.IO) { uploader.push(current, commitMessage, progressCallback) }
                                    plan = null
                                    result = pushed
                                    recent = RecentPushStore.add(
                                        settings,
                                        RecentPush(current.repo, current.branch, pushed.commitSha, pushed.url, pushed.filesSynchronized, System.currentTimeMillis())
                                    )
                                    phase = Phase.DONE
                                } catch (e: Throwable) {
                                    plan = null // push() selalu menutup plan
                                    fail(e); phase = Phase.IDLE
                                }
                            }
                        }
                    ) {
                        Icon(Icons.Default.Upload, null)
                        Text("  Push ${p?.changes?.size ?: 0} perubahan")
                    }
                }
            }
        }

        if (busy) {
            Card(Modifier.fillMaxWidth(), colors = CardDefaults.cardColors(containerColor = CardBg)) {
                Column(Modifier.padding(14.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    Text(step.label, color = MagentaSoft, style = MaterialTheme.typography.titleSmall)
                    LinearProgressIndicator(
                        progress = { step.ordinal.toFloat() / (SyncStep.entries.size - 1) },
                        modifier = Modifier.fillMaxWidth()
                    )
                    Text(stepText, style = MaterialTheme.typography.bodySmall)
                }
            }
        }

        // [UI:PRATINJAU] daftar file added/modified/deleted
        // ---- Pratinjau perubahan ----
        val p = plan
        if (phase == Phase.PREVIEW && p != null) {
            SectionCard("PRATINJAU PERUBAHAN · ${p.repo} @ ${p.branch}") {
                if (p.changes.isEmpty()) {
                    Text("Tidak ada perubahan. File lokal sudah sama dengan branch \"${p.branch}\".")
                } else {
                    Row(horizontalArrangement = Arrangement.spacedBy(14.dp)) {
                        Text("+${p.changes.count { it.status == ChangeStatus.ADDED }} baru", color = Added)
                        Text("~${p.changes.count { it.status == ChangeStatus.MODIFIED }} ubah", color = Modified)
                        Text("−${p.changes.count { it.status == ChangeStatus.DELETED }} hapus", color = Deleted)
                        Text("=${p.unchanged}", color = Color.Gray)
                    }
                    if (p.hasWorkflowFiles) {
                        Text(
                            "Terdeteksi .github/workflows. Token harus punya scope \"workflow\" agar GitHub menerima push.",
                            color = Modified, style = MaterialTheme.typography.bodySmall
                        )
                    }
                    HorizontalDivider()
                    val shown = if (showAllChanges) p.changes else p.changes.take(60)
                    shown.forEach { change ->
                        val (symbol, color) = when (change.status) {
                            ChangeStatus.ADDED -> "+" to Added
                            ChangeStatus.MODIFIED -> "~" to Modified
                            ChangeStatus.DELETED -> "−" to Deleted
                        }
                        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                            Text(symbol, color = color)
                            Text(change.path, style = MaterialTheme.typography.bodySmall)
                        }
                    }
                    if (!showAllChanges && p.changes.size > 60) {
                        Text(
                            "Tampilkan ${p.changes.size - 60} lainnya ▾", color = Magenta,
                            modifier = Modifier.clickable { showAllChanges = true }
                        )
                    }
                }
            }
        }

        // [UI:HASIL] commit sukses: salin/bagikan/buka
        // ---- Hasil ----
        val r = result
        if (phase == Phase.DONE && r != null) {
            SectionCard("BERHASIL DIPUSH KE GITHUB!") {
                Text("${r.filesSynchronized} file disinkronkan · commit ${r.commitSha.take(7)}")
                Text("Buka Commit ↗", color = MaterialTheme.colorScheme.primary, modifier = Modifier.clickable { uriHandler.openUri(r.url) })
                Text(r.url, style = MaterialTheme.typography.bodySmall)
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    OutlinedButton(onClick = {
                        val cm = context.getSystemService(Context.CLIPBOARD_SERVICE) as ClipboardManager
                        cm.setPrimaryClip(ClipData.newPlainText("GitHub link", r.url))
                    }) { Icon(Icons.Default.ContentCopy, null); Text(" Salin") }
                    OutlinedButton(onClick = {
                        runCatching {
                            val send = Intent(Intent.ACTION_SEND).apply { type = "text/plain"; putExtra(Intent.EXTRA_TEXT, r.url) }
                            context.startActivity(Intent.createChooser(send, "Bagikan link commit"))
                        }.onFailure { errorDialog = "Gagal Membuka Share Sheet" to (it.message ?: "Tidak dapat membuka menu bagikan.") }
                    }) { Icon(Icons.Default.Share, null); Text(" Bagikan") }
                }
                Button(onClick = {
                    source = null; sourceLabel = "Belum ada file dipilih"; result = null; phase = Phase.IDLE; logs.clear()
                }, modifier = Modifier.fillMaxWidth()) { Text("Sinkron Lagi") }
            }
        }

        // [UI:RIWAYAT] 10 push terakhir (RecentPushStore di Models.kt)
        // ---- Riwayat ----
        if (recent.isNotEmpty()) {
            SectionCard("RIWAYAT PUSH TERBARU") {
                val fmt = remember { SimpleDateFormat("dd MMM yyyy HH:mm", Locale.getDefault()) }
                recent.forEach { item ->
                    Column(Modifier.fillMaxWidth().clickable { uriHandler.openUri(item.url) }) {
                        Text("${item.repo} @ ${item.branch}", color = MaterialTheme.colorScheme.primary)
                        Text(
                            "${item.sha.take(7)} · ${item.files} file · ${fmt.format(Date(item.time))}",
                            style = MaterialTheme.typography.bodySmall
                        )
                    }
                }
                TextButton(onClick = { RecentPushStore.clear(settings); recent = emptyList() }) { Text("Hapus Riwayat") }
            }
        }

        if (logs.isNotEmpty()) {
            HorizontalDivider()
            Text("LOG PROSES", style = MaterialTheme.typography.titleMedium, color = MagentaSoft)
            Card(Modifier.fillMaxWidth(), colors = CardDefaults.cardColors(containerColor = CardBg)) {
                Column(Modifier.padding(12.dp), verticalArrangement = Arrangement.spacedBy(5.dp)) {
                    logs.takeLast(18).forEach { Text(it, style = MaterialTheme.typography.bodySmall) }
                }
            }
        }

        // [UI:PRIVASI] teks statis
        SectionCard("PRIVASI & KEAMANAN") {
            Text("1. Koneksi langsung: semua request hanya antara perangkat Anda dan GitHub.", style = MaterialTheme.typography.bodySmall)
            Text("2. Tanpa relay cloud: kode, token, dan analitik tidak dikirim ke server pihak ketiga.", style = MaterialTheme.typography.bodySmall)
            Text("3. Token disimpan terenkripsi di penyimpanan privat perangkat.", style = MaterialTheme.typography.bodySmall)
            Text("4. Ekstraksi dan perbandingan file diproses lokal di ponsel.", style = MaterialTheme.typography.bodySmall)
        }
    }
}
