package com.example.util

import android.content.Context
import android.net.Uri
import com.example.BuildConfig
import com.example.ai.OcrMode
import com.example.ai.OpenRouterExpiryService
import com.example.data.AppDatabase
import com.example.data.CategoryItem
import com.example.data.CategoryManager
import com.example.data.EventEntity
import com.example.notifications.NotificationScheduler
import com.example.widget.CounterWidgetProvider
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import org.json.JSONArray
import org.json.JSONObject
import java.io.ByteArrayOutputStream
import java.io.File
import java.io.FileInputStream
import java.io.FileOutputStream
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import java.util.zip.ZipEntry
import java.util.zip.ZipInputStream
import java.util.zip.ZipOutputStream

enum class BackupImportMode {
    MERGE,
    REPLACE
}

data class BackupExportSummary(
    val eventCount: Int,
    val imageCount: Int,
    val categoryCount: Int,
    val includedCredentials: Boolean
)

data class BackupPreview(
    val formatVersion: Int,
    val appVersion: String,
    val exportedAtMillis: Long,
    val eventCount: Int,
    val categoryCount: Int,
    val imageCount: Int,
    val hasSettings: Boolean,
    val hasCredentials: Boolean
)

data class BackupImportSummary(
    val eventsImported: Int,
    val eventsSkippedDuplicates: Int,
    val imagesRestored: Int,
    val categoriesRestored: Int,
    val settingsRestored: Boolean,
    val credentialsRestored: Boolean
)

object BackupManager {

    private const val BACKUP_FORMAT_VERSION = 1
    private const val BACKUP_JSON_ENTRY = "backup.json"
    private const val IMAGES_DIR_PREFIX = "images/"
    private const val COUNTER_PREFS_NAME = "counter_app_prefs"
    private const val MAX_JSON_BYTES = 10 * 1024 * 1024 // 10 MB
    private const val MAX_IMAGE_BYTES = 25 * 1024 * 1024 // 25 MB
    private const val MAX_IMAGE_ENTRIES = 500

    fun defaultBackupFileName(): String {
        val formatter = SimpleDateFormat("yyyyMMdd-HHmm", Locale.US)
        return "Evenza-Backup-${formatter.format(Date())}.zip"
    }

