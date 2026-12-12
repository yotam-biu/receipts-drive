package com.yotam.receipts

import android.content.Intent
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.provider.Settings
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.activity.result.IntentSenderRequest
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
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.Typography
import androidx.compose.material3.darkColorScheme
import androidx.compose.material3.lightColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.text.font.Font
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import android.content.BroadcastReceiver
import android.content.pm.PackageInstaller
import androidx.lifecycle.lifecycleScope
import com.google.android.gms.auth.api.identity.AuthorizationRequest
import com.google.android.gms.auth.api.identity.Identity
import com.google.android.gms.common.api.ApiException
import com.google.android.gms.common.api.CommonStatusCodes
import com.google.android.gms.common.api.Scope
import java.io.File
import java.text.NumberFormat
import java.time.Instant
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import java.util.Locale
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.tasks.await
import kotlinx.coroutines.withContext

class MainActivity : ComponentActivity() {

    private lateinit var store: ExpenseStore
    private lateinit var driveSync: DriveSync
    private var expenses by mutableStateOf<List<Expense>>(emptyList())
    private var remainingAgorot by mutableStateOf(ExpenseStore.DAILY_CREDIT_AGOROT)
    private var openingAgorot by mutableStateOf(ExpenseStore.DAILY_CREDIT_AGOROT)
    private var carriedAgorot by mutableStateOf(0)
    private var versionName by mutableStateOf("")
    private var updateMessage by mutableStateOf<String?>(null)
    private var updateBusy by mutableStateOf(false)
    private var pendingUpdate by mutableStateOf<UpdateInfo?>(null)
    private var waitingInstallPermission = false
    private var driveStatus by mutableStateOf("Drive לא מחובר")
    private var driveBusy by mutableStateOf(false)
    private var driveFolderUrl by mutableStateOf<String?>(null)
    /** Survives account-picker Activity recreation — do not await a Deferred across that UI. */
    private var resumeDriveSyncAfterAuth = false
    private var installReceiver: BroadcastReceiver? = null

    private val authLauncher =
        registerForActivityResult(ActivityResultContracts.StartIntentSenderForResult()) { result ->
            if (!resumeDriveSyncAfterAuth) return@registerForActivityResult
            resumeDriveSyncAfterAuth = false

            if (result.resultCode != RESULT_OK || result.data == null) {
                driveBusy = false
                driveStatus = "בחירת חשבון בוטלה"
                return@registerForActivityResult
            }

            lifecycleScope.launch {
                try {
                    val authResult = Identity.getAuthorizationClient(this@MainActivity)
                        .getAuthorizationResultFromIntent(result.data!!)
                    var token = authResult.accessToken
                    // Some devices return an empty token after consent — request again (usually no UI).
                    if (token.isNullOrBlank()) {
                        token = requestAccessToken(interactive = false)
                    }
                    if (token.isNullOrBlank()) {
                        driveBusy = false
                        driveStatus = "לא התקבל אסימון גישה מ-Google. בדוק רישום Android Client ב-Google Cloud."
                        return@launch
                    }
                    pushPullWithToken(token)
                } catch (e: Exception) {
                    driveBusy = false
                    driveStatus = describeDriveError(e)
                }
            }
        }

    override fun onCreate(savedInstanceState: Bundle?) {
        enableEdgeToEdge()
        super.onCreate(savedInstanceState)
        resumeDriveSyncAfterAuth = savedInstanceState?.getBoolean(STATE_RESUME_DRIVE) ?: false
        if (resumeDriveSyncAfterAuth) {
            driveBusy = true
            driveStatus = "משלים התחברות ל-Drive…"
        }
        store = ExpenseStore(this)
        driveSync = DriveSync(this, store)
        versionName = packageManager.getPackageInfo(packageName, 0).versionName.orEmpty()
        driveFolderUrl = driveSync.folderUrl
        if (driveFolderUrl != null && !resumeDriveSyncAfterAuth) driveStatus = "מחובר ל-Drive"
        refresh()

        setContent {
            CreditTheme {
                CompositionLocalProvider(LocalLayoutDirection provides LayoutDirection.Rtl) {
                    Screen()
                }
            }
        }

        installReceiver = ApkInstaller.registerStatusReceiver(this) { status, message ->
            when (status) {
                PackageInstaller.STATUS_PENDING_USER_ACTION ->
                    updateMessage = message ?: "אשר את ההתקנה במסך שנפתח"
                PackageInstaller.STATUS_SUCCESS ->
                    updateMessage = "עודכן בהצלחה — אפשר לפתוח מחדש"
                else ->
                    if (status != PackageInstaller.STATUS_PENDING_USER_ACTION) {
                        updateMessage = message
                    }
            }
            updateBusy = false
        }

        // Quiet pull/push if already authorized (no UI prompt if token cached)
        lifecycleScope.launch {
            trySilentDriveSync()
        }
    }

