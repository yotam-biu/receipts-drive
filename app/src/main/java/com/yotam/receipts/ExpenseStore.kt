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
    HEALTH("בריאות"),
    VACATION("חופשה"),
    HOME("בית"),
}

enum class BudgetPeriod(val label: String) {
    DAY("יומי"),
    WEEK("שבועי"),
    MONTH("חודשי"),
    ONCE("חד־פעמי"),
    ;

    val nowLabel: String
        get() = when (this) {
            DAY -> "היום"
            WEEK -> "השבוע"
            MONTH -> "החודש"
            ONCE -> ""
        }

    fun addedHint(amountText: String): String = when (this) {
        DAY -> "כל יום מתווספים $amountText. מה שלא נוצל עובר ליום הבא."
        WEEK -> "כל שבוע מתווספים $amountText. מה שלא נוצל עובר לשבוע הבא."
        MONTH -> "כל חודש מתווספים $amountText. מה שלא נוצל עובר לחודש הבא."
        ONCE -> "קופה חד־פעמית של $amountText."
    }

    companion object {
        val recurring = listOf(DAY, WEEK, MONTH)

        fun parse(raw: String?, fallback: BudgetPeriod): BudgetPeriod =
            entries.firstOrNull { it.name == raw } ?: fallback
    }
}

data class BudgetState(val amount: Int, val period: BudgetPeriod, val opening: Int, val remaining: Int) {
    val carried: Int get() = opening - amount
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
    val isHealth: Boolean get() = category == ExpenseCategory.HEALTH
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

    val healthBudgetAgorot: Int get() = prefs.getInt(KEY_HEALTH_BUDGET, 0)

    val homeBudgetAgorot: Int get() = prefs.getInt(KEY_HOME_BUDGET, 0)

    val creditPeriod: BudgetPeriod
        get() = recurringPeriod(prefs.getString(KEY_CREDIT_PERIOD, null) ?: prefs.getString(KEY_BUDGET_PERIOD, null))

    val fuelPeriod: BudgetPeriod
        get() = recurringPeriod(prefs.getString(KEY_FUEL_PERIOD, null) ?: prefs.getString(KEY_BUDGET_PERIOD, null))

    val healthPeriod: BudgetPeriod
        get() = recurringPeriod(prefs.getString(KEY_HEALTH_PERIOD, null))

    val homePeriod: BudgetPeriod
        get() = recurringPeriod(prefs.getString(KEY_HOME_PERIOD, null))

    val vacationPeriod: BudgetPeriod
        get() = BudgetPeriod.parse(prefs.getString(KEY_VACATION_PERIOD, null), BudgetPeriod.ONCE)

    private fun recurringPeriod(raw: String?): BudgetPeriod =
        BudgetPeriod.parse(raw, BudgetPeriod.DAY).takeIf { it != BudgetPeriod.ONCE } ?: BudgetPeriod.DAY

    fun setAmounts(
        creditShekels: Double,
        creditPeriod: BudgetPeriod,
        fuelShekels: Double,
        fuelPeriod: BudgetPeriod,
        healthShekels: Double,
        healthPeriod: BudgetPeriod,
        homeShekels: Double,
        homePeriod: BudgetPeriod,
        vacationShekels: Double,
        vacationPeriod: BudgetPeriod,
    ) {
        val today = LocalDate.now().toString()
        val fuel = Math.round(fuelShekels * 100).toInt()
        val health = Math.round(healthShekels * 100).toInt()
        val home = Math.round(homeShekels * 100).toInt()
        val editor = prefs.edit()
            .putInt(KEY_DAILY_CREDIT, Math.round(creditShekels * 100).toInt())
            .putString(KEY_CREDIT_PERIOD, creditPeriod.name)
            .putInt(KEY_FUEL_BUDGET, fuel)
            .putString(KEY_FUEL_PERIOD, fuelPeriod.name)
            .putInt(KEY_HEALTH_BUDGET, health)
            .putString(KEY_HEALTH_PERIOD, healthPeriod.name)
            .putInt(KEY_HOME_BUDGET, home)
            .putString(KEY_HOME_PERIOD, homePeriod.name)
            .putInt(KEY_VACATION_POT, Math.round(vacationShekels * 100).toInt())
            .putString(KEY_VACATION_PERIOD, vacationPeriod.name)
        // New recurring budgets start in the current period instead of accruing for past days.
        if (fuel > 0 && !prefs.contains(KEY_FUEL_EPOCH)) editor.putString(KEY_FUEL_EPOCH, today)
        if (health > 0 && !prefs.contains(KEY_HEALTH_EPOCH)) editor.putString(KEY_HEALTH_EPOCH, today)
        if (home > 0 && !prefs.contains(KEY_HOME_EPOCH)) editor.putString(KEY_HOME_EPOCH, today)
        if (vacationPeriod != BudgetPeriod.ONCE && this.vacationPeriod == BudgetPeriod.ONCE) {
            editor.putString(KEY_VACATION_EPOCH, today)
        }
        editor.apply()
        touchUpdatedAt()
        ensureSettled()
    }

