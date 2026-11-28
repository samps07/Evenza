package com.example.ui.components

import android.net.Uri
import android.widget.Toast
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.clickable
import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.CloudDownload
import androidx.compose.material.icons.outlined.CloudUpload
import androidx.compose.material.icons.outlined.Lock
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Checkbox
import androidx.compose.material3.CheckboxDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.RadioButton
import androidx.compose.material3.RadioButtonDefaults
import androidx.compose.material3.Surface
import androidx.compose.material3.Switch
import androidx.compose.material3.SwitchDefaults
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.example.util.BackupImportMode
import com.example.util.BackupManager
import com.example.util.BackupPreview
import kotlinx.coroutines.launch
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

@Composable
fun BackupRestoreSection(
    onBackupRestored: () -> Unit,
    modifier: Modifier = Modifier
) {
    val context = LocalContext.current
    val isDark = isSystemInDarkTheme()
    val coroutineScope = rememberCoroutineScope()

    val surfaceBg = if (isDark) Color(0xFF282321) else Color(0xFFF8FAFC)
    val cardBorder = if (isDark) Color(0xFF382F2C) else Color(0xFFE2E8F0)
    val textPrimary = if (isDark) Color(0xFFF5F2F0) else Color(0xFF1E293B)
    val textSecondary = Color(0xFF64748B)
    val accentColor = Color(0xFF059669)

    var includeCredentialsOnExport by remember { mutableStateOf(true) }
    var isBusy by remember { mutableStateOf(false) }
    var busyMessage by remember { mutableStateOf("") }
    var statusMessage by remember { mutableStateOf<String?>(null) }
    var statusIsError by remember { mutableStateOf(false) }

    // Pending import dialog state
    var pendingImportUri by remember { mutableStateOf<Uri?>(null) }
    var pendingPreview by remember { mutableStateOf<BackupPreview?>(null) }
    var selectedImportMode by remember { mutableStateOf(BackupImportMode.MERGE) }
    var restoreEvents by remember { mutableStateOf(true) }
    var restoreCategories by remember { mutableStateOf(true) }
    var restoreSettings by remember { mutableStateOf(true) }
    var restoreCredentials by remember { mutableStateOf(true) }

    // SAF Export Launcher (zero permissions required)
    val exportLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.CreateDocument("application/zip")
    ) { uri ->
        if (uri != null) {
            isBusy = true
            busyMessage = "Creating backup ZIP..."
            statusMessage = null
            coroutineScope.launch {
                try {
                    val summary = BackupManager.exportBackupToZip(
                        context = context,
                        destinationUri = uri,
                        includeCredentials = includeCredentialsOnExport
                    )
                    val credNote = if (summary.includedCredentials) " + API key" else ""
                    val msg = "Exported ${summary.eventCount} events, ${summary.imageCount} photos, " +
                        "${summary.categoryCount} categories & settings$credNote."
                    statusMessage = msg
                    statusIsError = false
                    Toast.makeText(context, "Backup saved successfully", Toast.LENGTH_SHORT).show()
                } catch (e: Exception) {
                    statusMessage = "Export failed: ${e.localizedMessage ?: e.message ?: "Unknown error"}"
                    statusIsError = true
                } finally {
                    isBusy = false
                    busyMessage = ""
                }
            }
        }
    }

    // SAF Import Launcher (zero permissions required)
    val importLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.OpenDocument()
    ) { uri ->
        if (uri != null) {
            isBusy = true
            busyMessage = "Inspecting backup ZIP..."
            statusMessage = null
            coroutineScope.launch {
                try {
                    val preview = BackupManager.inspectBackupZip(context, uri)
                    pendingImportUri = uri
                    pendingPreview = preview
                    selectedImportMode = BackupImportMode.MERGE
                    restoreEvents = preview.eventCount > 0
                    restoreCategories = preview.categoryCount > 0
                    restoreSettings = preview.hasSettings
                    restoreCredentials = preview.hasCredentials
                } catch (e: Exception) {
                    statusMessage = "Could not read backup: ${e.localizedMessage ?: e.message ?: "Invalid ZIP"}"
                    statusIsError = true
                } finally {
                    isBusy = false
                    busyMessage = ""
                }
            }
        }
    }

    Column(modifier = modifier.fillMaxWidth()) {
        Text(
            text = "Export everything into a portable .zip archive to transfer across devices or restore after reinstalling Evenza. Includes events, attached photos, categories, AI/OCR settings, and optionally your API key.",
            fontSize = 11.sp,
            lineHeight = 16.sp,
            color = textSecondary
        )

        Spacer(modifier = Modifier.height(12.dp))

        // Export credentials toggle card
        Surface(
            shape = RoundedCornerShape(14.dp),
            color = surfaceBg,
            border = BorderStroke(1.dp, cardBorder),
            modifier = Modifier.fillMaxWidth()
        ) {
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 12.dp, vertical = 10.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.SpaceBetween
            ) {
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    modifier = Modifier.weight(1f)
                ) {
                    Icon(
                        imageVector = Icons.Outlined.Lock,
                        contentDescription = null,
                        tint = accentColor,
                        modifier = Modifier.size(18.dp)
                    )
                    Spacer(modifier = Modifier.width(10.dp))
                    Column {
                        Text(
                            text = "Include API Key & Credentials",
                            fontSize = 12.sp,
                            fontWeight = FontWeight.SemiBold,
                            color = textPrimary
                        )
                        Text(
                            text = "Store exported ZIP safely if enabled",
                            fontSize = 10.sp,
                            color = textSecondary
                        )
                    }
                }
                Switch(
                    checked = includeCredentialsOnExport,
                    onCheckedChange = { includeCredentialsOnExport = it },
                    colors = SwitchDefaults.colors(checkedThumbColor = accentColor),
                    modifier = Modifier.testTag("backup_include_credentials_switch")
                )
            }
        }

        Spacer(modifier = Modifier.height(12.dp))

        // Export & Import Action Buttons
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.spacedBy(10.dp)
        ) {
            Button(
                onClick = {
                    exportLauncher.launch(BackupManager.defaultBackupFileName())
                },
                enabled = !isBusy,
                shape = RoundedCornerShape(14.dp),
                colors = ButtonDefaults.buttonColors(containerColor = accentColor),
                modifier = Modifier
                    .weight(1f)
                    .height(48.dp)
                    .testTag("export_backup_button")
            ) {
                Icon(
                    imageVector = Icons.Outlined.CloudUpload,
                    contentDescription = "Export backup",
                    modifier = Modifier.size(18.dp)
                )
                Spacer(modifier = Modifier.width(6.dp))
                Text("Export ZIP", fontSize = 12.sp, fontWeight = FontWeight.Bold)
            }

            OutlinedButton(
                onClick = {
                    importLauncher.launch(arrayOf("application/zip", "application/octet-stream", "*/*"))
                },
                enabled = !isBusy,
                shape = RoundedCornerShape(14.dp),
                border = BorderStroke(1.dp, accentColor.copy(alpha = 0.7f)),
                modifier = Modifier
                    .weight(1f)
                    .height(48.dp)
                    .testTag("import_backup_button")
            ) {
                Icon(
                    imageVector = Icons.Outlined.CloudDownload,
                    contentDescription = "Import backup",
                    tint = accentColor,
                    modifier = Modifier.size(18.dp)
                )
                Spacer(modifier = Modifier.width(6.dp))
                Text(
                    "Import ZIP",
                    fontSize = 12.sp,
                    fontWeight = FontWeight.Bold,
                    color = accentColor
                )
            }
        }

        if (isBusy) {
            Spacer(modifier = Modifier.height(10.dp))
            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(10.dp),
                modifier = Modifier.fillMaxWidth()
            ) {
                CircularProgressIndicator(
                    modifier = Modifier.size(18.dp),
                    strokeWidth = 2.dp,
                    color = accentColor
                )
                Text(
                    text = busyMessage,
                    fontSize = 12.sp,
                    color = textSecondary
                )
            }
        }

        if (statusMessage != null) {
            Spacer(modifier = Modifier.height(10.dp))
            Surface(
                shape = RoundedCornerShape(10.dp),
                color = if (statusIsError) (if (isDark) Color(0xFF331E19) else Color(0xFFFEF2F2))
                else (if (isDark) Color(0xFF1E2621) else Color(0xFFECFDF5)),
                border = BorderStroke(
                    1.dp,
                    if (statusIsError) (if (isDark) Color(0xFF552E25) else Color(0xFFFCA5A5))
                    else (if (isDark) Color(0xFF29382E) else Color(0xFFA7F3D0))
                ),
                modifier = Modifier
                    .fillMaxWidth()
                    .testTag("backup_status_banner")
            ) {
                Text(
                    text = statusMessage!!,
                    fontSize = 11.sp,
                    lineHeight = 15.sp,
                    fontWeight = FontWeight.Medium,
                    color = if (statusIsError) (if (isDark) Color(0xFFFCA5A5) else Color(0xFF991B1B))
                    else (if (isDark) Color(0xFF34D399) else Color(0xFF047857)),
                    modifier = Modifier.padding(10.dp)
                )
            }
        }
    }

    // Restore Confirmation Dialog
    val preview = pendingPreview
    val importUri = pendingImportUri
    if (preview != null && importUri != null) {
        val dateText = remember(preview.exportedAtMillis) {
            if (preview.exportedAtMillis > 0L) {
                SimpleDateFormat("MMM d, yyyy • h:mm a", Locale.getDefault())
                    .format(Date(preview.exportedAtMillis))
            } else {
                "Unknown date"
            }
        }

        val canConfirm = restoreEvents || restoreCategories || restoreSettings ||
            (preview.hasCredentials && restoreCredentials)

        AlertDialog(
            onDismissRequest = {
                if (!isBusy) {
                    pendingPreview = null
                    pendingImportUri = null
                }
            },
            title = {
                Text(
                    text = "Restore Evenza Backup",
                    fontWeight = FontWeight.Bold,
                    fontSize = 18.sp
                )
            },
            text = {
                Column(
                    modifier = Modifier
                        .fillMaxWidth()
                        .verticalScroll(rememberScrollState()),
                    verticalArrangement = Arrangement.spacedBy(10.dp)
                ) {
                    // Backup contents summary card
                    Surface(
                        shape = RoundedCornerShape(12.dp),
                        color = surfaceBg,
                        border = BorderStroke(1.dp, cardBorder),
                        modifier = Modifier.fillMaxWidth()
                    ) {
                        Column(
                            modifier = Modifier.padding(12.dp),
                            verticalArrangement = Arrangement.spacedBy(4.dp)
                        ) {
                            Text(
                                text = "Backup from v${preview.appVersion} • $dateText",
                                fontSize = 11.sp,
                                fontWeight = FontWeight.SemiBold,
                                color = textSecondary
                            )
                            Text(
                                text = "• ${preview.eventCount} events (${preview.imageCount} attached photos)\n" +
                                    "• ${preview.categoryCount} categories\n" +
                                    "• Settings: ${if (preview.hasSettings) "Included" else "Not included"}\n" +
                                    "• API Key: ${if (preview.hasCredentials) "Included" else "Not included"}",
                                fontSize = 12.sp,
                                lineHeight = 18.sp,
                                color = textPrimary
                            )
                        }
                    }

                    Text(
                        text = "Import Mode",
                        fontSize = 12.sp,
                        fontWeight = FontWeight.Bold,
                        color = textPrimary
                    )

                    listOf(
                        Triple(
                            BackupImportMode.MERGE,
                            "Merge with existing data",
                            "Keeps current events & categories, skips duplicates"
                        ),
                        Triple(
                            BackupImportMode.REPLACE,
                            "Replace all data",
                            "Clears existing events & categories before restoring"
                        )
                    ).forEach { (mode, title, subtitle) ->
                        val isSelected = selectedImportMode == mode
                        Surface(
                            shape = RoundedCornerShape(12.dp),
                            color = if (isSelected) accentColor.copy(alpha = 0.1f) else surfaceBg,
                            border = BorderStroke(
                                1.dp,
                                if (isSelected) accentColor else cardBorder
                            ),
                            modifier = Modifier
                                .fillMaxWidth()
                                .clickable { selectedImportMode = mode }
                        ) {
                            Row(
                                modifier = Modifier.padding(horizontal = 8.dp, vertical = 6.dp),
                                verticalAlignment = Alignment.CenterVertically
                            ) {
                                RadioButton(
                                    selected = isSelected,
                                    onClick = { selectedImportMode = mode },
                                    colors = RadioButtonDefaults.colors(selectedColor = accentColor)
                                )
                                Column(modifier = Modifier.weight(1f)) {
                                    Text(
                                        text = title,
                                        fontSize = 12.sp,
                                        fontWeight = FontWeight.Bold,
                                        color = textPrimary
                                    )
                                    Text(
                                        text = subtitle,
                                        fontSize = 10.sp,
                                        color = textSecondary
                                    )
                                }
                            }
                        }
                    }

                    Text(
                        text = "What to Restore",
                        fontSize = 12.sp,
                        fontWeight = FontWeight.Bold,
                        color = textPrimary
                    )

                    RestoreOptionCheckbox(
                        label = "Events & attached photos (${preview.eventCount})",
                        checked = restoreEvents,
                        enabled = preview.eventCount > 0,
                        accentColor = accentColor,
                        textColor = textPrimary,
                        onCheckedChange = { restoreEvents = it }
                    )
                    RestoreOptionCheckbox(
                        label = "Categories & alerts (${preview.categoryCount})",
                        checked = restoreCategories,
                        enabled = preview.categoryCount > 0,
                        accentColor = accentColor,
                        textColor = textPrimary,
                        onCheckedChange = { restoreCategories = it }
                    )
                    RestoreOptionCheckbox(
                        label = "App, AI & OCR settings",
                        checked = restoreSettings,
                        enabled = preview.hasSettings,
                        accentColor = accentColor,
                        textColor = textPrimary,
                        onCheckedChange = { restoreSettings = it }
                    )
                    if (preview.hasCredentials) {
                        RestoreOptionCheckbox(
                            label = "OpenRouter / AI API key",
                            checked = restoreCredentials,
                            enabled = true,
                            accentColor = accentColor,
                            textColor = textPrimary,
                            onCheckedChange = { restoreCredentials = it }
                        )
                    }
                }
            },
            confirmButton = {
                Button(
                    onClick = {
                        val uriToRestore = importUri
                        val modeToUse = selectedImportMode
                        val doEvents = restoreEvents
                        val doCats = restoreCategories
                        val doSettings = restoreSettings
                        val doCreds = preview.hasCredentials && restoreCredentials

                        pendingPreview = null
                        pendingImportUri = null
                        isBusy = true
                        busyMessage = "Restoring backup..."
                        statusMessage = null

                        coroutineScope.launch {
                            try {
                                val result = BackupManager.importBackupFromZip(
                                    context = context,
                                    sourceUri = uriToRestore,
                                    mode = modeToUse,
                                    restoreSettings = doSettings,
                                    restoreCredentials = doCreds,
                                    restoreCategories = doCats,
                                    restoreEvents = doEvents
                                )
                                onBackupRestored()

                                val parts = mutableListOf<String>()
                                if (doEvents) {
                                    val skipSuffix = if (result.eventsSkippedDuplicates > 0) {
                                        " (${result.eventsSkippedDuplicates} duplicates skipped)"
                                    } else ""
                                    parts.add("${result.eventsImported} events$skipSuffix")
                                    if (result.imagesRestored > 0) {
                                        parts.add("${result.imagesRestored} photos")
                                    }
                                }
                                if (doCats && result.categoriesRestored > 0) {
                                    parts.add("${result.categoriesRestored} categories")
                                }
                                if (result.settingsRestored) parts.add("settings")
                                if (result.credentialsRestored) parts.add("API key")

                                statusMessage = if (parts.isEmpty()) {
                                    "Restore completed (all items were already up to date)."
                                } else {
                                    "Restored ${parts.joinToString(", ")}."
                                }
                                statusIsError = false
                                Toast.makeText(context, "Backup restored successfully", Toast.LENGTH_SHORT).show()
                            } catch (e: Exception) {
                                statusMessage = "Restore failed: ${e.localizedMessage ?: e.message ?: "Unknown error"}"
                                statusIsError = true
                            } finally {
                                isBusy = false
                                busyMessage = ""
                            }
                        }
                    },
                    enabled = canConfirm,
                    colors = ButtonDefaults.buttonColors(containerColor = accentColor),
                    modifier = Modifier.testTag("confirm_restore_backup_button")
                ) {
                    Text(
                        text = if (selectedImportMode == BackupImportMode.REPLACE) "Replace & Restore" else "Merge & Restore",
                        fontWeight = FontWeight.Bold
                    )
                }
            },
            dismissButton = {
                TextButton(
                    onClick = {
                        pendingPreview = null
                        pendingImportUri = null
                    },
                    modifier = Modifier.testTag("cancel_restore_backup_button")
                ) {
                    Text("Cancel")
                }
            }
        )
    }
}

@Composable
private fun RestoreOptionCheckbox(
    label: String,
    checked: Boolean,
    enabled: Boolean,
    accentColor: Color,
    textColor: Color,
    onCheckedChange: (Boolean) -> Unit
) {
    Row(
        verticalAlignment = Alignment.CenterVertically,
        modifier = Modifier
            .fillMaxWidth()
            .clickable(enabled = enabled) { onCheckedChange(!checked) }
    ) {
        Checkbox(
            checked = checked,
            onCheckedChange = onCheckedChange,
            enabled = enabled,
            colors = CheckboxDefaults.colors(checkedColor = accentColor)
        )
        Text(
            text = label,
            fontSize = 12.sp,
            color = if (enabled) textColor else Color(0xFF94A3B8)
        )
    }
}
