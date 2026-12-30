package com.yotam.receipts

import android.content.Intent
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.provider.Settings
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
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
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.FilterChip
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
import com.google.android.gms.common.api.ApiException
import com.google.android.gms.common.api.CommonStatusCodes
import java.io.File
import java.text.NumberFormat
import java.time.Instant
import java.time.LocalDate
import java.time.YearMonth
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import java.util.Locale
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

class MainActivity : ComponentActivity() {

    private lateinit var store: ExpenseStore
    private lateinit var driveSync: DriveSync
    private lateinit var driveAuth: DriveAuth
    private var selectedDay by mutableStateOf(LocalDate.now())
    private var calendarMonth by mutableStateOf(YearMonth.now())
    private var showCalendar by mutableStateOf(false)
    private var monthTotals by mutableStateOf<Map<LocalDate, ExpenseStore.DayTotal>>(emptyMap())
    private var expenses by mutableStateOf<List<Expense>>(emptyList())
    private var remainingAgorot by mutableStateOf(0)
    private var openingAgorot by mutableStateOf(0)
    private var carriedAgorot by mutableStateOf(0)
    private var dailyCreditAgorot by mutableStateOf(0)
    private var creditPeriod by mutableStateOf(BudgetPeriod.DAY)
    private var fuelState by mutableStateOf(BudgetState(0, BudgetPeriod.DAY, 0, 0))
    private var healthState by mutableStateOf(BudgetState(0, BudgetPeriod.DAY, 0, 0))
    private var homeState by mutableStateOf(BudgetState(0, BudgetPeriod.DAY, 0, 0))
    private var vacationState by mutableStateOf(BudgetState(0, BudgetPeriod.ONCE, 0, 0))
    private var showSettings by mutableStateOf(false)
    private var versionName by mutableStateOf("")
    private var updateMessage by mutableStateOf<String?>(null)
    private var updateBusy by mutableStateOf(false)
    private var pendingUpdate by mutableStateOf<UpdateInfo?>(null)
    private var waitingInstallPermission = false
    private var driveStatus by mutableStateOf("Drive לא מחובר")
    private var driveBusy by mutableStateOf(false)
    private var driveFolderUrl by mutableStateOf<String?>(null)
    private var driveSetupHint by mutableStateOf<String?>(null)
    private var installReceiver: BroadcastReceiver? = null

    private val signInLauncher =
        registerForActivityResult(ActivityResultContracts.StartActivityForResult()) { result ->
            lifecycleScope.launch {
                try {
                    // Even on RESULT_CANCELED, Google often embeds ApiException (e.g. status 10 = bad OAuth client).
                    val account = driveAuth.accountFromSignInIntent(result.data)
                    continueWithAccount(account)
                } catch (e: Exception) {
                    driveBusy = false
                    driveStatus = if (result.resultCode != RESULT_OK && e !is ApiException) {
                        "בחירת חשבון בוטלה"
                    } else {
                        describeDriveError(e)
                    }
                    driveSetupHint = cloudSetupHint()
                }
            }
        }

    private val consentLauncher =
        registerForActivityResult(ActivityResultContracts.StartActivityForResult()) { result ->
            if (result.resultCode != RESULT_OK) {
                driveBusy = false
                driveStatus = "לא אושרה גישה ל-Drive"
                return@registerForActivityResult
            }
            lifecycleScope.launch {
                val account = driveAuth.lastAccount()
                if (account == null) {
                    driveBusy = false
                    driveStatus = "אין חשבון מחובר — נסה שוב"
                    return@launch
                }
                continueWithAccount(account)
            }
        }

    override fun onCreate(savedInstanceState: Bundle?) {
        enableEdgeToEdge()
        super.onCreate(savedInstanceState)
        store = ExpenseStore(this)
        driveSync = DriveSync(this, store)
        driveAuth = DriveAuth(this)
        versionName = packageManager.getPackageInfo(packageName, 0).versionName.orEmpty()
        driveFolderUrl = driveSync.folderUrl
        if (driveFolderUrl != null) driveStatus = "מחובר ל-Drive"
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
        expenses = store.forDay(selectedDay)
        monthTotals = store.totalsForMonth(calendarMonth)
        remainingAgorot = store.remainingPeriodAgorot()
        openingAgorot = store.openingPeriodAgorot()
        carriedAgorot = store.carriedOverAgorot()
        dailyCreditAgorot = store.dailyCreditAgorot
        creditPeriod = store.creditPeriod
        fuelState = store.fuelState()
        healthState = store.healthState()
        homeState = store.homeState()
        vacationState = store.vacationState()
        if (!store.isConfigured) showSettings = true
        driveFolderUrl = driveSync.folderUrl
    }