    suspend fun exportBackupToZip(
        context: Context,
        destinationUri: Uri,
        includeCredentials: Boolean
    ): BackupExportSummary = withContext(Dispatchers.IO) {
        val db = AppDatabase.getDatabase(context)
        val events = db.eventDao().getAllEvents()
        val categories = CategoryManager.getCategories(context)
        val prefs = context.getSharedPreferences(COUNTER_PREFS_NAME, Context.MODE_PRIVATE)

        val apiKey = prefs.getString("openrouter_api_key", "") ?: ""
        val credentialsActuallyIncluded = includeCredentials && apiKey.isNotBlank()

        val settingsObj = JSONObject().apply {
            put("sort_mode", prefs.getString("sort_mode", "URGENCY") ?: "URGENCY")
            put("theme_mode", prefs.getString("theme_mode", "System") ?: "System")
            put("time_format", prefs.getString("time_format", "12h") ?: "12h")
            put("ui_scale", prefs.getFloat("ui_scale", 1.0f).toDouble())
            if (includeCredentials) {
                put("openrouter_api_key", apiKey)
            }
            put(
                "openrouter_model",
                prefs.getString("openrouter_model", OpenRouterExpiryService.DEFAULT_MODEL)
                    ?: OpenRouterExpiryService.DEFAULT_MODEL
            )
            put(
                "openrouter_base_url",
                prefs.getString("openrouter_base_url", OpenRouterExpiryService.DEFAULT_BASE_URL)
                    ?: OpenRouterExpiryService.DEFAULT_BASE_URL
            )
            put(
                "openrouter_system_prompt",
                prefs.getString("openrouter_system_prompt", OpenRouterExpiryService.DEFAULT_SYSTEM_PROMPT)
                    ?: OpenRouterExpiryService.DEFAULT_SYSTEM_PROMPT
            )
            put("ocr_mode", prefs.getString("ocr_mode", OcrMode.DEEP_SCAN.name) ?: OcrMode.DEEP_SCAN.name)
            put("ocr_max_res", prefs.getInt("ocr_max_res", 1800))
            put("ocr_contrast_boost", prefs.getBoolean("ocr_contrast_boost", true))
            put("ocr_sharpening", prefs.getBoolean("ocr_sharpening", true))
            put("ocr_rotations", prefs.getBoolean("ocr_rotations", false))
        }

        val categoriesArray = JSONArray()
        for (cat in categories) {
            val remindersArray = JSONArray()
            cat.customReminders.filter { it > 0 }.distinct().sorted().forEach { remindersArray.put(it) }
            val minuteRemindersArray = JSONArray()
            cat.customMinuteReminders.filter { it > 0 }.distinct().sorted().forEach { minuteRemindersArray.put(it) }

            categoriesArray.put(
                JSONObject().apply {
                    put("name", cat.name)
                    put("icon", cat.icon)
                    put("colorHex", cat.colorHex)
                    put("notifyDaysBefore", cat.notifyDaysBefore)
                    put("customReminders", remindersArray)
                    put("customMinuteReminders", minuteRemindersArray)
                }
            )
        }

        // Map local file absolute path -> archive entry path ("images/...") to avoid duplicates
        val localFilesToArchive = LinkedHashMap<String, String>()
        val usedArchiveNames = mutableSetOf<String>()
        val eventsArray = JSONArray()

        events.forEachIndexed { index, event ->
            var archivePath = ""
            val rawImageUrl = event.imageUrl.trim()
            if (rawImageUrl.isNotBlank() &&
                !rawImageUrl.startsWith("http://", ignoreCase = true) &&
                !rawImageUrl.startsWith("https://", ignoreCase = true) &&
                !rawImageUrl.startsWith("content://", ignoreCase = true)
            ) {
                val file = File(rawImageUrl)
                if (file.exists() && file.isFile && file.canRead() && file.length() > 0) {
                    val existing = localFilesToArchive[file.absolutePath]
                    if (existing != null) {
                        archivePath = existing
                    } else {
                        val sanitizedBase = sanitizeFileName(file.name.ifBlank { "event_${index}.jpg" })
                        var candidate = "$IMAGES_DIR_PREFIX$sanitizedBase"
                        var suffix = 1
                        while (usedArchiveNames.contains(candidate)) {
                            candidate = "${IMAGES_DIR_PREFIX}${suffix}_$sanitizedBase"
                            suffix++
                        }
                        usedArchiveNames.add(candidate)
                        localFilesToArchive[file.absolutePath] = candidate
                        archivePath = candidate
                    }
                }
            }

            eventsArray.put(
                JSONObject().apply {
                    put("title", event.title)
                    put("description", event.description)
                    put("startTimeMillis", event.startTimeMillis)
                    put("targetTimeMillis", event.targetTimeMillis)
                    put("icon", event.icon)
                    put("colorHex", event.colorHex)
                    put("category", event.category)
                    put("priority", event.priority)
                    put("createdDateMillis", event.createdDateMillis)
                    put("isCompleted", event.isCompleted)
                    put("customOrder", event.customOrder)
                    put("notify1DayBefore", event.notify1DayBefore)
                    put("notify6HoursBefore", event.notify6HoursBefore)
                    put("notify1HourBefore", event.notify1HourBefore)
                    put("notifyAtExpiry", event.notifyAtExpiry)
                    put("linkUrl", event.linkUrl)
                    put("imageUrl", rawImageUrl)
                    put("imageArchivePath", archivePath)
                    put("customRemindersJson", event.customRemindersJson)
                }
            )
        }

        val root = JSONObject().apply {
            put("formatVersion", BACKUP_FORMAT_VERSION)
            put("app", "Evenza")
            put("appVersion", BuildConfig.VERSION_NAME)
            put("appVersionCode", BuildConfig.VERSION_CODE)
            put("exportedAtMillis", System.currentTimeMillis())
            put("includesCredentials", credentialsActuallyIncluded)
            put("settings", settingsObj)
            put("categories", categoriesArray)
            put("events", eventsArray)
        }

        val outputStream = context.contentResolver.openOutputStream(destinationUri)
            ?: throw IllegalStateException("Could not open selected file for writing.")

        var imagesWritten = 0
        ZipOutputStream(outputStream.buffered()).use { zos ->
            // Write backup.json
            zos.putNextEntry(ZipEntry(BACKUP_JSON_ENTRY))
            zos.write(root.toString(2).toByteArray(Charsets.UTF_8))
            zos.closeEntry()

            // Write local attached images
            for ((localPath, archiveEntryName) in localFilesToArchive) {
                val file = File(localPath)
                if (file.exists() && file.isFile && file.canRead()) {
                    zos.putNextEntry(ZipEntry(archiveEntryName))
                    FileInputStream(file).use { fis ->
                        fis.copyTo(zos)
                    }
                    zos.closeEntry()
                    imagesWritten++
                }
            }
        }

        BackupExportSummary(
            eventCount = events.size,
            imageCount = imagesWritten,
            categoryCount = categories.size,
            includedCredentials = credentialsActuallyIncluded
        )
    }