    override fun onSaveInstanceState(outState: Bundle) {
        super.onSaveInstanceState(outState)
        outState.putBoolean(STATE_RESUME_DRIVE, resumeDriveSyncAfterAuth)
    }

    override fun onDestroy() {
        installReceiver?.let {
            try {
                unregisterReceiver(it)
            } catch (_: Exception) {
            }
        }
        installReceiver = null
        super.onDestroy()
    }

    override fun onResume() {
        super.onResume()
        if (::store.isInitialized) refresh()
        if (waitingInstallPermission && canInstallPackages()) {
            waitingInstallPermission = false
            pendingUpdate?.let { installUpdate(it) }
        }
    }

    private fun refresh() {
        store.ensureSettled()
        expenses = store.today()
        remainingAgorot = store.remainingTodayAgorot()
        openingAgorot = store.openingTodayAgorot()
        carriedAgorot = store.carriedOverAgorot()
        driveFolderUrl = driveSync.folderUrl
    }

    private fun addExpense(amountText: String, note: String): String? {
        val normalized = amountText.trim().replace(',', '.')
        val amount = normalized.toDoubleOrNull()
        if (amount == null || amount <= 0) return "הזן סכום תקין"
        if (amount > 100_000) return "סכום גדול מדי"
        store.add(amount, note)
        refresh()
        syncDrive(showErrors = false)
        return null
    }

    private fun deleteExpense(id: String) {
        store.delete(id)
        refresh()
        syncDrive(showErrors = false)
    }

    private fun syncDrive(showErrors: Boolean) {
        if (driveBusy) return
        driveBusy = true
        if (showErrors) driveStatus = "מסנכרן ל-Drive…"
        lifecycleScope.launch {
            try {
                beginAuthorizeAndSync(interactive = showErrors)
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                driveBusy = false
                if (showErrors) driveStatus = describeDriveError(e)
            }
        }
    }

    private suspend fun trySilentDriveSync() {
        try {
            beginAuthorizeAndSync(interactive = false)
        } catch (_: Exception) {
            driveBusy = false
        }
    }

    /**
     * Starts Drive auth. If Google shows an account UI, we launch it and continue from
     * [authLauncher] — never await across that boundary (Activity may be recreated).
     */
    private suspend fun beginAuthorizeAndSync(interactive: Boolean) {
        val result = authorizeRequest()
        val pending = result.pendingIntent
        if (result.hasResolution() && pending != null) {
            if (!interactive) {
                driveBusy = false
                return
            }
            driveStatus = "בוחר חשבון Google…"
            resumeDriveSyncAfterAuth = true
            authLauncher.launch(IntentSenderRequest.Builder(pending.intentSender).build())
            // Continuation happens in authLauncher — keep driveBusy true until then.
            return
        }
        val token = result.accessToken
        if (token.isNullOrBlank()) {
            driveBusy = false
            if (interactive) {
                driveStatus = "לא התקבל אסימון גישה. בדוק רישום ב-Google Cloud (package + SHA-1)."
            }
            return
        }
        pushPullWithToken(token)
    }

    private suspend fun authorizeRequest() =
        Identity.getAuthorizationClient(this)
            .authorize(
                AuthorizationRequest.builder()
                    .setRequestedScopes(listOf(Scope(DRIVE_FILE_SCOPE)))
                    .build(),
            )
            .await()

    private suspend fun requestAccessToken(interactive: Boolean): String? {
        val result = authorizeRequest()
        if (result.hasResolution() && result.pendingIntent != null) {
            if (!interactive) return null
            // Should be rare on second call; fall through as failure rather than nested UI.
            return null
        }
        return result.accessToken
    }

    private suspend fun pushPullWithToken(token: String) {
        try {
            driveStatus = "מעלה ל-Drive…"
            withContext(Dispatchers.IO) { driveSync.sync(token) }
            refresh()
            driveStatus = "סונכרן ל-Drive ✓"
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            driveStatus = describeDriveError(e)
        } finally {
            driveBusy = false
        }
    }

