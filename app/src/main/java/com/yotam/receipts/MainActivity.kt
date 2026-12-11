package com.yotam.receipts

import android.content.Intent
import android.net.Uri
import android.os.Bundle
import android.webkit.MimeTypeMap
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.activity.result.IntentSenderRequest
import androidx.activity.result.PickVisualMediaRequest
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.systemBarsPadding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.darkColorScheme
import androidx.compose.material3.lightColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.unit.dp
import androidx.core.content.FileProvider
import androidx.core.content.IntentCompat
import androidx.lifecycle.lifecycleScope
import com.google.android.gms.auth.api.identity.AuthorizationRequest
import com.google.android.gms.auth.api.identity.Identity
import com.google.android.gms.common.api.ApiException
import com.google.android.gms.common.api.CommonStatusCodes
import com.google.android.gms.common.api.Scope
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.tasks.await
import kotlinx.coroutines.withContext
import java.io.File
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

enum class UploadStatus { PENDING, UPLOADING, DONE, FAILED }

data class UploadItem(
    val id: Long,
    val uri: Uri,
    val fileName: String,
    val status: UploadStatus = UploadStatus.PENDING,
    val error: String? = null,
)

class MainActivity : ComponentActivity() {

    private val uploads = mutableStateListOf<UploadItem>()
    private var description by mutableStateOf("")
    private var folderUrl by mutableStateOf<String?>(null)
    private var processing = false
    private var nextId = 0L
    private var pendingCameraUri: Uri? = null
    private var authDeferred: CompletableDeferred<String?>? = null
    private var versionName = ""

    private val prefs by lazy { getSharedPreferences("receipts", MODE_PRIVATE) }

    private val takePicture = registerForActivityResult(ActivityResultContracts.TakePicture()) { saved ->
        val uri = pendingCameraUri
        pendingCameraUri = null
        if (saved && uri != null) enqueue(listOf(uri))
    }

    private val pickImages =
        registerForActivityResult(ActivityResultContracts.PickMultipleVisualMedia(MAX_PICK)) { uris ->
            if (uris.isNotEmpty()) enqueue(uris)
        }

    private val authLauncher =
        registerForActivityResult(ActivityResultContracts.StartIntentSenderForResult()) { result ->
            val token = result.data?.let { data ->
                try {
                    Identity.getAuthorizationClient(this).getAuthorizationResultFromIntent(data).accessToken
                } catch (e: ApiException) {
                    null
                }
            }
            authDeferred?.complete(token)
            authDeferred = null
        }

    override fun onCreate(savedInstanceState: Bundle?) {
        enableEdgeToEdge()
        super.onCreate(savedInstanceState)
        pendingCameraUri = savedInstanceState?.getString(KEY_CAMERA_URI)?.let(Uri::parse)
        folderUrl = prefs.getString(KEY_ROOT_FOLDER, null)?.let(DriveClient::folderLink)
        versionName = packageManager.getPackageInfo(packageName, 0).versionName.orEmpty()
        if (savedInstanceState == null) handleShareIntent(intent)

        setContent {
            ReceiptsTheme {
                CompositionLocalProvider(LocalLayoutDirection provides LayoutDirection.Rtl) {
                    Screen()
                }
            }
        }
    }

    override fun onSaveInstanceState(outState: Bundle) {
        super.onSaveInstanceState(outState)
        pendingCameraUri?.let { outState.putString(KEY_CAMERA_URI, it.toString()) }
    }

    private fun handleShareIntent(intent: Intent?) {
        val uris = when (intent?.action) {
            Intent.ACTION_SEND ->
                listOfNotNull(IntentCompat.getParcelableExtra(intent, Intent.EXTRA_STREAM, Uri::class.java))
            Intent.ACTION_SEND_MULTIPLE ->
                IntentCompat.getParcelableArrayListExtra(intent, Intent.EXTRA_STREAM, Uri::class.java).orEmpty()
            else -> emptyList()
        }
        if (uris.isNotEmpty()) enqueue(uris)
    }

    private fun takePhoto() {
        val dir = File(cacheDir, CAMERA_DIR).apply { mkdirs() }
        val file = File(dir, "receipt_${System.currentTimeMillis()}.jpg")
        val uri = FileProvider.getUriForFile(this, "$packageName.fileprovider", file)
        pendingCameraUri = uri
        takePicture.launch(uri)
    }

    private fun pickFromGallery() {
        pickImages.launch(PickVisualMediaRequest(ActivityResultContracts.PickVisualMedia.ImageOnly))
    }

