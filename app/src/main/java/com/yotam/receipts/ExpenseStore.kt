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

enum class ExpenseCategory {
    PERSONAL, // נספר מול הקרדיט היומי
    HOME,     // הוצאות לבית — לא יורדות מהקרדיט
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
        ensureSettled()
        val expense = Expense(
            id = UUID.randomUUID().toString(),
            amountAgorot = Math.round(amountShekels * 100).toInt(),
            note = note.trim(),
            createdAtMs = System.currentTimeMillis(),
            category = category,
        )
        save(listOf(expense) + all())
        return expense
    }

    fun delete(id: String) {
        ensureSettled()
        save(all().filterNot { it.id == id })
    }

    fun today(): List<Expense> = forDay(LocalDate.now())

    fun forDay(day: LocalDate): List<Expense> {
        ensureSettled()
        return all().filter { it.day == day }
    }

    data class DayTotal(
        val personalAgorot: Int,
        val homeAgorot: Int,
    ) {
        val totalAgorot: Int get() = personalAgorot + homeAgorot
    }

    /** Totals per day in [month], for calendar cells. */
    fun totalsForMonth(month: YearMonth): Map<LocalDate, DayTotal> {
        ensureSettled()
        val start = month.atDay(1)
        val end = month.atEndOfMonth()
        val map = linkedMapOf<LocalDate, DayTotal>()
        all().filter { it.day in start..end }.groupBy { it.day }.forEach { (day, list) ->
            map[day] = DayTotal(
                personalAgorot = list.filter { !it.isHome }.sumOf { it.amountAgorot },
                homeAgorot = list.filter { it.isHome }.sumOf { it.amountAgorot },
            )
        }
        return map
    }

    fun openingTodayAgorot(): Int {
        ensureSettled()
        return prefs.getInt(KEY_OPENING, DAILY_CREDIT_AGOROT)
    }

    /** Only personal expenses reduce the daily credit. */
    fun remainingTodayAgorot(): Int =
        openingTodayAgorot() - today().filter { !it.isHome }.sumOf { it.amountAgorot }

    fun carriedOverAgorot(): Int = openingTodayAgorot() - DAILY_CREDIT_AGOROT

    fun localUpdatedAt(): Long = prefs.getLong(KEY_UPDATED_AT, 0L)

    fun ensureSettled() {
        val today = LocalDate.now()
        if (!prefs.contains(KEY_BALANCE_DAY)) {
            prefs.edit()
                .putString(KEY_BALANCE_DAY, today.toString())
                .putInt(KEY_OPENING, DAILY_CREDIT_AGOROT)
                .apply()
            return
        }

        var day = LocalDate.parse(prefs.getString(KEY_BALANCE_DAY, today.toString()))
        var opening = prefs.getInt(KEY_OPENING, DAILY_CREDIT_AGOROT)
        if (!day.isBefore(today)) return

        val expenses = all()
        while (day.isBefore(today)) {
            val spent = expenses
                .filter { it.day == day && !it.isHome }
                .sumOf { it.amountAgorot }
            val leftover = opening - spent
            opening = leftover + DAILY_CREDIT_AGOROT
            day = day.plusDays(1)
        }
        prefs.edit()
            .putString(KEY_BALANCE_DAY, today.toString())
            .putInt(KEY_OPENING, opening)
            .apply()
        touchUpdatedAt()
    }

    fun toSnapshotJson(): JSONObject {
        ensureSettled()
        val arr = JSONArray()
        all().forEach { e -> arr.put(expenseToJson(e)) }
        return JSONObject()
            .put("updatedAt", localUpdatedAt().takeIf { it > 0 } ?: System.currentTimeMillis())
            .put("balanceDay", prefs.getString(KEY_BALANCE_DAY, LocalDate.now().toString()))
            .put("openingAgorot", prefs.getInt(KEY_OPENING, DAILY_CREDIT_AGOROT))
            .put("expenses", arr)
    }

    fun toCsv(): String {
        val dateFmt = DateTimeFormatter.ofPattern("yyyy-MM-dd")
        val timeFmt = DateTimeFormatter.ofPattern("HH:mm")
        val zone = ZoneId.systemDefault()
        val sb = StringBuilder("date,time,amount_ils,category,note,id\n")
        all().sortedBy { it.createdAtMs }.forEach { e ->
            val zdt = Instant.ofEpochMilli(e.createdAtMs).atZone(zone)
            val note = e.note.replace("\"", "\"\"")
            val cat = if (e.isHome) "home" else "personal"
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
        if (json.has("balanceDay")) editor.putString(KEY_BALANCE_DAY, json.getString("balanceDay"))
        if (json.has("openingAgorot")) editor.putInt(KEY_OPENING, json.getInt("openingAgorot"))
        editor.putLong(KEY_UPDATED_AT, remoteUpdated.takeIf { it > 0 } ?: System.currentTimeMillis())
        editor.apply()
        ensureSettled()
        return true
    }

    private fun expenseFromJson(o: JSONObject): Expense {
        val catRaw = o.optString("category", "PERSONAL")
        val category = when (catRaw.uppercase()) {
            "HOME", "בית" -> ExpenseCategory.HOME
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
        const val DAILY_CREDIT_SHEKELS = 120
        const val DAILY_CREDIT_AGOROT = DAILY_CREDIT_SHEKELS * 100
        private const val PREFS = "daily_credit"
        private const val KEY_EXPENSES = "expenses"
        private const val KEY_BALANCE_DAY = "balance_day"
        private const val KEY_OPENING = "opening_agorot"
        private const val KEY_UPDATED_AT = "updated_at"
    }
}
