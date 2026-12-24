package com.yotam.receipts

import android.content.Context
import org.json.JSONArray
import org.json.JSONObject
import java.time.Instant
import java.time.LocalDate
import java.time.YearMonth
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import java.util.UUID

enum class ExpenseCategory(val label: String) {
    PERSONAL("קרדיט יומי"), // נספר מול הקרדיט היומי
    VACATION("חופשה"),      // יורד מקופת החופשה, לא מהקרדיט היומי
    HOME("בית"),            // הוצאות לבית — לא יורדות מהקרדיט
}

data class Expense(
    val id: String,
    val amountAgorot: Int,
    val note: String,
    val createdAtMs: Long,
    val category: ExpenseCategory = ExpenseCategory.PERSONAL,
) {
    val day: LocalDate
        get() = Instant.ofEpochMilli(createdAtMs).atZone(ZoneId.systemDefault()).toLocalDate()

    val isHome: Boolean get() = category == ExpenseCategory.HOME
    val isPersonal: Boolean get() = category == ExpenseCategory.PERSONAL
}

class ExpenseStore(context: Context) {
    private val prefs = context.getSharedPreferences(PREFS, Context.MODE_PRIVATE)

    fun all(): List<Expense> {
        val raw = prefs.getString(KEY_EXPENSES, "[]") ?: "[]"
        val arr = JSONArray(raw)
        return buildList {
            for (i in 0 until arr.length()) {
                add(expenseFromJson(arr.getJSONObject(i)))
            }
        }.sortedByDescending { it.createdAtMs }
    }

    fun add(amountShekels: Double, note: String, category: ExpenseCategory): Expense {
        val expense = Expense(
            id = UUID.randomUUID().toString(),
            amountAgorot = Math.round(amountShekels * 100).toInt(),
            note = note.trim(),
            createdAtMs = System.currentTimeMillis(),
            category = category,
        )
        save(listOf(expense) + all())
        ensureSettled()
        return expense
    }

    fun delete(id: String) {
        save(all().filterNot { it.id == id })
        // Recalculate after mutation so deleting yesterday restores today's carryover.
        ensureSettled()
    }

    fun update(id: String, amountShekels: Double, note: String, category: ExpenseCategory) {
        save(
            all().map {
                if (it.id == id) {
                    it.copy(
                        amountAgorot = Math.round(amountShekels * 100).toInt(),
                        note = note.trim(),
                        category = category,
                    )
                } else {
                    it
                }
            },
        )
        ensureSettled()
    }

    /** Amounts live only on the device (and the user's private Drive), never in the repo or APK. */
    val isConfigured: Boolean
        get() = prefs.contains(KEY_DAILY_CREDIT) && prefs.contains(KEY_VACATION_POT)

    val dailyCreditAgorot: Int get() = prefs.getInt(KEY_DAILY_CREDIT, 0)

    val vacationPotAgorot: Int get() = prefs.getInt(KEY_VACATION_POT, 0)

    fun setAmounts(dailyShekels: Double, vacationShekels: Double) {
        prefs.edit()
            .putInt(KEY_DAILY_CREDIT, Math.round(dailyShekels * 100).toInt())
            .putInt(KEY_VACATION_POT, Math.round(vacationShekels * 100).toInt())
            .apply()
        touchUpdatedAt()
        ensureSettled()
    }

    fun vacationRemainingAgorot(): Int =
        vacationPotAgorot - all().filter { it.category == ExpenseCategory.VACATION }.sumOf { it.amountAgorot }

    fun today(): List<Expense> = forDay(LocalDate.now())

    fun forDay(day: LocalDate): List<Expense> {
        ensureSettled()
        return all().filter { it.day == day }
    }

    data class DayTotal(
        val personalAgorot: Int,
        val vacationAgorot: Int,
        val homeAgorot: Int,
    ) {
        val totalAgorot: Int get() = personalAgorot + vacationAgorot + homeAgorot
    }