    private fun enqueue(uris: List<Uri>) {
        val stamp = SimpleDateFormat("yyyy-MM-dd_HH-mm-ss", Locale.US).format(Date())
        val base = listOf(stamp, sanitize(description)).filter { it.isNotEmpty() }.joinToString("_")
        uris.forEachIndexed { i, uri ->
            val suffix = if (uris.size > 1) "_${i + 1}" else ""
            uploads.add(0, UploadItem(nextId++, uri, "$base$suffix.${extensionFor(uri)}"))
        }
        description = ""
        processQueue()
    }

    private fun retry(id: Long) {
        update(id) { it.copy(status = UploadStatus.PENDING, error = null) }
        processQueue()
    }

    private fun processQueue() {
        if (processing) return
        processing = true
        lifecycleScope.launch {
            try {
                while (true) {
                    val index = uploads.indexOfLast { it.status == UploadStatus.PENDING }
                    if (index < 0) break
                    upload(uploads[index].id)
                }
            } finally {
                processing = false
            }
        }
    }

    private suspend fun upload(id: Long) {
        update(id) { it.copy(status = UploadStatus.UPLOADING, error = null) }
        val item = uploads.first { it.id == id }
        try {
            val token = accessToken()
            val rootId = withContext(Dispatchers.IO) {
                val bytes = contentResolver.openInputStream(item.uri)?.use { it.readBytes() }
                    ?: error("לא ניתן לקרוא את התמונה")
                val mimeType = contentResolver.getType(item.uri) ?: "image/jpeg"
                val drive = DriveClient(token)
                var folders = resolveFolders(drive)
                try {
                    drive.uploadFile(folders.second, item.fileName, mimeType, bytes)
                } catch (e: DriveException) {
                    if (e.code != 404) throw e
                    clearFolderCache()
                    folders = resolveFolders(drive)
                    drive.uploadFile(folders.second, item.fileName, mimeType, bytes)
                }
                folders.first
            }
            folderUrl = DriveClient.folderLink(rootId)
            deleteIfCameraFile(item.uri)
            update(id) { it.copy(status = UploadStatus.DONE) }
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            update(id) { it.copy(status = UploadStatus.FAILED, error = describe(e)) }
        }
    }

    private suspend fun accessToken(): String {
        val request = AuthorizationRequest.builder()
            .setRequestedScopes(listOf(Scope(DRIVE_FILE_SCOPE)))
            .build()
        val result = Identity.getAuthorizationClient(this).authorize(request).await()
        val pending = result.pendingIntent
        if (result.hasResolution() && pending != null) {
            val deferred = CompletableDeferred<String?>()
            authDeferred = deferred
            authLauncher.launch(IntentSenderRequest.Builder(pending.intentSender).build())
            return deferred.await() ?: error("לא אושרה גישה ל-Google Drive")
        }
        return result.accessToken ?: error("לא התקבלה הרשאת גישה מ-Google")
    }

    /** Returns (root folder id, current month folder id), creating them on first use. */
    private fun resolveFolders(drive: DriveClient): Pair<String, String> {
        val rootId = prefs.getString(KEY_ROOT_FOLDER, null)
            ?: drive.findOrCreateFolder(ROOT_FOLDER_NAME, "root")
                .also { prefs.edit().putString(KEY_ROOT_FOLDER, it).apply() }
        val month = SimpleDateFormat("yyyy-MM", Locale.US).format(Date())
        val monthKey = "$FOLDER_KEY_PREFIX$month"
        val monthId = prefs.getString(monthKey, null)
            ?: drive.findOrCreateFolder(month, rootId)
                .also { prefs.edit().putString(monthKey, it).apply() }
        return rootId to monthId
    }

    private fun clearFolderCache() {
        val editor = prefs.edit()
        prefs.all.keys.filter { it.startsWith(FOLDER_KEY_PREFIX) }.forEach(editor::remove)
        editor.apply()
    }

    private fun deleteIfCameraFile(uri: Uri) {
        if (uri.authority == "$packageName.fileprovider") {
            uri.lastPathSegment?.let { File(File(cacheDir, CAMERA_DIR), it).delete() }
        }
    }

    private fun update(id: Long, change: (UploadItem) -> UploadItem) {
        val i = uploads.indexOfFirst { it.id == id }
        if (i >= 0) uploads[i] = change(uploads[i])
    }

    private fun extensionFor(uri: Uri): String =
        contentResolver.getType(uri)?.let { MimeTypeMap.getSingleton().getExtensionFromMimeType(it) } ?: "jpg"

    private fun sanitize(text: String): String =
        text.trim().replace(Regex("[\\\\/:*?\"<>|\\s]+"), " ").trim().replace(' ', '_').take(60)

