package com.example.notifications

import android.app.AlarmManager
import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import android.os.Build
import android.util.Log
import com.example.data.AppDatabase
import com.example.data.EventEntity
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch

object NotificationScheduler {

    private const val TAG = "NotificationScheduler"

    fun parseCustomReminders(json: String): List<Int> {
        if (json.isBlank()) return emptyList()
        return try {
            val array = org.json.JSONArray(json)
            val list = mutableListOf<Int>()
            for (i in 0 until array.length()) {
                val raw = array.get(i)
                val d = when (raw) {
                    is Number -> raw.toInt()
                    is String -> {
                        val trimmed = raw.trim().lowercase()
                        when {
                            trimmed.endsWith("m") -> null
                            trimmed.endsWith("d") -> trimmed.removeSuffix("d").toIntOrNull()
                            else -> trimmed.toIntOrNull()
                        }
                    }
                    else -> null
                }
                if (d != null && d > 0 && !list.contains(d)) list.add(d)
            }
            list.sorted()
        } catch (_: Exception) {
            json.split(",")
                .map { it.trim().lowercase() }
                .filter { !it.endsWith("m") }
                .mapNotNull { it.removeSuffix("d").toIntOrNull() }
                .filter { it > 0 }
                .distinct()
                .sorted()
        }
    }

    fun parseCustomMinuteReminders(json: String): List<Int> {
        if (json.isBlank()) return emptyList()
        return try {
            val array = org.json.JSONArray(json)
            val list = mutableListOf<Int>()
            for (i in 0 until array.length()) {
                val raw = array.get(i)
                if (raw is String) {
                    val trimmed = raw.trim().lowercase()
                    if (trimmed.endsWith("m")) {
                        val mins = trimmed.removeSuffix("m").toIntOrNull()
                        if (mins != null && mins > 0 && !list.contains(mins)) {
                            list.add(mins)
                        }
                    }
                }
            }
            list.sorted()
        } catch (_: Exception) {
            json.split(",")
                .map { it.trim().lowercase() }
                .filter { it.endsWith("m") }
                .mapNotNull { it.removeSuffix("m").toIntOrNull() }
                .filter { it > 0 }
                .distinct()
                .sorted()
        }
    }

    fun serializeCustomReminders(days: Collection<Int>, minutes: Collection<Int> = emptyList()): String {
        val array = org.json.JSONArray()
        days.filter { it > 0 }.distinct().sorted().forEach { array.put(it) }
        minutes.filter { it > 0 }.distinct().sorted().forEach { array.put("${it}m") }
        return array.toString()
    }

    fun formatMinutesShort(minutes: Int): String {
        return when {
            minutes < 60 -> "${minutes}m"
            minutes % 60 == 0 -> "${minutes / 60}h (${minutes}m)"
            else -> "${minutes / 60}h ${minutes % 60}m"
        }
    }

    fun formatMinutesBefore(minutes: Int): String {
        return when {
            minutes == 1 -> "1 min before"
            minutes < 60 -> "$minutes mins before"
            minutes % 60 == 0 -> {
                val hrs = minutes / 60
                "$hrs ${if (hrs == 1) "hr" else "hrs"} ($minutes min) before"
            }
            else -> "${minutes / 60}h ${minutes % 60}m before"
        }
    }

