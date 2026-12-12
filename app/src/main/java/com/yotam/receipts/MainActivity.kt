package com.yotam.receipts

import android.content.Intent
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.provider.Settings
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.core.content.FileProvider
import java.io.File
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
import androidx.lifecycle.lifecycleScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.text.NumberFormat
import java.time.Instant
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import java.util.Locale

class MainActivity : ComponentActivity() {

    private lateinit var store: ExpenseStore
    private var expenses by mutableStateOf<List<Expense>>(emptyList())
    private var remainingAgorot by mutableStateOf(ExpenseStore.DAILY_CREDIT_AGOROT)
    private var openingAgorot by mutableStateOf(ExpenseStore.DAILY_CREDIT_AGOROT)
    private var carriedAgorot by mutableStateOf(0)
    private var versionName by mutableStateOf("")
    private var updateMessage by mutableStateOf<String?>(null)
    private var updateBusy by mutableStateOf(false)
    private var pendingUpdate by mutableStateOf<UpdateInfo?>(null)
    private var waitingInstallPermission = false

    override fun onCreate(savedInstanceState: Bundle?) {
        enableEdgeToEdge()
        super.onCreate(savedInstanceState)
        store = ExpenseStore(this)
        versionName = packageManager.getPackageInfo(packageName, 0).versionName.orEmpty()
        refresh()

        setContent {
            CreditTheme {
                CompositionLocalProvider(LocalLayoutDirection provides LayoutDirection.Rtl) {
                    Screen()
                }
            }
        }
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
    }

    private fun addExpense(amountText: String, note: String): String? {
        val normalized = amountText.trim().replace(',', '.')
        val amount = normalized.toDoubleOrNull()
        if (amount == null || amount <= 0) return "הזן סכום תקין"
        if (amount > 100_000) return "סכום גדול מדי"
        store.add(amount, note)
        refresh()
        return null
    }

    private fun deleteExpense(id: String) {
        store.delete(id)
        refresh()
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
            } catch (e: Exception) {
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
        updateMessage = "מוריד מ-GitHub…"
        lifecycleScope.launch {
            try {
                val apk = withContext(Dispatchers.IO) {
                    val dir = File(cacheDir, "updates").apply { mkdirs() }
                    val file = File(dir, "update.apk")
                    UpdateChecker().downloadApk(apkUrl, file)
                    file
                }
                updateMessage = "פותח התקנה…"
                val uri = FileProvider.getUriForFile(this@MainActivity, "$packageName.fileprovider", apk)
                val intent = Intent(Intent.ACTION_VIEW).apply {
                    setDataAndType(uri, "application/vnd.android.package-archive")
                    addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
                    addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
                }
                startActivity(intent)
                pendingUpdate = null
                updateMessage = "אשר התקנה במסך הבא"
            } catch (e: Exception) {
                updateMessage = "העדכון נכשל: ${e.message?.take(80)}"
            } finally {
                updateBusy = false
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
                // In RTL, last child sits on the visual left — update button top-left.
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
                    IconButton(
                        onClick = { checkForUpdate() },
                        enabled = !updateBusy,
                    ) {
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
