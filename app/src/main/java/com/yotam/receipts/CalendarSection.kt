package com.yotam.receipts

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import java.time.DayOfWeek
import java.time.LocalDate
import java.time.YearMonth
import java.time.format.TextStyle
import java.util.Locale

@Composable
fun MonthCalendar(
    month: YearMonth,
    selectedDay: LocalDate,
    totals: Map<LocalDate, ExpenseStore.DayTotal>,
    onMonthChange: (YearMonth) -> Unit,
    onDayClick: (LocalDate) -> Unit,
    formatShekels: (Int) -> String,
) {
    val today = LocalDate.now()
    val hebrew = Locale("he", "IL")
    val monthTitle = "${month.month.getDisplayName(TextStyle.FULL, hebrew)} ${month.year}"

    Column(Modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(8.dp)) {
        Row(
            Modifier.fillMaxWidth(),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.SpaceBetween,
        ) {
            IconButton(onClick = { onMonthChange(month.plusMonths(1)) }) {
                Text("›", fontSize = 22.sp, fontWeight = FontWeight.Bold)
            }
            Text(monthTitle, style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.SemiBold)
            IconButton(onClick = { onMonthChange(month.minusMonths(1)) }) {
                Text("‹", fontSize = 22.sp, fontWeight = FontWeight.Bold)
            }
        }

        Row(Modifier.fillMaxWidth()) {
            // Sunday-first (common in Israel)
            val days = listOf(
                DayOfWeek.SUNDAY, DayOfWeek.MONDAY, DayOfWeek.TUESDAY, DayOfWeek.WEDNESDAY,
                DayOfWeek.THURSDAY, DayOfWeek.FRIDAY, DayOfWeek.SATURDAY,
            )
            days.forEach { dow ->
                Text(
                    dow.getDisplayName(TextStyle.NARROW, hebrew),
                    modifier = Modifier.weight(1f),
                    textAlign = TextAlign.Center,
                    style = MaterialTheme.typography.labelMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
        }

        val first = month.atDay(1)
        // Offset so Sunday = 0
        val startOffset = (first.dayOfWeek.value % 7) // Mon=1…Sun=7 → Sun=0
        val daysInMonth = month.lengthOfMonth()
        val cells = startOffset + daysInMonth
        val rows = (cells + 6) / 7

        Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
            repeat(rows) { row ->
                Row(
                    Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(4.dp),
                ) {
                    repeat(7) { col ->
                        val index = row * 7 + col
                        val dayNum = index - startOffset + 1
                        if (dayNum in 1..daysInMonth) {
                            val date = month.atDay(dayNum)
                            val total = totals[date]
                            val selected = date == selectedDay
                            val isToday = date == today
                            DayCell(
                                day = dayNum,
                                amountLabel = total?.takeIf { it.totalAgorot > 0 }?.let {
                                    formatShekels(it.totalAgorot)
                                },
                                selected = selected,
                                isToday = isToday,
                                hasHome = (total?.homeAgorot ?: 0) > 0,
                                hasVacation = (total?.vacationAgorot ?: 0) > 0,
                                hasFuel = (total?.fuelAgorot ?: 0) > 0,
                                hasHealth = (total?.healthAgorot ?: 0) > 0,
                                onClick = { onDayClick(date) },
                                modifier = Modifier.weight(1f),
                            )
                        } else {
                            Box(Modifier.weight(1f).aspectRatio(0.85f))
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun DayCell(
    day: Int,
    amountLabel: String?,
    selected: Boolean,
    isToday: Boolean,
    hasHome: Boolean,
    hasVacation: Boolean,
    hasFuel: Boolean,
    hasHealth: Boolean,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val shape = RoundedCornerShape(10.dp)
    val bg = when {
        selected -> MaterialTheme.colorScheme.primary.copy(alpha = 0.18f)
        amountLabel != null -> Color(0xFFE7F6EC)
        else -> Color.Transparent
    }
    val borderColor = when {
        selected -> MaterialTheme.colorScheme.primary
        isToday -> MaterialTheme.colorScheme.outline
        else -> Color.Transparent
    }
    Column(
        modifier
            .aspectRatio(0.85f)
            .clip(shape)
            .background(bg, shape)
            .then(
                if (borderColor != Color.Transparent) {
                    Modifier.border(1.5.dp, borderColor, shape)
                } else {
                    Modifier
                },
            )
            .clickable(onClick = onClick)
            .padding(4.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.SpaceBetween,
    ) {
        Text(
            day.toString(),
            style = MaterialTheme.typography.labelLarge,
            fontWeight = if (selected || isToday) FontWeight.Bold else FontWeight.Normal,
        )
        if (amountLabel != null) {
            Text(
                amountLabel,
                style = MaterialTheme.typography.labelSmall.copy(fontSize = 9.sp),
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
                color = MaterialTheme.colorScheme.primary,
                textAlign = TextAlign.Center,
            )
        } else {
            Text(" ", style = MaterialTheme.typography.labelSmall.copy(fontSize = 9.sp))
        }
        val marks = buildString {
            if (hasFuel) append("ד")
            if (hasHealth) append("ר")
            if (hasVacation) append("ח")
            if (hasHome) append("ב")
        }
        if (marks.isNotEmpty()) {
            Text(marks, style = MaterialTheme.typography.labelSmall.copy(fontSize = 8.sp), color = MaterialTheme.colorScheme.secondary)
        }
    }
}

/** Compact shekel label for tiny calendar cells, e.g. 35 or 1.2k */
fun compactShekels(agorot: Int): String {
    val shekels = agorot / 100.0
    return when {
        shekels >= 1000 -> String.format(java.util.Locale.US, "%.1fk", shekels / 1000.0)
        shekels == shekels.toLong().toDouble() -> shekels.toLong().toString()
        else -> String.format(java.util.Locale.US, "%.0f", shekels)
    }
}