    suspend fun inspectBackupZip(
        context: Context,
        sourceUri: Uri
    ): BackupPreview = withContext(Dispatchers.IO) {
        val inputStream = context.contentResolver.openInputStream(sourceUri)
            ?: throw IllegalStateException("Could not open selected backup file.")

        var jsonText: String? = null
        var imageEntriesCount = 0

        ZipInputStream(inputStream.buffered()).use { zis ->
            var entry = zis.nextEntry
            while (entry != null) {
                val name = entry.name
                if (!entry.isDirectory && isSafeZipEntryName(name)) {
                    if (name == BACKUP_JSON_ENTRY) {
                        jsonText = readBoundedBytes(zis, MAX_JSON_BYTES).toString(Charsets.UTF_8)
                    } else if (name.startsWith(IMAGES_DIR_PREFIX) && name.length > IMAGES_DIR_PREFIX.length) {
                        imageEntriesCount++
                    }
                }
                zis.closeEntry()
                entry = zis.nextEntry
            }
        }

        val rawJson = jsonText
            ?: throw IllegalArgumentException("This ZIP file is not a valid Evenza backup (missing backup.json).")

        val root = try {
            JSONObject(rawJson)
        } catch (e: Exception) {
            throw IllegalArgumentException("Backup file metadata is corrupted or unreadable.")
        }

        val settingsObj = root.optJSONObject("settings")
        val eventsArr = root.optJSONArray("events")
        val categoriesArr = root.optJSONArray("categories")

        if (settingsObj == null && eventsArr == null && categoriesArr == null) {
            throw IllegalArgumentException("Backup file does not contain recognizable Evenza data.")
        }

        val apiKeyInBackup = settingsObj?.optString("openrouter_api_key", "") ?: ""

        BackupPreview(
            formatVersion = root.optInt("formatVersion", 1),
            appVersion = root.optString("appVersion", "Unknown"),
            exportedAtMillis = root.optLong("exportedAtMillis", 0L),
            eventCount = eventsArr?.length() ?: 0,
            categoryCount = categoriesArr?.length() ?: 0,
            imageCount = imageEntriesCount,
            hasSettings = settingsObj != null,
            hasCredentials = apiKeyInBackup.isNotBlank()
        )
    }