    fun scheduleReminders(context: Context, event: EventEntity) {
        val alarmManager = context.getSystemService(Context.ALARM_SERVICE) as AlarmManager
        val now = System.currentTimeMillis()

        // Check event custom reminders or category-specific custom reminders
        val categoryItem = com.example.data.CategoryManager.getCategoryByName(context, event.category)
        val hasExplicitCustomJson = event.customRemindersJson.isNotBlank()
        val eventDayReminders = parseCustomReminders(event.customRemindersJson)
        val eventMinuteReminders = parseCustomMinuteReminders(event.customRemindersJson)

        val daysSet = mutableSetOf<Int>()
        val minutesSet = mutableSetOf<Int>()

        if (hasExplicitCustomJson) {
            daysSet.addAll(eventDayReminders)
            minutesSet.addAll(eventMinuteReminders)
        } else {
            if (event.notify1DayBefore) daysSet.add(1)
            categoryItem.customReminders.forEach { if (it > 0) daysSet.add(it) }
            categoryItem.customMinuteReminders.forEach { if (it > 0) minutesSet.add(it) }
        }

        if (daysSet.isNotEmpty()) {
            daysSet.forEach { days ->
                val triggerTime = event.targetTimeMillis - (days * 24 * 3600 * 1000L)
                if (triggerTime > now) {
                    scheduleAlarm(context, alarmManager, event, "${days}days", triggerTime)
                } else {
                    cancelAlarm(context, alarmManager, event, "${days}days")
                }
            }
        } else {
            cancelAlarm(context, alarmManager, event, "1day")
        }

        // Custom Minute Reminders
        minutesSet.forEach { mins ->
            val triggerTime = event.targetTimeMillis - (mins * 60_000L)
            if (triggerTime > now) {
                scheduleAlarm(context, alarmManager, event, "${mins}mins", triggerTime)
            } else {
                cancelAlarm(context, alarmManager, event, "${mins}mins")
            }
        }

        // 6 Hours before
        if (event.notify6HoursBefore) {
            val triggerTime = event.targetTimeMillis - (6 * 3600 * 1000L)
            if (triggerTime > now) {
                scheduleAlarm(context, alarmManager, event, "6hours", triggerTime)
            } else {
                cancelAlarm(context, alarmManager, event, "6hours")
            }
        } else {
            cancelAlarm(context, alarmManager, event, "6hours")
        }

        // 1 Hour before
        if (event.notify1HourBefore) {
            val triggerTime = event.targetTimeMillis - (3600 * 1000L)
            if (triggerTime > now) {
                scheduleAlarm(context, alarmManager, event, "1hour", triggerTime)
            } else {
                cancelAlarm(context, alarmManager, event, "1hour")
            }
        } else {
            cancelAlarm(context, alarmManager, event, "1hour")
        }

        // At Expiry
        if (event.notifyAtExpiry) {
            val triggerTime = event.targetTimeMillis
            if (triggerTime > now) {
                scheduleAlarm(context, alarmManager, event, "expiry", triggerTime)
            } else {
                cancelAlarm(context, alarmManager, event, "expiry")
            }
        } else {
            cancelAlarm(context, alarmManager, event, "expiry")
        }
    }

    fun cancelAllReminders(context: Context, event: EventEntity) {
        val alarmManager = context.getSystemService(Context.ALARM_SERVICE) as AlarmManager
        val categoryItem = com.example.data.CategoryManager.getCategoryByName(context, event.category)
        val eventDayReminders = parseCustomReminders(event.customRemindersJson)
        val eventMinuteReminders = parseCustomMinuteReminders(event.customRemindersJson)

        eventDayReminders.forEach { days ->
            cancelAlarm(context, alarmManager, event, "${days}days")
        }
        eventMinuteReminders.forEach { mins ->
            cancelAlarm(context, alarmManager, event, "${mins}mins")
        }
        categoryItem.customReminders.forEach { days ->
            cancelAlarm(context, alarmManager, event, "${days}days")
        }
        categoryItem.customMinuteReminders.forEach { mins ->
            cancelAlarm(context, alarmManager, event, "${mins}mins")
        }
        cancelAlarm(context, alarmManager, event, "${categoryItem.notifyDaysBefore}days")
        listOf(1, 2, 3, 5, 7, 14, 30).forEach { d ->
            cancelAlarm(context, alarmManager, event, "${d}days")
        }
        listOf(5, 10, 15, 30, 45, 90, 120).forEach { m ->
            cancelAlarm(context, alarmManager, event, "${m}mins")
        }
        cancelAlarm(context, alarmManager, event, "1day")
        cancelAlarm(context, alarmManager, event, "6hours")
        cancelAlarm(context, alarmManager, event, "1hour")
        cancelAlarm(context, alarmManager, event, "expiry")
    }

