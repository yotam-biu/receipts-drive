package com.yotam.receipts

import android.content.Context
import org.json.JSONArray
import org.json.JSONObject
import java.time.Instant
import java.time.LocalDate
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import java.util.UUID

data class Expense(
    val id: String,
    val amountAgorot: Int,
    val note: String,
    val createdAtMs: Long,
) {
    val day: LocalDate
        get() = Instant.ofEpochMilli(createdAtMs).atZone(ZoneId.systemDefault()).toLocalDate()
}

class ExpenseStore(context: Context) {
    private val prefs = context.getSharedPreferences(PREFS, Context.MODE_PRIVATE)

    fun all(): List<Expense> {
        val raw = prefs.getString(KEY_EXPENSES, "[]") ?: "[]"
        val arr = JSONArray(raw)
        return buildList {
            for (i in 0 until arr.length()) {
                val o = arr.getJSONObject(i)
                add(
                    Expense(
                        id = o.getString("id"),
                        amountAgorot = o.getInt("amountAgorot"),
                        note = o.getString("note"),
                        createdAtMs = o.getLong("createdAtMs"),
                    ),
                )
            }
        }.sortedByDescending { it.createdAtMs }
    }

    fun add(amountShekels: Double, note: String): Expense {
        ensureSettled()
        val expense = Expense(
            id = UUID.randomUUID().toString(),
            amountAgorot = Math.round(amountShekels * 100).toInt(),
            note = note.trim(),
            createdAtMs = System.currentTimeMillis(),
        )
        save(listOf(expense) + all())
        return expense
    }

    fun delete(id: String) {
        ensureSettled()
        save(all().filterNot { it.id == id })
    }

    fun today(): List<Expense> {
        ensureSettled()
        val today = LocalDate.now()
        return all().filter { it.day == today }
    }

    fun openingTodayAgorot(): Int {
        ensureSettled()
        return prefs.getInt(KEY_OPENING, DAILY_CREDIT_AGOROT)
    }

    fun remainingTodayAgorot(): Int = openingTodayAgorot() - today().sumOf { it.amountAgorot }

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
            val spent = expenses.filter { it.day == day }.sumOf { it.amountAgorot }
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
        all().forEach { e ->
            arr.put(
                JSONObject()
                    .put("id", e.id)
                    .put("amountAgorot", e.amountAgorot)
                    .put("note", e.note)
                    .put("createdAtMs", e.createdAtMs),
            )
        }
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
        val sb = StringBuilder("date,time,amount_ils,note,id\n")
        all().sortedBy { it.createdAtMs }.forEach { e ->
            val zdt = Instant.ofEpochMilli(e.createdAtMs).atZone(zone)
            val note = e.note.replace("\"", "\"\"")
            sb.append(zdt.format(dateFmt)).append(',')
                .append(zdt.format(timeFmt)).append(',')
                .append("%.2f".format(java.util.Locale.US, e.amountAgorot / 100.0)).append(',')
                .append('"').append(note).append('"').append(',')
                .append(e.id).append('\n')
        }
        return sb.toString()
    }

    /** Replace local state from a Drive snapshot. Returns true if applied. */
    fun importSnapshot(json: JSONObject): Boolean {
        val remoteUpdated = json.optLong("updatedAt", 0L)
        val localUpdated = localUpdatedAt()
        if (remoteUpdated > 0 && localUpdated > 0 && remoteUpdated <= localUpdated && all().isNotEmpty()) {
            return false
        }
        val arr = json.optJSONArray("expenses") ?: JSONArray()
        val expenses = buildList {
            for (i in 0 until arr.length()) {
                val o = arr.getJSONObject(i)
                add(
                    Expense(
                        id = o.getString("id"),
                        amountAgorot = o.getInt("amountAgorot"),
                        note = o.optString("note", ""),
                        createdAtMs = o.getLong("createdAtMs"),
                    ),
                )
            }
        }
        val editor = prefs.edit()
            .putString(KEY_EXPENSES, JSONArray().also { a ->
                expenses.forEach { e ->
                    a.put(
                        JSONObject()
                            .put("id", e.id)
                            .put("amountAgorot", e.amountAgorot)
                            .put("note", e.note)
                            .put("createdAtMs", e.createdAtMs),
                    )
                }
            }.toString())
        if (json.has("balanceDay")) editor.putString(KEY_BALANCE_DAY, json.getString("balanceDay"))
        if (json.has("openingAgorot")) editor.putInt(KEY_OPENING, json.getInt("openingAgorot"))
        editor.putLong(KEY_UPDATED_AT, remoteUpdated.takeIf { it > 0 } ?: System.currentTimeMillis())
        editor.apply()
        ensureSettled()
        return true
    }

    private fun save(items: List<Expense>) {
        val arr = JSONArray()
        items.forEach { e ->
            arr.put(
                JSONObject()
                    .put("id", e.id)
                    .put("amountAgorot", e.amountAgorot)
                    .put("note", e.note)
                    .put("createdAtMs", e.createdAtMs),
            )
        }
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