    private fun selectDay(day: LocalDate) {
        selectedDay = day
        calendarMonth = YearMonth.from(day)
        refresh()
    }

    private fun parseAmount(amountText: String): Pair<Double?, String?> {
        val amount = amountText.trim().replace(',', '.').toDoubleOrNull()
        return when {
            amount == null || amount <= 0 -> null to "הזן סכום תקין"
            amount > 100_000 -> null to "סכום גדול מדי"
            else -> amount to null
        }
    }

    private fun addExpense(amountText: String, note: String, category: ExpenseCategory): String? {
        val (amount, err) = parseAmount(amountText)
        if (amount == null) return err
        store.add(amount, note, category)
        refresh()
        syncDrive(showErrors = false)
        return null
    }

    private fun updateExpense(id: String, amountText: String, note: String, category: ExpenseCategory): String? {
        val (amount, err) = parseAmount(amountText)
        if (amount == null) return err
        store.update(id, amount, note, category)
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
        driveSetupHint = null
        if (showErrors) driveStatus = "מסנכרן ל-Drive…"
        lifecycleScope.launch {
            try {
                beginDriveSync(interactive = showErrors)
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                driveBusy = false
                if (showErrors) {
                    driveStatus = describeDriveError(e)
                    driveSetupHint = cloudSetupHint()
                }
            }
        }
    }

    private suspend fun trySilentDriveSync() {
        try {
            beginDriveSync(interactive = false)
        } catch (_: Exception) {
            driveBusy = false
        }
    }

    private suspend fun beginDriveSync(interactive: Boolean) {
        val existing = driveAuth.lastAccount()
        if (existing != null) {
            continueWithAccount(existing)
            return
        }
        if (!interactive) {
            driveBusy = false
            return
        }
        driveStatus = "בוחר חשבון Google…"
        signInLauncher.launch(driveAuth.signInIntent())
        // Continuation in signInLauncher / consentLauncher.
    }

    private suspend fun continueWithAccount(account: com.google.android.gms.auth.api.signin.GoogleSignInAccount) {
        when (val tokenResult = driveAuth.accessTokenFor(account)) {
            is DriveAuth.TokenResult.Success -> pushPullWithToken(tokenResult.token)
            is DriveAuth.TokenResult.NeedsUserConsent -> {
                val intent = tokenResult.intent
                if (intent == null) {
                    driveBusy = false
                    driveStatus = "צריך אישור Drive אבל לא התקבל מסך אישור"
                    driveSetupHint = cloudSetupHint()
                } else {
                    driveStatus = "מאשר גישה ל-Drive…"
                    consentLauncher.launch(intent)
                }
            }
            is DriveAuth.TokenResult.Failed -> {
                driveBusy = false
                driveStatus = tokenResult.message
                driveSetupHint = cloudSetupHint()
            }
        }
    }

    private suspend fun pushPullWithToken(token: String) {
        try {
            driveStatus = "מעלה ל-Drive…"
            withContext(Dispatchers.IO) { driveSync.sync(token) }
            refresh()
            driveStatus = "סונכרן ל-Drive ✓"
            driveSetupHint = null
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            driveStatus = describeDriveError(e)
            driveSetupHint = cloudSetupHint()
        } finally {
            driveBusy = false
        }
    }

    private fun cloudSetupHint(): String {
        val sha1 = AppSigning.sha1(this)
        return "אם Access blocked / 403: ב-Google Cloud → Audience\n" +
            "Publish app — או הוסף Test user את המייל שבחרת.\n" +
            "Android client: $packageName\nSHA-1: $sha1"
    }