    /** Totals per day in [month], for calendar cells. */
    fun totalsForMonth(month: YearMonth): Map<LocalDate, DayTotal> {
        ensureSettled()
        val start = month.atDay(1)
        val end = month.atEndOfMonth()
        val map = linkedMapOf<LocalDate, DayTotal>()
        all().filter { it.day in start..end }.groupBy { it.day }.forEach { (day, list) ->
            map[day] = DayTotal(
                personalAgorot = list.filter { it.isPersonal }.sumOf { it.amountAgorot },
                vacationAgorot = list.filter { it.category == ExpenseCategory.VACATION }.sumOf { it.amountAgorot },
                homeAgorot = list.filter { it.isHome }.sumOf { it.amountAgorot },
            )
        }
        return map
    }

    fun openingTodayAgorot(): Int {
        ensureSettled()
        return prefs.getInt(KEY_OPENING, dailyCreditAgorot)
    }

    /** Only personal expenses reduce the daily credit. */
    fun remainingTodayAgorot(): Int =
        openingTodayAgorot() - today().filter { it.isPersonal }.sumOf { it.amountAgorot }

    fun carriedOverAgorot(): Int = openingTodayAgorot() - dailyCreditAgorot

    fun localUpdatedAt(): Long = prefs.getLong(KEY_UPDATED_AT, 0L)

    /**
     * Always recompute today's opening from the epoch + current expenses.
     * That way deleting/editing past personal expenses updates carryover immediately.
     */
    fun ensureSettled() {
        val today = LocalDate.now()
        migrateEpochIfNeeded(today)
        val daily = dailyCreditAgorot
        val epoch = LocalDate.parse(prefs.getString(KEY_EPOCH_DAY, today.toString()))
        // Epoch opening is stored as carryover on top of the daily credit, so changing
        // the daily amount later applies consistently to every day.
        var opening = prefs.getInt(KEY_EPOCH_CARRY, 0) + daily
        val expenses = all()

        var day = epoch
        while (day.isBefore(today)) {
            val spent = expenses
                .filter { it.day == day && it.isPersonal }
                .sumOf { it.amountAgorot }
            opening = opening - spent + daily
            day = day.plusDays(1)
        }

        val prevOpening = prefs.getInt(KEY_OPENING, Int.MIN_VALUE)
        val prevDay = prefs.getString(KEY_BALANCE_DAY, null)
        prefs.edit()
            .putString(KEY_BALANCE_DAY, today.toString())
            .putInt(KEY_OPENING, opening)
            .apply()
        if (prevDay != today.toString() || prevOpening != opening) {
            touchUpdatedAt()
        }
    }

    /**
     * First-time / upgrade: anchor the ledger at the earliest known expense day
     * (or today) with a fresh daily credit. Today's opening is then derived only
     * from expenses, so past deletes/edits always flow into the current balance.
     */
    private fun migrateEpochIfNeeded(today: LocalDate) {
        if (prefs.contains(KEY_EPOCH_DAY)) return
        val epochDay = all().minOfOrNull { it.day } ?: today
        prefs.edit()
            .putString(KEY_EPOCH_DAY, epochDay.toString())
            .putInt(KEY_EPOCH_CARRY, 0)
            .apply()
    }

    fun toSnapshotJson(): JSONObject {
        ensureSettled()
        val arr = JSONArray()
        all().forEach { e -> arr.put(expenseToJson(e)) }
        val json = JSONObject()
            .put("updatedAt", localUpdatedAt().takeIf { it > 0 } ?: System.currentTimeMillis())
            .put("balanceDay", prefs.getString(KEY_BALANCE_DAY, LocalDate.now().toString()))
            .put("openingAgorot", prefs.getInt(KEY_OPENING, dailyCreditAgorot))
            .put("expenses", arr)
        if (isConfigured) {
            json.put("dailyCreditAgorot", dailyCreditAgorot)
                .put("vacationPotAgorot", vacationPotAgorot)
        }
        return json
    }

    fun toCsv(): String {
        val dateFmt = DateTimeFormatter.ofPattern("yyyy-MM-dd")
        val timeFmt = DateTimeFormatter.ofPattern("HH:mm")
        val zone = ZoneId.systemDefault()
        val sb = StringBuilder("date,time,amount_ils,category,note,id\n")
        all().sortedBy { it.createdAtMs }.forEach { e ->
            val zdt = Instant.ofEpochMilli(e.createdAtMs).atZone(zone)
            val note = e.note.replace("\"", "\"\"")
            val cat = e.category.name.lowercase()
            sb.append(zdt.format(dateFmt)).append(',')
                .append(zdt.format(timeFmt)).append(',')
                .append("%.2f".format(java.util.Locale.US, e.amountAgorot / 100.0)).append(',')
                .append(cat).append(',')
                .append('"').append(note).append('"').append(',')
                .append(e.id).append('\n')
        }
        return sb.toString()
    }