    suspend fun importBackupFromZip(
        context: Context,
        sourceUri: Uri,
        mode: BackupImportMode,
        restoreSettings: Boolean = true,
        restoreCredentials: Boolean = true,
        restoreCategories: Boolean = true,
        restoreEvents: Boolean = true
    ): BackupImportSummary = withContext(Dispatchers.IO) {
        val inputStream = context.contentResolver.openInputStream(sourceUri)
            ?: throw IllegalStateException("Could not open selected backup file.")

        var jsonText: String? = null
        val restoredImageMap = mutableMapOf<String, String>()
        var imagesRestored = 0

        val eventImagesDir = File(context.filesDir, "event_images").apply {
            if (!exists()) mkdirs()
        }
        val canonicalImagesDir = eventImagesDir.canonicalPath
        val batchTimestamp = System.currentTimeMillis()

        ZipInputStream(inputStream.buffered()).use { zis ->
            var entry = zis.nextEntry
            while (entry != null) {
                val entryName = entry.name
                if (!entry.isDirectory && isSafeZipEntryName(entryName)) {
                    if (entryName == BACKUP_JSON_ENTRY) {
                        jsonText = readBoundedBytes(zis, MAX_JSON_BYTES).toString(Charsets.UTF_8)
                    } else if (restoreEvents &&
                        entryName.startsWith(IMAGES_DIR_PREFIX) &&
                        entryName.length > IMAGES_DIR_PREFIX.length &&
                        imagesRestored < MAX_IMAGE_ENTRIES
                    ) {
                        val safeLeafName = sanitizeFileName(File(entryName).name)
                        if (safeLeafName.isNotBlank()) {
                            val destFile = File(eventImagesDir, "restored_${batchTimestamp}_${imagesRestored}_$safeLeafName")
                            if (destFile.canonicalPath.startsWith("$canonicalImagesDir${File.separator}")) {
                                val copied = copyBoundedToFile(zis, destFile, MAX_IMAGE_BYTES)
                                if (copied > 0) {
                                    restoredImageMap[entryName] = destFile.absolutePath
                                    imagesRestored++
                                } else {
                                    destFile.delete()
                                }
                            }
                        }
                    }
                }
                zis.closeEntry()
                entry = zis.nextEntry
            }
        }

        val rawJson = jsonText
            ?: throw IllegalArgumentException("This ZIP file is not a valid Evenza backup (missing backup.json).")

        val root = try {
            JSONObject(rawJson)
        } catch (e: Exception) {
            throw IllegalArgumentException("Backup file metadata is corrupted or unreadable.")
        }

        // 1. Restore Categories
        var categoriesRestoredCount = 0
        if (restoreCategories) {
            val categoriesArr = root.optJSONArray("categories")
            if (categoriesArr != null && categoriesArr.length() > 0) {
                val parsedCategories = parseCategories(categoriesArr)
                if (parsedCategories.isNotEmpty()) {
                    if (mode == BackupImportMode.REPLACE) {
                        CategoryManager.saveCategories(context, parsedCategories)
                        categoriesRestoredCount = parsedCategories.size
                    } else {
                        val existing = CategoryManager.getCategories(context).toMutableList()
                        for (incoming in parsedCategories) {
                            val exists = existing.any { it.name.equals(incoming.name, ignoreCase = true) }
                            if (!exists) {
                                existing.add(incoming)
                                categoriesRestoredCount++
                            }
                        }
                        CategoryManager.saveCategories(context, existing)
                    }
                }
            }
        }

        // 2. Restore Settings & Credentials
        var settingsRestored = false
        var credentialsRestored = false
        val settingsObj = root.optJSONObject("settings")
        if (settingsObj != null && (restoreSettings || restoreCredentials)) {
            val prefs = context.getSharedPreferences(COUNTER_PREFS_NAME, Context.MODE_PRIVATE)
            val editor = prefs.edit()

            if (restoreSettings) {
                settingsObj.optString("sort_mode", "").takeIf { it.isNotBlank() }?.let {
                    editor.putString("sort_mode", if (it == "CUSTOM") "CUSTOM" else "URGENCY")
                }
                settingsObj.optString("theme_mode", "").takeIf { it in listOf("System", "Light", "Dark") }?.let {
                    editor.putString("theme_mode", it)
                }
                settingsObj.optString("time_format", "").takeIf { it in listOf("12h", "24h") }?.let {
                    editor.putString("time_format", it)
                }
                if (settingsObj.has("ui_scale")) {
                    val scale = settingsObj.optDouble("ui_scale", 1.0).toFloat().coerceIn(0.8f, 1.3f)
                    editor.putFloat("ui_scale", scale)
                }
                settingsObj.optString("openrouter_model", "").trim().takeIf { it.isNotBlank() }?.let {
                    editor.putString("openrouter_model", it)
                }
                settingsObj.optString("openrouter_base_url", "").trim().takeIf { it.isNotBlank() }?.let {
                    editor.putString("openrouter_base_url", it)
                }
                settingsObj.optString("openrouter_system_prompt", "").takeIf { it.isNotBlank() }?.let {
                    editor.putString("openrouter_system_prompt", it)
                }
                settingsObj.optString("ocr_mode", "").takeIf { it.isNotBlank() }?.let { modeName ->
                    val validMode = try {
                        OcrMode.valueOf(modeName).name
                    } catch (_: Exception) {
                        null
                    }
                    if (validMode != null) {
                        editor.putString("ocr_mode", validMode)
                    }
                }
                if (settingsObj.has("ocr_max_res")) {
                    val res = settingsObj.optInt("ocr_max_res", 1800).coerceIn(800, 4000)
                    editor.putInt("ocr_max_res", res)
                }
                if (settingsObj.has("ocr_contrast_boost")) {
                    editor.putBoolean("ocr_contrast_boost", settingsObj.optBoolean("ocr_contrast_boost", true))
                }
                if (settingsObj.has("ocr_sharpening")) {
                    editor.putBoolean("ocr_sharpening", settingsObj.optBoolean("ocr_sharpening", true))
                }
                if (settingsObj.has("ocr_rotations")) {
                    editor.putBoolean("ocr_rotations", settingsObj.optBoolean("ocr_rotations", false))
                }
                settingsRestored = true
            }

            if (restoreCredentials) {
                val backupKey = settingsObj.optString("openrouter_api_key", "").trim()
                if (backupKey.isNotBlank()) {
                    editor.putString("openrouter_api_key", backupKey)
                    credentialsRestored = true
                }
            }

            editor.commit()
        }

        // 3. Restore Events
        var eventsImported = 0
        var eventsSkipped = 0
        if (restoreEvents) {
            val dao = AppDatabase.getDatabase(context).eventDao()
            val eventsArr = root.optJSONArray("events")
            val parsedEvents = mutableListOf<EventEntity>()

            if (eventsArr != null) {
                for (i in 0 until eventsArr.length()) {
                    val obj = eventsArr.optJSONObject(i) ?: continue
                    val title = obj.optString("title", "").trim()
                    if (title.isBlank()) continue

                    val archivePath = obj.optString("imageArchivePath", "").trim()
                    val originalImageUrl = obj.optString("imageUrl", "").trim()
                    val resolvedImageUrl = when {
                        archivePath.isNotBlank() && restoredImageMap.containsKey(archivePath) -> {
                            restoredImageMap[archivePath]!!
                        }
                        originalImageUrl.startsWith("http://", ignoreCase = true) ||
                            originalImageUrl.startsWith("https://", ignoreCase = true) -> {
                            originalImageUrl
                        }
                        else -> ""
                    }

                    val now = System.currentTimeMillis()
                    parsedEvents.add(
                        EventEntity(
                            id = 0L,
                            title = title,
                            description = obj.optString("description", ""),
                            startTimeMillis = obj.optLong("startTimeMillis", now),
                            targetTimeMillis = obj.optLong("targetTimeMillis", now + 86400_000L),
                            icon = obj.optString("icon", "⏳").ifBlank { "⏳" },
                            colorHex = obj.optString("colorHex", "#6366F1").ifBlank { "#6366F1" },
                            category = obj.optString("category", "General").ifBlank { "General" },
                            priority = obj.optInt("priority", 0),
                            createdDateMillis = obj.optLong("createdDateMillis", now),
                            isCompleted = obj.optBoolean("isCompleted", false),
                            customOrder = obj.optInt("customOrder", i),
                            notify1DayBefore = obj.optBoolean("notify1DayBefore", false),
                            notify6HoursBefore = obj.optBoolean("notify6HoursBefore", false),
                            notify1HourBefore = obj.optBoolean("notify1HourBefore", false),
                            notifyAtExpiry = obj.optBoolean("notifyAtExpiry", true),
                            linkUrl = obj.optString("linkUrl", ""),
                            imageUrl = resolvedImageUrl,
                            customRemindersJson = obj.optString("customRemindersJson", "")
                        )
                    )
                }
            }

            if (mode == BackupImportMode.REPLACE) {
                val existingEvents = dao.getAllEvents()
                for (existing in existingEvents) {
                    NotificationScheduler.cancelAllReminders(context, existing)
                }
                dao.deleteAllEvents()
                if (parsedEvents.isNotEmpty()) {
                    dao.insertEvents(parsedEvents)
                    eventsImported = parsedEvents.size
                }
            } else {
                val existingEvents = dao.getAllEvents()
                val existingKeys = existingEvents.map { eventDedupKey(it) }.toMutableSet()
                val toInsert = mutableListOf<EventEntity>()
                for (candidate in parsedEvents) {
                    val key = eventDedupKey(candidate)
                    if (existingKeys.add(key)) {
                        toInsert.add(candidate)
                    } else {
                        eventsSkipped++
                    }
                }
                if (toInsert.isNotEmpty()) {
                    dao.insertEvents(toInsert)
                    eventsImported = toInsert.size
                }
            }
        }

        // 4. Reschedule active reminders and refresh widgets
        NotificationScheduler.rescheduleAllActive(context)
        try {
            CounterWidgetProvider.updateAllWidgets(context)
        } catch (_: Exception) {}

        BackupImportSummary(
            eventsImported = eventsImported,
            eventsSkippedDuplicates = eventsSkipped,
            imagesRestored = imagesRestored,
            categoriesRestored = categoriesRestoredCount,
            settingsRestored = settingsRestored,
            credentialsRestored = credentialsRestored
        )
    }

