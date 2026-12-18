package com.example.data.model

import java.text.SimpleDateFormat
import java.util.Calendar
import java.util.Date
import java.util.Locale

enum class TaskFrequency(val wireValue: String, val label: String) {
    NONE("none", "One-time"),
    DAILY("daily", "Daily"),
    WEEKLY("weekly", "Weekly");

    companion object {
        fun fromWire(raw: String?): TaskFrequency = when (raw?.trim()?.lowercase(Locale.US)) {
            "daily" -> DAILY
            "weekly" -> WEEKLY
            else -> NONE
        }
    }
}

enum class TaskPriority(val wireValue: String, val label: String) {
    HIGH("HIGH", "High"),
    MEDIUM("MEDIUM", "Medium"),
    LOW("LOW", "Low");

    companion object {
        fun fromWire(raw: String?): TaskPriority = when (raw?.trim()?.uppercase(Locale.US)) {
            "HIGH" -> HIGH
            "LOW" -> LOW
            else -> MEDIUM
        }
    }
}

enum class TaskStatus(val wireValue: String) {
    PENDING("PENDING"),
    COMPLETED("COMPLETED");

    companion object {
        fun fromWire(raw: String?): TaskStatus = when (raw?.trim()?.uppercase(Locale.US)) {
            "COMPLETED", "DONE" -> COMPLETED
            else -> PENDING
        }
    }
}

object TaskCategories {
    val all = listOf("Focus", "Health", "Work", "Errands", "Personal")
}

object DateUtils {
    private fun isoFormat(): SimpleDateFormat = SimpleDateFormat("yyyy-MM-dd", Locale.US)
    private fun shortDisplayFormat(): SimpleDateFormat = SimpleDateFormat("MMM d", Locale.US)
    private fun headerDisplayFormat(): SimpleDateFormat = SimpleDateFormat("EEEE, MMM d", Locale.US)

    fun todayIso(): String = isoFormat().format(Date())

    fun todayHeader(): String = headerDisplayFormat().format(Date())

    fun addDays(isoDate: String, days: Int): String {
        val formatter = isoFormat()
        val parsed = runCatching { formatter.parse(isoDate) }.getOrNull() ?: Date()
        val calendar = Calendar.getInstance().apply {
            time = parsed
            add(Calendar.DAY_OF_YEAR, days)
        }
        return formatter.format(calendar.time)
    }

    fun formatFriendlyDate(isoDate: String): String {
        val today = todayIso()
        val tomorrow = addDays(today, 1)
        return when (isoDate) {
            today -> "Today"
            tomorrow -> "Tomorrow"
            else -> {
                val parsed = runCatching { isoFormat().parse(isoDate) }.getOrNull()
                if (parsed != null) shortDisplayFormat().format(parsed) else isoDate
            }
        }
    }
}
