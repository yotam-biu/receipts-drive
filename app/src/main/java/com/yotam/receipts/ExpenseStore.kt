package com.yotam.receipts

import android.content.Context
import org.json.JSONArray
import org.json.JSONObject
import java.time.LocalDate
import java.time.ZoneId
import java.util.UUID

data class Expense(
    val id: String,
    val amountAgorot: Int,
    val note: String,
    val createdAtMs: Long,
) {
    val amountShekels: Double get() = amountAgorot / 100.0
    val day: LocalDate
        get() = java.time.Instant.ofEpochMilli(createdAtMs).atZone(ZoneId.systemDefault()).toLocalDate()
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
        val expense = Expense(
            id = UUID.randomUUID().toString(),
            amountAgorot = Math.round(amountShekels * 100).toInt(),
            note = note.trim(),
            createdAtMs = System.currentTimeMillis(),
        )
        val next = listOf(expense) + all()
        save(next)
        return expense
    }

    fun delete(id: String) {
        save(all().filterNot { it.id == id })
    }

    fun today(): List<Expense> {
        val today = LocalDate.now()
        return all().filter { it.day == today }
    }

    fun remainingTodayAgorot(): Int = DAILY_CREDIT_AGOROT - today().sumOf { it.amountAgorot }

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
        const val DAILY_CREDIT_SHEKELS = 120
        const val DAILY_CREDIT_AGOROT = DAILY_CREDIT_SHEKELS * 100
        private const val PREFS = "daily_credit"
        private const val KEY_EXPENSES = "expenses"
    }
}