    private fun eventDedupKey(event: EventEntity): String {
        return "${event.title.trim().lowercase()}|${event.targetTimeMillis}|${event.category.trim().lowercase()}"
    }

    private fun parseCategories(jsonArray: JSONArray): List<CategoryItem> {
        val list = mutableListOf<CategoryItem>()
        for (i in 0 until jsonArray.length()) {
            val obj = jsonArray.optJSONObject(i) ?: continue
            val name = obj.optString("name", "").trim()
            if (name.isBlank()) continue

            val remindersList = mutableListOf<Int>()
            val rawReminders = obj.optJSONArray("customReminders")
            if (rawReminders != null) {
                for (r in 0 until rawReminders.length()) {
                    val d = rawReminders.optInt(r, -1)
                    if (d > 0 && !remindersList.contains(d)) remindersList.add(d)
                }
            }

            val minuteRemindersList = mutableListOf<Int>()
            val rawMinuteReminders = obj.optJSONArray("customMinuteReminders")
            if (rawMinuteReminders != null) {
                for (r in 0 until rawMinuteReminders.length()) {
                    val m = rawMinuteReminders.optInt(r, -1)
                    if (m > 0 && !minuteRemindersList.contains(m)) minuteRemindersList.add(m)
                }
            }

            val notifyDays = obj.optInt("notifyDaysBefore", 1)
            if (remindersList.isEmpty() && minuteRemindersList.isEmpty() && notifyDays > 0) {
                remindersList.add(notifyDays)
            }
            remindersList.sort()
            minuteRemindersList.sort()

            list.add(
                CategoryItem(
                    name = name,
                    icon = obj.optString("icon", "🏷️").ifBlank { "🏷️" },
                    colorHex = obj.optString("colorHex", "#3B82F6").ifBlank { "#3B82F6" },
                    notifyDaysBefore = remindersList.firstOrNull() ?: notifyDays,
                    customReminders = remindersList,
                    customMinuteReminders = minuteRemindersList
                )
            )
        }
        return list
    }