    private fun describe(e: Exception): String = when {
        e is ApiException && e.statusCode == CommonStatusCodes.DEVELOPER_ERROR ->
            "האפליקציה לא רשומה ב-Google Cloud (בדוק שם חבילה ו-SHA-1)"
        e is ApiException && e.statusCode == CommonStatusCodes.NETWORK_ERROR -> "אין חיבור לרשת"
        e is java.io.IOException -> "שגיאת רשת: ${e.message}"
        else -> e.message ?: e.javaClass.simpleName
    }

    private fun openUrl(url: String) {
        startActivity(Intent(Intent.ACTION_VIEW, Uri.parse(url)))
    }

    @Composable
    private fun Screen() {
        Surface(Modifier.fillMaxSize(), color = MaterialTheme.colorScheme.background) {
            Column(
                Modifier
                    .fillMaxSize()
                    .systemBarsPadding()
                    .imePadding()
                    .padding(20.dp),
                verticalArrangement = Arrangement.spacedBy(12.dp),
            ) {
                Text(
                    "קבלות ל-Drive",
                    style = MaterialTheme.typography.headlineMedium,
                    fontWeight = FontWeight.Bold,
                )
                Text(
                    "התמונות נשמרות ב-Google Drive בתיקייה \"$ROOT_FOLDER_NAME\", בתת-תיקייה לפי חודש.",
                    style = MaterialTheme.typography.bodyMedium,
                )
                OutlinedTextField(
                    value = description,
                    onValueChange = { description = it },
                    label = { Text("תיאור (לא חובה), למשל: סופר 120") },
                    singleLine = true,
                    modifier = Modifier.fillMaxWidth(),
                )
                Button(onClick = { takePhoto() }, modifier = Modifier.fillMaxWidth().height(56.dp)) {
                    Text("צלם קבלה")
                }
                OutlinedButton(onClick = { pickFromGallery() }, modifier = Modifier.fillMaxWidth()) {
                    Text("בחר מהגלריה")
                }
                folderUrl?.let { url ->
                    TextButton(onClick = { openUrl(url) }) { Text("פתח את התיקייה ב-Drive") }
                }
                HorizontalDivider()
                LazyColumn(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    items(uploads, key = { it.id }) { item -> UploadRow(item) }
                }
                Text("גרסה $versionName", style = MaterialTheme.typography.labelSmall)
            }
        }
    }

    @Composable
    private fun UploadRow(item: UploadItem) {
        Card(Modifier.fillMaxWidth()) {
            Row(Modifier.padding(12.dp), verticalAlignment = Alignment.CenterVertically) {
                Column(Modifier.weight(1f)) {
                    Text(item.fileName, style = MaterialTheme.typography.bodyMedium)
                    val (label, color) = when (item.status) {
                        UploadStatus.PENDING -> "ממתין" to MaterialTheme.colorScheme.onSurfaceVariant
                        UploadStatus.UPLOADING -> "מעלה…" to MaterialTheme.colorScheme.primary
                        UploadStatus.DONE -> "הועלה ✓" to Color(0xFF2E9E5B)
                        UploadStatus.FAILED -> "נכשל" to MaterialTheme.colorScheme.error
                    }
                    Text(label, color = color, style = MaterialTheme.typography.labelMedium)
                    item.error?.let {
                        Text(it, color = MaterialTheme.colorScheme.error, style = MaterialTheme.typography.bodySmall)
                    }
                }
                when (item.status) {
                    UploadStatus.UPLOADING -> CircularProgressIndicator(Modifier.size(24.dp), strokeWidth = 2.dp)
                    UploadStatus.FAILED -> TextButton(onClick = { retry(item.id) }) { Text("נסה שוב") }
                    else -> Unit
                }
            }
        }
    }

    companion object {
        private const val DRIVE_FILE_SCOPE = "https://www.googleapis.com/auth/drive.file"
        private const val ROOT_FOLDER_NAME = "קבלות"
        private const val FOLDER_KEY_PREFIX = "folder_"
        private const val KEY_ROOT_FOLDER = "folder_root"
        private const val KEY_CAMERA_URI = "camera_uri"
        private const val CAMERA_DIR = "camera"
        private const val MAX_PICK = 20
    }
}

@Composable
private fun ReceiptsTheme(content: @Composable () -> Unit) {
    val colors = if (isSystemInDarkTheme()) {
        darkColorScheme(primary = Color(0xFF6BCB8F))
    } else {
        lightColorScheme(primary = Color(0xFF1E7D46))
    }
    MaterialTheme(colorScheme = colors, content = content)
}