    private fun describeDriveError(e: Exception): String = when {
        e is ApiException && e.statusCode == CommonStatusCodes.DEVELOPER_ERROR ->
            "לא רשום ב-Google Cloud: package com.yotam.receipts + SHA-1 מה-README"
        e is ApiException && e.statusCode == CommonStatusCodes.NETWORK_ERROR -> "אין חיבור לרשת"
        e is DriveException -> "שגיאת Drive (${e.code}): ${e.message?.take(60)}"
        e is java.io.IOException -> "שגיאת רשת: ${e.message?.take(60)}"
        else -> e.message?.take(100) ?: "סנכרון נכשל"
    }

    private fun openUrl(url: String) {
        startActivity(Intent(Intent.ACTION_VIEW, Uri.parse(url)))
    }

    private fun checkForUpdate() {
        if (updateBusy) return
        updateBusy = true
        updateMessage = "בודק ב-GitHub…"
        pendingUpdate = null
        lifecycleScope.launch {
            try {
                val info = withContext(Dispatchers.IO) { UpdateChecker().latest() }
                val current = versionName
                if (isNewer(info.versionName, current)) {
                    pendingUpdate = info
                    updateMessage = "יש גרסה חדשה: ${info.versionName}"
                } else {
                    updateMessage = "מעודכן ($current)"
                }
            } catch (_: Exception) {
                updateMessage = "בדיקת עדכון נכשלה"
            } finally {
                updateBusy = false
            }
        }
    }

    private fun canInstallPackages(): Boolean =
        Build.VERSION.SDK_INT < Build.VERSION_CODES.O || packageManager.canRequestPackageInstalls()

    private fun requestInstallPermission() {
        waitingInstallPermission = true
        updateMessage = "אפשר התקנה מאפליקציה זו ואז לחץ שוב על עדכון"
        startActivity(
            Intent(
                Settings.ACTION_MANAGE_UNKNOWN_APP_SOURCES,
                Uri.parse("package:$packageName"),
            ),
        )
    }

    private fun installUpdate(info: UpdateInfo) {
        val apkUrl = info.apkUrl
        if (apkUrl.isNullOrBlank()) {
            updateMessage = "לא נמצא קובץ APK ב-Release"
            return
        }
        if (!canInstallPackages()) {
            pendingUpdate = info
            requestInstallPermission()
            return
        }
        if (updateBusy) return
        updateBusy = true
        pendingUpdate = null
        updateMessage = "מוריד מ-GitHub…"
        lifecycleScope.launch {
            try {
                val apk = withContext(Dispatchers.IO) {
                    val dir = File(cacheDir, "updates").apply { mkdirs() }
                    val file = File(dir, "update.apk")
                    UpdateChecker().downloadApk(apkUrl, file) { downloaded, total ->
                        val text = if (total > 0) {
                            val pct = (downloaded * 100 / total).toInt().coerceIn(0, 100)
                            "מוריד… $pct%"
                        } else {
                            "מוריד… ${downloaded / (1024 * 1024)} MB"
                        }
                        // Progress from IO thread — post to main via state on Main
                        runOnUiThread { updateMessage = text }
                    }
                    file
                }
                updateMessage = "מתקין…"
                withContext(Dispatchers.IO) {
                    ApkInstaller.install(this@MainActivity, apk)
                }
                updateMessage = "אשר את ההתקנה במסך שנפתח"
                // updateBusy cleared when PackageInstaller reports status (or after short delay fallback)
                launch {
                    kotlinx.coroutines.delay(60_000)
                    if (updateBusy) updateBusy = false
                }
            } catch (e: Exception) {
                updateMessage = "העדכון נכשל: ${e.message?.take(100)}"
                updateBusy = false
                // Last resort: open the release page in the browser
                try {
                    openUrl(info.releaseUrl)
                } catch (_: Exception) {
                }
            }
        }
    }

    private fun isNewer(remote: String, local: String): Boolean {
        fun parts(v: String) = v.trim().removePrefix("v").split('.').map { it.toIntOrNull() ?: 0 }
        val a = parts(remote)
        val b = parts(local)
        val n = maxOf(a.size, b.size)
        for (i in 0 until n) {
            val x = a.getOrElse(i) { 0 }
            val y = b.getOrElse(i) { 0 }
            if (x != y) return x > y
        }
        return false
    }

