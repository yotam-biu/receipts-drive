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
    PERSONAL("קרדיט"),
    FUEL("דלק"),
    VACATION("חופשה"),
    HOME("בית"),
}

enum class BudgetPeriod(val label: String) {
    DAY("יומי"),
    WEEK("שבועי"),
    MONTH("חודשי"),
    ;

    val creditFieldLabel: String
        get() = when (this) {
            DAY -> "קרדיט יומי (₪)"
            WEEK -> "קרדיט שבועי (₪)"
            MONTH -> "קרדיט חודשי (₪)"
        }

    val fuelFieldLabel: String
        get() = when (this) {
            DAY -> "תקציב דלק יומי (₪)"
            WEEK -> "תקציב דלק שבועי (₪)"
            MONTH -> "תקציב דלק חודשי (₪)"
        }

    val remainingLabel: String
        get() = when (this) {
            DAY -> "נותר להיום"
            WEEK -> "נותר לשבוע"
            MONTH -> "נותר לחודש"
        }

    val overLabel: String
        get() = when (this) {
            DAY -> "חריגה להיום"
            WEEK -> "חריגה לשבוע"
            MONTH -> "חריגה לחודש"
        }

    val fuelRemainingLabel: String
        get() = when (this) {
            DAY -> "נותר לדלק היום"
            WEEK -> "נותר לדלק השבוע"
            MONTH -> "נותר לדלק החודש"
        }

    val fuelOverLabel: String
        get() = when (this) {
            DAY -> "חריגה מתקציב הדלק להיום"
            WEEK -> "חריגה מתקציב הדלק לשבוע"
            MONTH -> "חריגה מתקציב הדלק לחודש"
        }

    fun addedHint(amountText: String): String = when (this) {
        DAY -> "כל יום מתווספים $amountText. מה שלא נוצל עובר ליום הבא."
        WEEK -> "כל שבוע מתווספים $amountText. מה שלא נוצל עובר לשבוע הבא."
        MONTH -> "כל חודש מתווספים $amountText. מה שלא נוצל עובר לחודש הבא."
    }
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
    val isFuel: Boolean get() = category == ExpenseCategory.FUEL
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

    val fuelBudgetAgorot: Int get() = prefs.getInt(KEY_FUEL_BUDGET, 0)

    val budgetPeriod: BudgetPeriod
        get() = when (prefs.getString(KEY_BUDGET_PERIOD, BudgetPeriod.DAY.name)) {
            BudgetPeriod.WEEK.name -> BudgetPeriod.WEEK
            BudgetPeriod.MONTH.name -> BudgetPeriod.MONTH
            else -> BudgetPeriod.DAY
        }

    fun setAmounts(creditShekels: Double, vacationShekels: Double, fuelShekels: Double, period: BudgetPeriod) {
        prefs.edit()
            .putInt(KEY_DAILY_CREDIT, Math.round(creditShekels * 100).toInt())
            .putInt(KEY_VACATION_POT, Math.round(vacationShekels * 100).toInt())
            .putInt(KEY_FUEL_BUDGET, Math.round(fuelShekels * 100).toInt())
            .putString(KEY_BUDGET_PERIOD, period.name)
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
        val fuelAgorot: Int,
        val vacationAgorot: Int,
        val homeAgorot: Int,
    ) {
        val totalAgorot: Int get() = personalAgorot + fuelAgorot + vacationAgorot + homeAgorot
    }

    fun totalsForMonth(month: YearMonth): Map<LocalDate, DayTotal> {
        ensureSettled()
        val start = month.atDay(1)
        val end = month.atEndOfMonth()
        val map = linkedMapOf<LocalDate, DayTotal>()
        all().filter { it.day in start..end }.groupBy { it.day }.forEach { (day, list) ->
            map[day] = DayTotal(
                personalAgorot = list.filter { it.isPersonal }.sumOf { it.amountAgorot },
                fuelAgorot = list.filter { it.isFuel }.sumOf { it.amountAgorot },
                vacationAgorot = list.filter { it.category == ExpenseCategory.VACATION }.sumOf { it.amountAgorot },
                homeAgorot = list.filter { it.isHome }.sumOf { it.amountAgorot },
            )
        }
        return map
    }

    fun openingPeriodAgorot(): Int {
        ensureSettled()
        return prefs.getInt(KEY_OPENING, dailyCreditAgorot)
    }

    fun remainingPeriodAgorot(): Int =
        openingPeriodAgorot() - spentInCurrentPeriod(ExpenseCategory.PERSONAL)

    fun carriedOverAgorot(): Int = openingPeriodAgorot() - dailyCreditAgorot

    fun openingFuelAgorot(): Int {
        ensureSettled()
        return prefs.getInt(KEY_FUEL_OPENING, fuelBudgetAgorot)
    }

    fun remainingFuelAgorot(): Int =
        openingFuelAgorot() - spentInCurrentPeriod(ExpenseCategory.FUEL)

    fun carriedFuelAgorot(): Int = openingFuelAgorot() - fuelBudgetAgorot

    fun localUpdatedAt(): Long = prefs.getLong(KEY_UPDATED_AT, 0L)