    fun importSnapshot(json: JSONObject): Boolean {
        val remoteUpdated = json.optLong("updatedAt", 0L)
        val localUpdated = localUpdatedAt()
        if (remoteUpdated > 0 && localUpdated > 0 && remoteUpdated <= localUpdated && all().isNotEmpty()) {
            return false
        }
        val arr = json.optJSONArray("expenses") ?: JSONArray()
        val expenses = buildList {
            for (i in 0 until arr.length()) {
                add(expenseFromJson(arr.getJSONObject(i)))
            }
        }
        val editor = prefs.edit()
            .putString(
                KEY_EXPENSES,
                JSONArray().also { a -> expenses.forEach { e -> a.put(expenseToJson(e)) } }.toString(),
            )
        if (json.has("dailyCreditAgorot")) editor.putInt(KEY_DAILY_CREDIT, json.getInt("dailyCreditAgorot"))
        if (json.has("vacationPotAgorot")) editor.putInt(KEY_VACATION_POT, json.getInt("vacationPotAgorot"))
        val daily = json.optInt("dailyCreditAgorot", dailyCreditAgorot)
        val balanceDay = json.optString("balanceDay", LocalDate.now().toString())
        val opening = json.optInt("openingAgorot", daily)
        // Treat the remote balance as a new epoch so local recalculation stays consistent.
        editor
            .putString(KEY_BALANCE_DAY, balanceDay)
            .putInt(KEY_OPENING, opening)
            .putString(KEY_EPOCH_DAY, balanceDay)
            .putInt(KEY_EPOCH_CARRY, opening - daily)
            .putLong(KEY_UPDATED_AT, remoteUpdated.takeIf { it > 0 } ?: System.currentTimeMillis())
        editor.apply()
        ensureSettled()
        return true
    }

    private fun expenseFromJson(o: JSONObject): Expense {
        val catRaw = o.optString("category", "PERSONAL")
        val category = when (catRaw.uppercase()) {
            "HOME", "בית" -> ExpenseCategory.HOME
            "VACATION", "חופשה" -> ExpenseCategory.VACATION
            else -> ExpenseCategory.PERSONAL
        }
        return Expense(
            id = o.getString("id"),
            amountAgorot = o.getInt("amountAgorot"),
            note = o.optString("note", ""),
            createdAtMs = o.getLong("createdAtMs"),
            category = category,
        )
    }

    private fun expenseToJson(e: Expense): JSONObject =
        JSONObject()
            .put("id", e.id)
            .put("amountAgorot", e.amountAgorot)
            .put("note", e.note)
            .put("createdAtMs", e.createdAtMs)
            .put("category", e.category.name)

    private fun save(items: List<Expense>) {
        val arr = JSONArray()
        items.forEach { e -> arr.put(expenseToJson(e)) }
        prefs.edit()
            .putString(KEY_EXPENSES, arr.toString())
            .putLong(KEY_UPDATED_AT, System.currentTimeMillis())
            .apply()
    }

    private fun touchUpdatedAt() {
        prefs.edit().putLong(KEY_UPDATED_AT, System.currentTimeMillis()).apply()
    }

    companion object {
        private const val PREFS = "daily_credit"
        private const val KEY_DAILY_CREDIT = "daily_credit_agorot"
        private const val KEY_VACATION_POT = "vacation_pot_agorot"
        private const val KEY_EXPENSES = "expenses"
        private const val KEY_BALANCE_DAY = "balance_day"
        private const val KEY_OPENING = "opening_agorot"
        private const val KEY_EPOCH_DAY = "epoch_day"
        private const val KEY_EPOCH_CARRY = "epoch_carry_agorot"
        private const val KEY_UPDATED_AT = "updated_at"
    }
}