    @Composable
    private fun Screen() {
        var amount by remember { mutableStateOf("") }
        var note by remember { mutableStateOf("") }
        var formError by remember { mutableStateOf<String?>(null) }

        Surface(Modifier.fillMaxSize(), color = MaterialTheme.colorScheme.background) {
            Column(
                Modifier
                    .fillMaxSize()
                    .systemBarsPadding()
                    .imePadding()
                    .padding(20.dp),
                verticalArrangement = Arrangement.spacedBy(12.dp),
            ) {
                Row(
                    Modifier.fillMaxWidth(),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Column(Modifier.weight(1f)) {
                        Text(
                            "קרדיט יומי",
                            style = MaterialTheme.typography.headlineMedium,
                            fontWeight = FontWeight.Bold,
                        )
                        Text(
                            "גרסה $versionName",
                            style = MaterialTheme.typography.labelSmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                    }
                    IconButton(onClick = { checkForUpdate() }, enabled = !updateBusy) {
                        if (updateBusy) {
                            CircularProgressIndicator(Modifier.size(22.dp), strokeWidth = 2.dp)
                        } else {
                            Text("↻", fontSize = 26.sp, fontWeight = FontWeight.Bold)
                        }
                    }
                }

                updateMessage?.let {
                    Text(it, style = MaterialTheme.typography.bodySmall)
                }

                Text(
                    "כל יום מתווספים ${ExpenseStore.DAILY_CREDIT_SHEKELS} ₪. מה שלא נוצל עובר ליום הבא.",
                    style = MaterialTheme.typography.bodyMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )

                RemainingCard(remainingAgorot, openingAgorot, carriedAgorot)

                OutlinedTextField(
                    value = amount,
                    onValueChange = {
                        amount = it.filter { ch -> ch.isDigit() || ch == '.' || ch == ',' }
                        formError = null
                    },
                    label = { Text("סכום (₪)") },
                    singleLine = true,
                    keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Decimal),
                    modifier = Modifier.fillMaxWidth(),
                )
                OutlinedTextField(
                    value = note,
                    onValueChange = { note = it; formError = null },
                    label = { Text("הערה, למשל: קפה / סופר") },
                    singleLine = true,
                    modifier = Modifier.fillMaxWidth(),
                )
                formError?.let {
                    Text(it, color = MaterialTheme.colorScheme.error, style = MaterialTheme.typography.bodySmall)
                }
                Button(
                    onClick = {
                        val err = addExpense(amount, note)
                        if (err != null) {
                            formError = err
                        } else {
                            amount = ""
                            note = ""
                            formError = null
                        }
                    },
                    modifier = Modifier.fillMaxWidth().height(52.dp),
                ) {
                    Text("רשום הוצאה")
                }

                OutlinedButton(
                    onClick = { syncDrive(showErrors = true) },
                    enabled = !driveBusy,
                    modifier = Modifier.fillMaxWidth(),
                ) {
                    if (driveBusy) {
                        CircularProgressIndicator(Modifier.size(18.dp), strokeWidth = 2.dp)
                    } else {
                        Text("סנכרן ל-Google Drive")
                    }
                }
                Text(driveStatus, style = MaterialTheme.typography.bodySmall)
                driveFolderUrl?.let { url ->
                    TextButton(onClick = { openUrl(url) }) { Text("פתח תיקייה ב-Drive") }
                }

                HorizontalDivider()
                Text("ההוצאות של היום", style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.SemiBold)

                LazyColumn(
                    Modifier.weight(1f),
                    verticalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    if (expenses.isEmpty()) {
                        item {
                            Text(
                                "עדיין אין הוצאות היום.",
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                            )
                        }
                    }
                    items(expenses, key = { it.id }) { expense ->
                        ExpenseRow(expense, onDelete = { deleteExpense(expense.id) })
                    }
                }
            }
        }

        pendingUpdate?.let { info ->
            AlertDialog(
                onDismissRequest = { if (!updateBusy) pendingUpdate = null },
                title = { Text("יש עדכון") },
                text = {
                    Text("גרסה ${info.versionName} זמינה ב-GitHub. להתקין עכשיו מהאפליקציה (בלי הורדה ידנית)?")
                },
                confirmButton = {
                    TextButton(
                        onClick = { installUpdate(info) },
                        enabled = !updateBusy,
                    ) { Text(if (updateBusy) "מוריד…" else "התקן") }
                },
                dismissButton = {
                    TextButton(
                        onClick = { pendingUpdate = null },
                        enabled = !updateBusy,
                    ) { Text("אחר כך") }
                },
            )
        }
    }