    fun fuelState(): BudgetState {
        val today = LocalDate.now()
        val epoch = LocalDate.parse(prefs.getString(KEY_FUEL_EPOCH, null) ?: today.toString())
        return ledger(ExpenseCategory.FUEL, fuelBudgetAgorot, fuelPeriod, epoch, 0, today)
    }

    fun healthState(): BudgetState {
        val today = LocalDate.now()
        val epoch = LocalDate.parse(prefs.getString(KEY_HEALTH_EPOCH, null) ?: today.toString())
        return ledger(ExpenseCategory.HEALTH, healthBudgetAgorot, healthPeriod, epoch, 0, today)
    }

    fun homeState(): BudgetState {
        val today = LocalDate.now()
        val epoch = LocalDate.parse(prefs.getString(KEY_HOME_EPOCH, null) ?: today.toString())
        return ledger(ExpenseCategory.HOME, homeBudgetAgorot, homePeriod, epoch, 0, today)
    }

    fun vacationState(): BudgetState {
        val period = vacationPeriod
        if (period == BudgetPeriod.ONCE) {
            val spent = all().filter { it.category == ExpenseCategory.VACATION }.sumOf { it.amountAgorot }
            return BudgetState(vacationPotAgorot, period, vacationPotAgorot, vacationPotAgorot - spent)
        }
        val today = LocalDate.now()
        val epoch = LocalDate.parse(prefs.getString(KEY_VACATION_EPOCH, null) ?: today.toString())
        return ledger(ExpenseCategory.VACATION, vacationPotAgorot, period, epoch, 0, today)
    }

    private fun ledger(
        category: ExpenseCategory,
        amount: Int,
        period: BudgetPeriod,
        epoch: LocalDate,
        carry: Int,
        today: LocalDate,
        expenses: List<Expense> = all(),
    ): BudgetState {
        val current = periodStart(today, period)
        var start = periodStart(epoch, period)
        var opening = carry + amount
        while (start.isBefore(current)) {
            val next = nextPeriod(start, period)
            opening = opening - spentBetween(expenses, start, next, category) + amount
            start = next
        }
        val spent = spentBetween(expenses, current, nextPeriod(current, period), category)
        return BudgetState(amount, period, opening, opening - spent)
    }

    fun today(): List<Expense> = forDay(LocalDate.now())

    fun forDay(day: LocalDate): List<Expense> {
        ensureSettled()
        return all().filter { it.day == day }
    }