    /**
     * Exact alarm scheduling logic following modern Android AlarmManager practices (as used in PinIt).
     * Automatically handles Android 12+ (API 31+) canScheduleExactAlarms checks,
     * Doze mode / Idle allow-while-idle, and falls back gracefully if permissions are restricted.
     */
    private fun scheduleAlarm(
        context: Context,
        alarmManager: AlarmManager,
        event: EventEntity,
        type: String,
        triggerTimeMillis: Long
    ) {
        val intent = Intent(context, EventAlarmReceiver::class.java).apply {
            putExtra("EXTRA_EVENT_ID", event.id)
            putExtra("EXTRA_EVENT_TITLE", event.title)
            putExtra("EXTRA_EVENT_DESC", event.description)
            putExtra("EXTRA_EVENT_ICON", event.icon)
            putExtra("EXTRA_EVENT_IMAGE", event.imageUrl)
            putExtra("EXTRA_EVENT_LINK", event.linkUrl)
            putExtra("EXTRA_TARGET_TIME", event.targetTimeMillis)
            putExtra("EXTRA_REMINDER_TYPE", type)
        }
        val requestCode = ((event.id.hashCode() * 31 + type.hashCode()) and 0x7FFFFFFF)
        val pendingIntent = PendingIntent.getBroadcast(
            context,
            requestCode,
            intent,
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        )

        try {
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
                if (alarmManager.canScheduleExactAlarms()) {
                    alarmManager.setExactAndAllowWhileIdle(
                        AlarmManager.RTC_WAKEUP,
                        triggerTimeMillis,
                        pendingIntent
                    )
                } else {
                    // Fallback to inexact allow while idle if exact alarms permission is disabled
                    alarmManager.setAndAllowWhileIdle(
                        AlarmManager.RTC_WAKEUP,
                        triggerTimeMillis,
                        pendingIntent
                    )
                }
            } else if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.M) {
                alarmManager.setExactAndAllowWhileIdle(
                    AlarmManager.RTC_WAKEUP,
                    triggerTimeMillis,
                    pendingIntent
                )
            } else {
                alarmManager.setExact(
                    AlarmManager.RTC_WAKEUP,
                    triggerTimeMillis,
                    pendingIntent
                )
            }
        } catch (e: SecurityException) {
            Log.w(TAG, "Exact alarm permission unavailable, falling back to setAndAllowWhileIdle", e)
            try {
                if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.M) {
                    alarmManager.setAndAllowWhileIdle(
                        AlarmManager.RTC_WAKEUP,
                        triggerTimeMillis,
                        pendingIntent
                    )
                } else {
                    alarmManager.set(AlarmManager.RTC_WAKEUP, triggerTimeMillis, pendingIntent)
                }
            } catch (ex: Exception) {
                Log.e(TAG, "Failed to schedule alarm", ex)
            }
        }
    }

    private fun cancelAlarm(
        context: Context,
        alarmManager: AlarmManager,
        event: EventEntity,
        type: String
    ) {
        val intent = Intent(context, EventAlarmReceiver::class.java)
        val requestCode = ((event.id.hashCode() * 31 + type.hashCode()) and 0x7FFFFFFF)
        val pendingIntent = PendingIntent.getBroadcast(
            context,
            requestCode,
            intent,
            PendingIntent.FLAG_NO_CREATE or PendingIntent.FLAG_IMMUTABLE
        )
        if (pendingIntent != null) {
            alarmManager.cancel(pendingIntent)
            pendingIntent.cancel()
        }
    }

    /**
     * Reschedules all upcoming reminders for all active events (called on device boot or package replace).
     */
    fun rescheduleAllActive(context: Context) {
        CoroutineScope(Dispatchers.IO).launch {
            try {
                val dao = AppDatabase.getDatabase(context).eventDao()
                val now = System.currentTimeMillis()
                val activeEvents = dao.getAllEvents().filter { !it.isCompleted && it.targetTimeMillis > now }
                for (event in activeEvents) {
                    scheduleReminders(context, event)
                }
            } catch (e: Exception) {
                Log.e(TAG, "Error rescheduling active alarms", e)
            }
        }
    }
}