    private fun describeDriveError(e: Exception): String = when {
        e is ApiException && e.statusCode == CommonStatusCodes.DEVELOPER_ERROR ->
            "שגיאת רישום (10): Android Client ב-Google Cloud לא תואם לחתימה"
        e is ApiException && e.statusCode == CommonStatusCodes.NETWORK_ERROR -> "אין חיבור לרשת"
        e is ApiException && e.statusCode == 12501 ->
            "הגישה נחסמה (403). הוסף Test user או פרסם את האפליקציה ב-Audience"
        e is ApiException -> "שגיאת Google (${e.statusCode}): ${e.message?.take(80)}"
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
        var category by remember { mutableStateOf(ExpenseCategory.PERSONAL) }
        var expenseEditing by remember { mutableStateOf<Expense?>(null) }
        var showBudgets by remember { mutableStateOf(false) }

        Surface(Modifier.fillMaxSize(), color = MaterialTheme.colorScheme.background) {
            if (showCalendar) {
                CalendarScreen(
                    onBack = {
                        showCalendar = false
                        selectDay(LocalDate.now())
                    },
                    onEditRequest = { expenseEditing = it },
                )
            } else {
                // Single LazyColumn so the whole home screen (form + expenses) scrolls.
                LazyColumn(
                    Modifier
                        .fillMaxSize()
                        .systemBarsPadding()
                        .imePadding()
                        .padding(horizontal = 20.dp),
                    verticalArrangement = Arrangement.spacedBy(12.dp),
                    contentPadding = androidx.compose.foundation.layout.PaddingValues(vertical = 20.dp),
                ) {
                    item {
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
                            IconButton(onClick = {
                                calendarMonth = YearMonth.now()
                                monthTotals = store.totalsForMonth(calendarMonth)
                                selectDay(LocalDate.now())
                                showCalendar = true
                            }) {
                                Text("📅", fontSize = 20.sp)
                            }
                            IconButton(onClick = { showSettings = true }) {
                                Text("⚙", fontSize = 22.sp)
                            }
                            IconButton(onClick = { checkForUpdate() }, enabled = !updateBusy) {
                                if (updateBusy) {
                                    CircularProgressIndicator(Modifier.size(22.dp), strokeWidth = 2.dp)
                                } else {
                                    Text("↻", fontSize = 26.sp, fontWeight = FontWeight.Bold)
                                }
                            }
                        }
                    }

                    updateMessage?.let { msg ->
                        item { Text(msg, style = MaterialTheme.typography.bodySmall) }
                    }

                    item {
                        Text(
                            creditPeriod.addedHint(formatMoney(dailyCreditAgorot)),
                            style = MaterialTheme.typography.bodyMedium,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                    }

                    item { RemainingCard(remainingAgorot, openingAgorot, carriedAgorot) }
                    item {
                        TextButton(onClick = { showBudgets = !showBudgets }) {
                            Text(if (showBudgets) "הסתר תקציבים" else "הצג תקציבים")
                        }
                    }
                    if (showBudgets) {
                        item { BudgetCard("דלק", fuelState, Color(0xFFFFF4D6), Color(0xFF8A5A00)) }
                        item { BudgetCard("בריאות", healthState, Color(0xFFE5F6F3), Color(0xFF0F6B5C)) }
                        item {
                            if (homeState.amount > 0) {
                                BudgetCard("בית", homeState, Color(0xFFF3EEE6), Color(0xFF6B4F2A))
                            } else {
                                HomeSpendCard(homeState)
                            }
                        }
                        item { BudgetCard("חופשה", vacationState, Color(0xFFE6F0FA), Color(0xFF1A4F80)) }
                    }

                    item {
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
                    }
                    item {
                        OutlinedTextField(
                            value = note,
                            onValueChange = { note = it; formError = null },
                            label = { Text("הערה, למשל: קפה / סופר") },
                            singleLine = true,
                            modifier = Modifier.fillMaxWidth(),
                        )
                    }
                    item { CategoryChips(category, onSelect = { category = it }) }
                    categoryHint(category)?.let { hint ->
                        item {
                            Text(
                                hint,
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                            )
                        }
                    }
                    formError?.let { err ->
                        item {
                            Text(err, color = MaterialTheme.colorScheme.error, style = MaterialTheme.typography.bodySmall)
                        }
                    }
                    item {
                        Button(
                            onClick = {
                                val err = addExpense(amount, note, category)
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
                            Text(
                                when (category) {
                                    ExpenseCategory.PERSONAL -> "רשום הוצאה"
                                    ExpenseCategory.FUEL -> "רשום הוצאת דלק"
                                    ExpenseCategory.HEALTH -> "רשום הוצאת בריאות"
                                    ExpenseCategory.VACATION -> "רשום הוצאת חופשה"
                                    ExpenseCategory.HOME -> "רשום הוצאת בית"
                                },
                            )
                        }
                    }

                    item {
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
                    }
                    item { Text(driveStatus, style = MaterialTheme.typography.bodySmall) }
                    driveSetupHint?.let { hint ->
                        item {
                            Text(hint, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.error)
                        }
                    }
                    driveFolderUrl?.let { url ->
                        item {
                            TextButton(onClick = { openUrl(url) }) { Text("פתח תיקייה ב-Drive") }
                        }
                    }

                    item {
                        HorizontalDivider(Modifier.padding(vertical = 4.dp))
                        Text(
                            "ההוצאות של היום",
                            style = MaterialTheme.typography.titleMedium,
                            fontWeight = FontWeight.SemiBold,
                        )
                    }

                    if (expenses.isEmpty()) {
                        item {
                            Text(
                                "עדיין אין הוצאות היום.",
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                            )
                        }
                    }
                    items(expenses, key = { it.id }) { expense ->
                        ExpenseRow(
                            expense = expense,
                            onClick = { expenseEditing = expense },
                        )
                    }
                }
            }
        }

        expenseEditing?.let { expense ->
            EditExpenseDialog(expense = expense, onDone = { expenseEditing = null })
        }

        if (showSettings) {
            AmountsSettingsDialog(
                canDismiss = store.isConfigured,
                onDone = { showSettings = false },
            )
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
    private fun CalendarScreen(
        onBack: () -> Unit,
        onEditRequest: (Expense) -> Unit,
    ) {
        val dayTitle = if (selectedDay == LocalDate.now()) {
            "ההוצאות של היום"
        } else {
            "הוצאות ${selectedDay.format(dayTitleFormat)}"
        }
        LazyColumn(
            Modifier
                .fillMaxSize()
                .systemBarsPadding()
                .padding(horizontal = 20.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp),
            contentPadding = androidx.compose.foundation.layout.PaddingValues(vertical = 20.dp),
        ) {
            item {
                Row(
                    Modifier.fillMaxWidth(),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    TextButton(onClick = onBack) { Text("→ חזרה") }
                    Text(
                        "לוח שנה",
                        style = MaterialTheme.typography.headlineSmall,
                        fontWeight = FontWeight.Bold,
                        modifier = Modifier.weight(1f),
                    )
                }
            }

            item {
                MonthCalendar(
                    month = calendarMonth,
                    selectedDay = selectedDay,
                    totals = monthTotals,
                    onMonthChange = {
                        calendarMonth = it
                        monthTotals = store.totalsForMonth(it)
                    },
                    onDayClick = { day -> selectDay(day) },
                    formatShekels = ::compactShekels,
                )
            }

            item { MonthSummary() }

            item {
                Text(
                    "לחץ על יום כדי לראות הוצאות, ועל הוצאה כדי לערוך אותה. הסכום בתא = סה״כ אותו יום.",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }

            item {
                Row(
                    Modifier.fillMaxWidth(),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.SpaceBetween,
                ) {
                    Text(dayTitle, style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.SemiBold)
                    if (selectedDay != LocalDate.now()) {
                        TextButton(onClick = { selectDay(LocalDate.now()) }) { Text("היום") }
                    }
                }
            }

            if (expenses.isEmpty()) {
                item {
                    Text(
                        "אין הוצאות ביום הזה.",
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
            }
            items(expenses, key = { it.id }) { expense ->
                ExpenseRow(expense = expense, onClick = { onEditRequest(expense) })
            }
        }
    }

    @Composable
    private fun MonthSummary() {
        val days = monthTotals.values
        val byCategory = listOf(
            ExpenseCategory.PERSONAL to days.sumOf { it.personalAgorot },
            ExpenseCategory.FUEL to days.sumOf { it.fuelAgorot },
            ExpenseCategory.HEALTH to days.sumOf { it.healthAgorot },
            ExpenseCategory.VACATION to days.sumOf { it.vacationAgorot },
            ExpenseCategory.HOME to days.sumOf { it.homeAgorot },
        )
        Card(Modifier.fillMaxWidth()) {
            Column(Modifier.padding(horizontal = 12.dp, vertical = 8.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
                    Text("סה״כ הוצאות החודש", fontWeight = FontWeight.SemiBold)
                    Text(formatMoney(byCategory.sumOf { it.second }), fontWeight = FontWeight.Bold)
                }
                byCategory.chunked(2).forEach { pair ->
                    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(16.dp)) {
                        pair.forEach { (category, total) ->
                            Row(Modifier.weight(1f), horizontalArrangement = Arrangement.SpaceBetween) {
                                Text(category.label, style = MaterialTheme.typography.bodySmall)
                                Text(formatMoney(total), style = MaterialTheme.typography.bodySmall, fontWeight = FontWeight.Medium)
                            }
                        }
                    }
                }
            }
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
                    (if (over) "חריגה " else "נותר ") + creditPeriod.nowLabel,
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
    private fun HomeSpendCard(state: BudgetState) {
        val spent = state.opening - state.remaining
        Card(
            colors = CardDefaults.cardColors(containerColor = Color(0xFFF3EEE6)),
            modifier = Modifier.fillMaxWidth(),
        ) {
            Column(Modifier.padding(16.dp)) {
                Text(
                    "בית · ${state.period.label} · הוצא",
                    color = Color(0xFF6B4F2A),
                    style = MaterialTheme.typography.labelLarge,
                )
                Text(
                    formatMoney(spent),
                    color = Color(0xFF6B4F2A),
                    style = MaterialTheme.typography.headlineMedium,
                    fontWeight = FontWeight.Bold,
                )
                Text(
                    "עדיין אין תקציב בית. אפשר להגדיר אותו בהגדרות.",
                    color = Color(0xFF6B4F2A).copy(alpha = 0.85f),
                    style = MaterialTheme.typography.bodySmall,
                )
            }
        }
    }

    @Composable
    private fun BudgetCard(name: String, state: BudgetState, okContainer: Color, okOn: Color) {
        val over = state.remaining < 0
        val container = if (over) Color(0xFFFFE8E6) else okContainer
        val on = if (over) Color(0xFFB3261E) else okOn
        Card(
            colors = CardDefaults.cardColors(containerColor = container),
            modifier = Modifier.fillMaxWidth(),
        ) {
            Column(Modifier.padding(16.dp)) {
                Text(
                    "$name · ${state.period.label} · " + if (over) "חריגה" else "נותר",
                    color = on,
                    style = MaterialTheme.typography.labelLarge,
                )
                Text(
                    formatMoney(state.remaining),
                    color = on,
                    style = MaterialTheme.typography.headlineMedium,
                    fontWeight = FontWeight.Bold,
                )
                Text(
                    "מתוך ${formatMoney(state.opening)}",
                    color = on.copy(alpha = 0.85f),
                    style = MaterialTheme.typography.bodySmall,
                )
                if (state.carried != 0) {
                    val carryLabel = if (state.carried > 0) {
                        "כולל יתרה שעברה: ${formatMoney(state.carried)}"
                    } else {
                        "אחרי חריגה קודמת: ${formatMoney(state.carried)}"
                    }
                    Text(carryLabel, color = on.copy(alpha = 0.85f), style = MaterialTheme.typography.bodySmall)
                }
            }
        }
    }

    @Composable
    private fun CategoryChips(selected: ExpenseCategory, onSelect: (ExpenseCategory) -> Unit) {
        Row(
            Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()),
            horizontalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            ExpenseCategory.entries.forEach { cat ->
                FilterChip(
                    selected = selected == cat,
                    onClick = { onSelect(cat) },
                    label = { Text(cat.label) },
                )
            }
        }
    }

    private fun categoryHint(category: ExpenseCategory): String? = when (category) {
        ExpenseCategory.PERSONAL -> null
        ExpenseCategory.FUEL ->
            "הוצאות דלק יורדות מתקציב ${fuelState.period.label} של ${formatMoney(fuelState.amount)}, ולא מהקרדיט."
        ExpenseCategory.HEALTH ->
            "הוצאות בריאות יורדות מתקציב ${healthState.period.label} של ${formatMoney(healthState.amount)}, ולא מהקרדיט."
        ExpenseCategory.VACATION ->
            "הוצאות חופשה יורדות מתקציב ${vacationState.period.label} של ${formatMoney(vacationState.amount)}, ולא מהקרדיט."
        ExpenseCategory.HOME -> if (homeState.amount > 0) {
            "הוצאות בית יורדות מתקציב ${homeState.period.label} של ${formatMoney(homeState.amount)}, ולא מהקרדיט."
        } else {
            "הוצאות בית נשמרות בתיעוד, ולא יורדות מהקרדיט."
        }
    }

    private fun shekelsText(agorot: Int): String {
        if (agorot == 0) return ""
        val v = agorot / 100.0
        return if (v == v.toLong().toDouble()) v.toLong().toString() else "%.2f".format(Locale.US, v)
    }

    @Composable
    private fun BudgetField(
        name: String,
        value: String,
        onValue: (String) -> Unit,
        period: BudgetPeriod,
        onPeriod: (BudgetPeriod) -> Unit,
        options: List<BudgetPeriod> = BudgetPeriod.recurring,
    ) {
        Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
            OutlinedTextField(
                value = value,
                onValueChange = { onValue(it.filter { ch -> ch.isDigit() || ch == '.' || ch == ',' }) },
                label = { Text("$name (₪)") },
                singleLine = true,
                keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Decimal),
                modifier = Modifier.fillMaxWidth(),
            )
            Row(
                Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()),
                horizontalArrangement = Arrangement.spacedBy(6.dp),
            ) {
                options.forEach { option ->
                    FilterChip(
                        selected = period == option,
                        onClick = { onPeriod(option) },
                        label = { Text(option.label) },
                    )
                }
            }
        }
    }

    @Composable
    private fun AmountsSettingsDialog(canDismiss: Boolean, onDone: () -> Unit) {
        var credit by remember { mutableStateOf(shekelsText(store.dailyCreditAgorot)) }
        var fuel by remember { mutableStateOf(shekelsText(store.fuelBudgetAgorot)) }
        var health by remember { mutableStateOf(shekelsText(store.healthBudgetAgorot)) }
        var home by remember { mutableStateOf(shekelsText(store.homeBudgetAgorot)) }
        var vacation by remember { mutableStateOf(shekelsText(store.vacationPotAgorot)) }
        var creditP by remember { mutableStateOf(store.creditPeriod) }
        var fuelP by remember { mutableStateOf(store.fuelPeriod) }
        var healthP by remember { mutableStateOf(store.healthPeriod) }
        var homeP by remember { mutableStateOf(store.homePeriod) }
        var vacationP by remember { mutableStateOf(store.vacationPeriod) }
        var error by remember { mutableStateOf<String?>(null) }

        fun parse(s: String): Double? =
            if (s.isBlank()) 0.0 else s.trim().replace(',', '.').toDoubleOrNull()?.takeIf { it >= 0 }

        AlertDialog(
            onDismissRequest = { if (canDismiss) onDone() },
            title = { Text("הגדרת תקציבים") },
            text = {
                Column(
                    Modifier.verticalScroll(rememberScrollState()),
                    verticalArrangement = Arrangement.spacedBy(12.dp),
                ) {
                    Text(
                        "הסכומים נשמרים רק בטלפון (וב-Drive הפרטי שלך), לא בקוד.",
                        style = MaterialTheme.typography.bodySmall,
                    )
                    BudgetField("קרדיט", credit, { credit = it; error = null }, creditP, { creditP = it })
                    BudgetField("דלק", fuel, { fuel = it; error = null }, fuelP, { fuelP = it })
                    BudgetField("בריאות", health, { health = it; error = null }, healthP, { healthP = it })
                    BudgetField("בית", home, { home = it; error = null }, homeP, { homeP = it })
                    BudgetField(
                        "חופשה", vacation, { vacation = it; error = null }, vacationP, { vacationP = it },
                        options = BudgetPeriod.recurring + BudgetPeriod.ONCE,
                    )
                    error?.let {
                        Text(it, color = MaterialTheme.colorScheme.error, style = MaterialTheme.typography.bodySmall)
                    }
                }
            },
            confirmButton = {
                TextButton(onClick = {
                    val c = parse(credit)
                    val f = parse(fuel)
                    val h = parse(health)
                    val m = parse(home)
                    val v = parse(vacation)
                    if (c == null || f == null || h == null || m == null || v == null) {
                        error = "הזן סכומים תקינים"
                        return@TextButton
                    }
                    store.setAmounts(c, creditP, f, fuelP, h, healthP, m, homeP, v, vacationP)
                    refresh()
                    syncDrive(showErrors = false)
                    onDone()
                }) { Text("שמור") }
            },
            dismissButton = if (canDismiss) {
                { TextButton(onClick = onDone) { Text("ביטול") } }
            } else {
                null
            },
        )
    }

    @Composable
    private fun EditExpenseDialog(expense: Expense, onDone: () -> Unit) {
        var amount by remember(expense.id) {
            mutableStateOf(
                (expense.amountAgorot / 100.0).let {
                    if (it == it.toLong().toDouble()) it.toLong().toString() else "%.2f".format(Locale.US, it)
                },
            )
        }
        var note by remember(expense.id) { mutableStateOf(expense.note) }
        var category by remember(expense.id) { mutableStateOf(expense.category) }
        var error by remember(expense.id) { mutableStateOf<String?>(null) }
        var confirmDelete by remember(expense.id) { mutableStateOf(false) }

        if (confirmDelete) {
            AlertDialog(
                onDismissRequest = { confirmDelete = false },
                title = { Text("למחוק הוצאה?") },
                text = {
                    Text(
                        buildString {
                            append(formatMoney(expense.amountAgorot))
                            if (expense.note.isNotBlank()) append(" — ${expense.note}")
                            append(" (${expense.category.label})")
                        },
                    )
                },
                confirmButton = {
                    TextButton(onClick = {
                        deleteExpense(expense.id)
                        onDone()
                    }) { Text("מחק", color = MaterialTheme.colorScheme.error) }
                },
                dismissButton = {
                    TextButton(onClick = { confirmDelete = false }) { Text("ביטול") }
                },
            )
            return
        }

        AlertDialog(
            onDismissRequest = onDone,
            title = { Text("עריכת הוצאה") },
            text = {
                Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                    OutlinedTextField(
                        value = amount,
                        onValueChange = {
                            amount = it.filter { ch -> ch.isDigit() || ch == '.' || ch == ',' }
                            error = null
                        },
                        label = { Text("סכום (₪)") },
                        singleLine = true,
                        keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Decimal),
                        modifier = Modifier.fillMaxWidth(),
                    )
                    OutlinedTextField(
                        value = note,
                        onValueChange = { note = it },
                        label = { Text("הערה") },
                        singleLine = true,
                        modifier = Modifier.fillMaxWidth(),
                    )
                    Text("קטגוריה", style = MaterialTheme.typography.labelLarge)
                    CategoryChips(category, onSelect = { category = it })
                    error?.let {
                        Text(it, color = MaterialTheme.colorScheme.error, style = MaterialTheme.typography.bodySmall)
                    }
                }
            },
            confirmButton = {
                TextButton(onClick = {
                    val err = updateExpense(expense.id, amount, note, category)
                    if (err != null) error = err else onDone()
                }) { Text("שמור") }
            },
            dismissButton = {
                Row {
                    TextButton(onClick = { confirmDelete = true }) {
                        Text("מחק", color = MaterialTheme.colorScheme.error)
                    }
                    TextButton(onClick = onDone) { Text("ביטול") }
                }
            },
        )
    }

    @Composable
    private fun ExpenseRow(expense: Expense, onClick: () -> Unit) {
        Card(
            Modifier
                .fillMaxWidth()
                .clickable(onClick = onClick),
        ) {
            Row(
                Modifier.padding(horizontal = 12.dp, vertical = 10.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Column(Modifier.weight(1f)) {
                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        Text(formatMoney(expense.amountAgorot), fontWeight = FontWeight.SemiBold)
                        if (!expense.isPersonal) {
                            Text(
                                expense.category.label,
                                color = MaterialTheme.colorScheme.primary,
                                style = MaterialTheme.typography.labelMedium,
                            )
                        }
                    }
                    if (expense.note.isNotBlank()) {
                        Text(expense.note, style = MaterialTheme.typography.bodyMedium)
                    }
                    Text(
                        "${formatTime(expense.createdAtMs)} · לחץ לעריכה",
                        style = MaterialTheme.typography.labelSmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
            }
        }
    }

}

private val moneyFormat = NumberFormat.getCurrencyInstance(Locale("he", "IL")).apply {
    maximumFractionDigits = 2
    minimumFractionDigits = 0
}
private val timeFormat = DateTimeFormatter.ofPattern("HH:mm")
private val dayTitleFormat = DateTimeFormatter.ofPattern("d/M/yyyy")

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