    data class DayTotal(
        val personalAgorot: Int,
        val fuelAgorot: Int,
        val healthAgorot: Int,
        val vacationAgorot: Int,
        val homeAgorot: Int,
    ) {
        val totalAgorot: Int get() = personalAgorot + fuelAgorot + healthAgorot + vacationAgorot + homeAgorot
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
                healthAgorot = list.filter { it.isHealth }.sumOf { it.amountAgorot },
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

    fun remainingPeriodAgorot(): Int {
        val period = creditPeriod
        val start = periodStart(LocalDate.now(), period)
        return openingPeriodAgorot() - spentBetween(all(), start, nextPeriod(start, period), ExpenseCategory.PERSONAL)
    }

    fun carriedOverAgorot(): Int = openingPeriodAgorot() - dailyCreditAgorot

    fun localUpdatedAt(): Long = prefs.getLong(KEY_UPDATED_AT, 0L)

    fun ensureSettled() {
        val today = LocalDate.now()
        migrateEpochIfNeeded(today)
        if (fuelBudgetAgorot > 0 && !prefs.contains(KEY_FUEL_EPOCH)) {
            prefs.edit().putString(KEY_FUEL_EPOCH, today.toString()).apply()
        }
        if (healthBudgetAgorot > 0 && !prefs.contains(KEY_HEALTH_EPOCH)) {
            prefs.edit().putString(KEY_HEALTH_EPOCH, today.toString()).apply()
        }
        if (homeBudgetAgorot > 0 && !prefs.contains(KEY_HOME_EPOCH)) {
            prefs.edit().putString(KEY_HOME_EPOCH, today.toString()).apply()
        }
        val period = creditPeriod
        val epoch = LocalDate.parse(prefs.getString(KEY_EPOCH_DAY, today.toString()))
        val opening = ledger(
            ExpenseCategory.PERSONAL, dailyCreditAgorot, period, epoch, prefs.getInt(KEY_EPOCH_CARRY, 0), today,
        ).opening
        val prevOpening = prefs.getInt(KEY_OPENING, Int.MIN_VALUE)
        val prevDay = prefs.getString(KEY_BALANCE_DAY, null)
        val balanceKey = periodStart(today, period).toString()
        prefs.edit()
            .putString(KEY_BALANCE_DAY, balanceKey)
            .putInt(KEY_OPENING, opening)
            .apply()
        if (prevDay != balanceKey || prevOpening != opening) {
            touchUpdatedAt()
        }
    }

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
                .put("fuelBudgetAgorot", fuelBudgetAgorot)
                .put("healthBudgetAgorot", healthBudgetAgorot)
                .put("homeBudgetAgorot", homeBudgetAgorot)
                .put("creditPeriod", creditPeriod.name)
                .put("fuelPeriod", fuelPeriod.name)
                .put("healthPeriod", healthPeriod.name)
                .put("homePeriod", homePeriod.name)
                .put("vacationPeriod", vacationPeriod.name)
            prefs.getString(KEY_FUEL_EPOCH, null)?.let { json.put("fuelEpochDay", it) }
            prefs.getString(KEY_HEALTH_EPOCH, null)?.let { json.put("healthEpochDay", it) }
            prefs.getString(KEY_HOME_EPOCH, null)?.let { json.put("homeEpochDay", it) }
            prefs.getString(KEY_VACATION_EPOCH, null)?.let { json.put("vacationEpochDay", it) }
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
        if (json.has("healthBudgetAgorot")) editor.putInt(KEY_HEALTH_BUDGET, json.getInt("healthBudgetAgorot"))
        if (json.has("homeBudgetAgorot")) editor.putInt(KEY_HOME_BUDGET, json.getInt("homeBudgetAgorot"))
        val legacyPeriod = json.optString("budgetPeriod", BudgetPeriod.DAY.name)
        editor.putString(KEY_CREDIT_PERIOD, json.optString("creditPeriod", legacyPeriod))
        editor.putString(KEY_FUEL_PERIOD, json.optString("fuelPeriod", legacyPeriod))
        editor.putString(KEY_HEALTH_PERIOD, json.optString("healthPeriod", BudgetPeriod.DAY.name))
        editor.putString(KEY_HOME_PERIOD, json.optString("homePeriod", BudgetPeriod.DAY.name))
        editor.putString(KEY_VACATION_PERIOD, json.optString("vacationPeriod", BudgetPeriod.ONCE.name))
        for ((field, key) in listOf("fuelEpochDay" to KEY_FUEL_EPOCH, "healthEpochDay" to KEY_HEALTH_EPOCH, "homeEpochDay" to KEY_HOME_EPOCH, "vacationEpochDay" to KEY_VACATION_EPOCH)) {
            val value = json.optString(field, "")
            if (value.isNotBlank()) editor.putString(key, value) else editor.remove(key)
        }
        val credit = json.optInt("dailyCreditAgorot", dailyCreditAgorot)
        val balanceDay = json.optString("balanceDay", LocalDate.now().toString())
        val opening = json.optInt("openingAgorot", credit)
        editor
            .putString(KEY_BALANCE_DAY, balanceDay)
            .putInt(KEY_OPENING, opening)
            .putString(KEY_EPOCH_DAY, balanceDay)
            .putInt(KEY_EPOCH_CARRY, opening - credit)
            .putLong(KEY_UPDATED_AT, remoteUpdated.takeIf { it > 0 } ?: System.currentTimeMillis())
        editor.apply()
        ensureSettled()
        return true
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
            "HEALTH", "בריאות" -> ExpenseCategory.HEALTH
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
        private const val KEY_HEALTH_BUDGET = "health_budget_agorot"
        private const val KEY_HOME_BUDGET = "home_budget_agorot"
        private const val KEY_BUDGET_PERIOD = "budget_period"
        private const val KEY_CREDIT_PERIOD = "credit_period"
        private const val KEY_FUEL_PERIOD = "fuel_period"
        private const val KEY_HEALTH_PERIOD = "health_period"
        private const val KEY_HOME_PERIOD = "home_period"
        private const val KEY_VACATION_PERIOD = "vacation_period"
        private const val KEY_FUEL_EPOCH = "fuel_epoch_day"
        private const val KEY_HEALTH_EPOCH = "health_epoch_day"
        private const val KEY_HOME_EPOCH = "home_epoch_day"
        private const val KEY_VACATION_EPOCH = "vacation_epoch_day"
        private const val KEY_EXPENSES = "expenses"
        private const val KEY_BALANCE_DAY = "balance_day"
        private const val KEY_OPENING = "opening_agorot"
        private const val KEY_EPOCH_DAY = "epoch_day"
        private const val KEY_EPOCH_CARRY = "epoch_carry_agorot"
        private const val KEY_UPDATED_AT = "updated_at"

        fun periodStart(day: LocalDate, period: BudgetPeriod): LocalDate = when (period) {
            BudgetPeriod.DAY, BudgetPeriod.ONCE -> day
            BudgetPeriod.WEEK -> day.minusDays((day.dayOfWeek.value % 7).toLong())
            BudgetPeriod.MONTH -> day.withDayOfMonth(1)
        }

        fun nextPeriod(start: LocalDate, period: BudgetPeriod): LocalDate = when (period) {
            BudgetPeriod.DAY, BudgetPeriod.ONCE -> start.plusDays(1)
            BudgetPeriod.WEEK -> start.plusWeeks(1)
            BudgetPeriod.MONTH -> start.plusMonths(1)
        }
    }
}
