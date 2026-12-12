package com.yotam.receipts

import android.content.Context
import org.json.JSONArray
import org.json.JSONObject
import java.time.Instant
import java.time.LocalDate
import java.time.ZoneId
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

    /** Opening credit for today after rolling unused balance from previous days. */
    fun openingTodayAgorot(): Int {
        ensureSettled()
        return prefs.getInt(KEY_OPENING, DAILY_CREDIT_AGOROT)
    }

    fun remainingTodayAgorot(): Int = openingTodayAgorot() - today().sumOf { it.amountAgorot }

    fun carriedOverAgorot(): Int = openingTodayAgorot() - DAILY_CREDIT_AGOROT

    /**
     * When the calendar day advances: leftover (opening − spent) becomes part of
     * tomorrow's budget together with a fresh daily credit. Skipped days get the daily credit each
     * with no spend, so unused credit keeps stacking.
     */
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
        prefs.edit().putString(KEY_EXPENSES, arr.toString()).apply()
    }

    companion object {
        const val DAILY_CREDIT_SHEKELS = 100
        const val DAILY_CREDIT_AGOROT = DAILY_CREDIT_SHEKELS * 100
        private const val PREFS = "daily_credit"
        private const val KEY_EXPENSES = "expenses"
        private const val KEY_BALANCE_DAY = "balance_day"
        private const val KEY_OPENING = "opening_agorot"
    }
}