    @Composable
    private fun RemainingCard(remaining: Int, opening: Int, carried: Int) {
        val over = remaining < 0
        val container = if (over) Color(0xFFFFE8E6) else Color(0xFFE7F6EC)
        val on = if (over) Color(0xFFB3261E) else Color(0xFF0F6B3A)
        Card(
            colors = CardDefaults.cardColors(containerColor = container),
            modifier = Modifier.fillMaxWidth(),
        ) {
            Column(Modifier.padding(16.dp)) {
                Text(
                    if (over) "חריגה להיום" else "נותר להיום",
                    color = on,
                    style = MaterialTheme.typography.labelLarge,
                )
                Text(
                    formatMoney(remaining),
                    color = on,
                    style = MaterialTheme.typography.displaySmall,
                    fontWeight = FontWeight.Bold,
                )
                Text(
                    "מתוך ${formatMoney(opening)}",
                    color = on.copy(alpha = 0.85f),
                    style = MaterialTheme.typography.bodySmall,
                )
                if (carried != 0) {
                    val carryLabel = if (carried > 0) {
                        "כולל יתרה שעברה: ${formatMoney(carried)}"
                    } else {
                        "אחרי חריגה קודמת: ${formatMoney(carried)}"
                    }
                    Text(carryLabel, color = on.copy(alpha = 0.85f), style = MaterialTheme.typography.bodySmall)
                }
            }
        }
    }

    @Composable
    private fun ExpenseRow(expense: Expense, onDelete: () -> Unit) {
        Card(Modifier.fillMaxWidth()) {
            Row(
                Modifier.padding(horizontal = 12.dp, vertical = 10.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Column(Modifier.weight(1f)) {
                    Text(formatMoney(expense.amountAgorot), fontWeight = FontWeight.SemiBold)
                    if (expense.note.isNotBlank()) {
                        Text(expense.note, style = MaterialTheme.typography.bodyMedium)
                    }
                    Text(formatTime(expense.createdAtMs), style = MaterialTheme.typography.labelSmall)
                }
                TextButton(onClick = onDelete) { Text("מחק") }
            }
        }
    }

    companion object {
        private const val DRIVE_FILE_SCOPE = "https://www.googleapis.com/auth/drive.file"
        private const val STATE_RESUME_DRIVE = "resume_drive_sync"
    }
}

private val moneyFormat = NumberFormat.getCurrencyInstance(Locale("he", "IL")).apply {
    maximumFractionDigits = 2
    minimumFractionDigits = 0
}
private val timeFormat = DateTimeFormatter.ofPattern("HH:mm")

private fun formatMoney(agorot: Int): String = moneyFormat.format(agorot / 100.0)

private fun formatTime(ms: Long): String =
    Instant.ofEpochMilli(ms).atZone(ZoneId.systemDefault()).toLocalTime().format(timeFormat)

private val Heebo = FontFamily(Font(R.font.heebo))

@Composable
private fun CreditTheme(content: @Composable () -> Unit) {
    val colors = if (isSystemInDarkTheme()) {
        darkColorScheme(
            primary = Color(0xFF7DCEA0),
            secondary = Color(0xFFA8D5BA),
            background = Color(0xFF121816),
            surface = Color(0xFF1A221E),
        )
    } else {
        lightColorScheme(
            primary = Color(0xFF1B7A45),
            secondary = Color(0xFF3D8B5F),
            background = Color(0xFFF4F7F5),
            surface = Color(0xFFFFFFFF),
        )
    }
    val base = Typography()
    val typography = Typography(
        displaySmall = base.displaySmall.copy(fontFamily = Heebo),
        headlineMedium = base.headlineMedium.copy(fontFamily = Heebo, fontWeight = FontWeight.Bold),
        titleMedium = base.titleMedium.copy(fontFamily = Heebo, fontWeight = FontWeight.SemiBold),
        bodyLarge = base.bodyLarge.copy(fontFamily = Heebo),
        bodyMedium = base.bodyMedium.copy(fontFamily = Heebo),
        bodySmall = base.bodySmall.copy(fontFamily = Heebo),
        labelLarge = base.labelLarge.copy(fontFamily = Heebo),
        labelSmall = base.labelSmall.copy(fontFamily = Heebo),
    )
    MaterialTheme(colorScheme = colors, typography = typography, content = content)
}