    private fun isSafeZipEntryName(name: String): Boolean {
        if (name.isBlank()) return false
        if (name.startsWith("/") || name.startsWith("\\")) return false
        if (name.contains("..")) return false
        return true
    }

    private fun sanitizeFileName(raw: String): String {
        val leaf = raw.substringAfterLast('/').substringAfterLast('\\')
        return leaf.replace(Regex("[^A-Za-z0-9._-]"), "_").take(80)
    }

    private fun readBoundedBytes(zis: ZipInputStream, maxBytes: Int): ByteArray {
        val baos = ByteArrayOutputStream()
        val buffer = ByteArray(8192)
        var total = 0
        while (true) {
            val read = zis.read(buffer)
            if (read == -1) break
            total += read
            if (total > maxBytes) {
                throw IllegalArgumentException("Backup metadata exceeds maximum safe size.")
            }
            baos.write(buffer, 0, read)
        }
        return baos.toByteArray()
    }

    private fun copyBoundedToFile(zis: ZipInputStream, destFile: File, maxBytes: Int): Long {
        var total = 0L
        val buffer = ByteArray(8192)
        FileOutputStream(destFile).use { fos ->
            while (true) {
                val read = zis.read(buffer)
                if (read == -1) break
                total += read
                if (total > maxBytes) {
                    throw IllegalArgumentException("An image in the backup exceeds the 25 MB safety limit.")
                }
                fos.write(buffer, 0, read)
            }
        }
        return total
    }
}