    fun ensureSettled() {
        val today = LocalDate.now()
        migrateEpochIfNeeded(today)
        val period = budgetPeriod
        val credit = dailyCreditAgorot
        val fuel = fuelBudgetAgorot
        val epoch = LocalDate.parse(prefs.getString(KEY_EPOCH_DAY, today.toString()))
        var opening = prefs.getInt(KEY_EPOCH_CARRY, 0) + credit
        var fuelOpening = prefs.getInt(KEY_FUEL_EPOCH_CARRY, 0) + fuel
        val expenses = all()

        var start = periodStart(epoch, period)
        val current = periodStart(today, period)
        while (start.isBefore(current)) {
            val next = nextPeriod(start, period)
            opening = opening - spentBetween(expenses, start, next, ExpenseCategory.PERSONAL) + credit
            fuelOpening = fuelOpening - spentBetween(expenses, start, next, ExpenseCategory.FUEL) + fuel
            start = next
        }

        val prevOpening = prefs.getInt(KEY_OPENING, Int.MIN_VALUE)
        val prevFuelOpening = prefs.getInt(KEY_FUEL_OPENING, Int.MIN_VALUE)
        val prevDay = prefs.getString(KEY_BALANCE_DAY, null)
        val balanceKey = current.toString()
        prefs.edit()
            .putString(KEY_BALANCE_DAY, balanceKey)
            .putInt(KEY_OPENING, opening)
            .putInt(KEY_FUEL_OPENING, fuelOpening)
            .apply()
        if (prevDay != balanceKey || prevOpening != opening || prevFuelOpening != fuelOpening) {
            touchUpdatedAt()
        }
    }

    private fun migrateEpochIfNeeded(today: LocalDate) {
        if (prefs.contains(KEY_EPOCH_DAY)) return
        val epochDay = all().minOfOrNull { it.day } ?: today
        prefs.edit()
            .putString(KEY_EPOCH_DAY, epochDay.toString())
            .putInt(KEY_EPOCH_CARRY, 0)
            .putInt(KEY_FUEL_EPOCH_CARRY, 0)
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
            .put("fuelOpeningAgorot", prefs.getInt(KEY_FUEL_OPENING, fuelBudgetAgorot))
            .put("expenses", arr)
        if (isConfigured) {
            json.put("dailyCreditAgorot", dailyCreditAgorot)
                .put("vacationPotAgorot", vacationPotAgorot)
                .put("fuelBudgetAgorot", fuelBudgetAgorot)
                .put("budgetPeriod", budgetPeriod.name)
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
        if (json.has("fuelBudgetAgorot")) editor.putInt(KEY_FUEL_BUDGET, json.getInt("fuelBudgetAgorot"))
        if (json.has("budgetPeriod")) editor.putString(KEY_BUDGET_PERIOD, json.getString("budgetPeriod"))
        val credit = json.optInt("dailyCreditAgorot", dailyCreditAgorot)
        val fuel = json.optInt("fuelBudgetAgorot", fuelBudgetAgorot)
        val balanceDay = json.optString("balanceDay", LocalDate.now().toString())
        val opening = json.optInt("openingAgorot", credit)
        val fuelOpening = json.optInt("fuelOpeningAgorot", fuel)
        editor
            .putString(KEY_BALANCE_DAY, balanceDay)
            .putInt(KEY_OPENING, opening)
            .putInt(KEY_FUEL_OPENING, fuelOpening)
            .putString(KEY_EPOCH_DAY, balanceDay)
            .putInt(KEY_EPOCH_CARRY, opening - credit)
            .putInt(KEY_FUEL_EPOCH_CARRY, fuelOpening - fuel)
            .putLong(KEY_UPDATED_AT, remoteUpdated.takeIf { it > 0 } ?: System.currentTimeMillis())
        editor.apply()
        ensureSettled()
        return true
    }

    private fun spentInCurrentPeriod(category: ExpenseCategory): Int {
        val today = LocalDate.now()
        val start = periodStart(today, budgetPeriod)
        return spentBetween(all(), start, nextPeriod(start, budgetPeriod), category)
    }

    private fun spentBetween(
        expenses: List<Expense>,
        start: LocalDate,
        endExclusive: LocalDate,
        category: ExpenseCategory,
    ): Int = expenses
        .filter { it.category == category && !it.day.isBefore(start) && it.day.isBefore(endExclusive) }
        .sumOf { it.amountAgorot }

    private fun expenseFromJson(o: JSONObject): Expense {
        val catRaw = o.optString("category", "PERSONAL")
        val category = when (catRaw.uppercase()) {
            "HOME", "בית" -> ExpenseCategory.HOME
            "VACATION", "חופשה" -> ExpenseCategory.VACATION
            "FUEL", "דלק" -> ExpenseCategory.FUEL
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
        private const val KEY_FUEL_BUDGET = "fuel_budget_agorot"
        private const val KEY_BUDGET_PERIOD = "budget_period"
        private const val KEY_EXPENSES = "expenses"
        private const val KEY_BALANCE_DAY = "balance_day"
        private const val KEY_OPENING = "opening_agorot"
        private const val KEY_FUEL_OPENING = "fuel_opening_agorot"
        private const val KEY_EPOCH_DAY = "epoch_day"
        private const val KEY_EPOCH_CARRY = "epoch_carry_agorot"
        private const val KEY_FUEL_EPOCH_CARRY = "fuel_epoch_carry_agorot"
        private const val KEY_UPDATED_AT = "updated_at"

        fun periodStart(day: LocalDate, period: BudgetPeriod): LocalDate = when (period) {
            BudgetPeriod.DAY -> day
            BudgetPeriod.WEEK -> day.minusDays((day.dayOfWeek.value % 7).toLong())
            BudgetPeriod.MONTH -> day.withDayOfMonth(1)
        }

        fun nextPeriod(start: LocalDate, period: BudgetPeriod): LocalDate = when (period) {
            BudgetPeriod.DAY -> start.plusDays(1)
            BudgetPeriod.WEEK -> start.plusWeeks(1)
            BudgetPeriod.MONTH -> start.plusMonths(1)
        }
    }
}
