package com.example.ui

import android.app.DatePickerDialog
import android.app.TimePickerDialog
import android.content.Context
import android.content.Intent
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.widget.Toast
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.AccessTime
import androidx.compose.material.icons.filled.AutoAwesome
import androidx.compose.material.icons.filled.CalendarToday
import androidx.compose.material.icons.filled.CheckCircle
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.ExpandLess
import androidx.compose.material.icons.filled.ExpandMore
import androidx.compose.material.icons.filled.Link
import androidx.compose.material.icons.filled.Refresh
import androidx.compose.material.icons.filled.Schedule
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.FilterChip
import androidx.compose.material3.FilterChipDefaults
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.OutlinedTextFieldDefaults
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.lifecycleScope
import coil.compose.AsyncImage
import com.example.ai.AiExpiryResult
import com.example.ai.OcrConfig
import com.example.ai.OcrHelper
import com.example.ai.OcrMode
import com.example.ai.OpenRouterExpiryService
import com.example.data.AppDatabase
import com.example.data.CategoryManager
import com.example.data.EventEntity
import com.example.notifications.NotificationScheduler
import com.example.ui.components.ImageViewerDialog
import com.example.ui.theme.EvenzaTheme
import com.example.util.ImageStorageHelper
import com.example.widget.CounterWidgetProvider
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.File
import java.text.SimpleDateFormat
import java.util.Calendar
import java.util.Date
import java.util.Locale
import java.util.regex.Pattern

sealed class ShareAiProcessState {
    object Idle : ShareAiProcessState()
    data class ReadingOcr(val ocrModeTitle: String) : ShareAiProcessState()
    data class CallingAi(val ocrText: String, val model: String) : ShareAiProcessState()
    data class OcrExtracted(val ocrText: String, val notice: String = "") : ShareAiProcessState()
    data class Success(val result: AiExpiryResult, val ocrText: String) : ShareAiProcessState()
    data class Error(val message: String, val ocrText: String = "") : ShareAiProcessState()
}

class ShareDialogActivity : ComponentActivity() {

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)

        var initialTitle = ""
        var initialDescription = ""
        var initialLinkUrl = ""
        var initialImagePath = ""

        // Extract shared content (ACTION_SEND or ACTION_SEND_MULTIPLE)
        if (intent?.action == Intent.ACTION_SEND || intent?.action == Intent.ACTION_SEND_MULTIPLE) {
            val type = intent.type

            // Shared plain text or URL
            val sharedText = intent.getStringExtra(Intent.EXTRA_TEXT)
            val sharedSubject = intent.getStringExtra(Intent.EXTRA_SUBJECT)

            if (!sharedText.isNullOrBlank()) {
                val urlPattern = Pattern.compile("https?://\\S+")
                val matcher = urlPattern.matcher(sharedText)
                if (matcher.find()) {
                    initialLinkUrl = matcher.group()
                    val textWithoutUrl = sharedText.replace(initialLinkUrl, "").trim()
                    initialTitle = when {
                        !sharedSubject.isNullOrBlank() -> sharedSubject
                        textWithoutUrl.isNotBlank() -> textWithoutUrl.take(60)
                        else -> {
                            val host = Uri.parse(initialLinkUrl).host?.removePrefix("www.") ?: "Shared Link"
                            "Link from $host"
                        }
                    }
                    if (textWithoutUrl.length > 60) {
                        initialDescription = textWithoutUrl
                    }
                } else {
                    if (!sharedSubject.isNullOrBlank()) {
                        initialTitle = sharedSubject
                        initialDescription = sharedText
                    } else if (sharedText.length > 50) {
                        initialTitle = sharedText.take(50).trim()
                        initialDescription = sharedText
                    } else {
                        initialTitle = sharedText.trim()
                    }
                }
            }

            // Shared image stream (check EXTRA_STREAM, EXTRA_STREAM list, and ClipData fallback)
            val imageUri: Uri? = extractSharedImageUri(intent)
            if (imageUri != null) {
                val resolvedMime = try {
                    contentResolver.getType(imageUri)
                } catch (_: Exception) {
                    null
                }
                val isImage = type?.startsWith("image/") == true ||
                    type == "*/*" ||
                    resolvedMime?.startsWith("image/") == true ||
                    imageUri.toString().lowercase(Locale.US).let { u ->
                        u.endsWith(".jpg") || u.endsWith(".jpeg") || u.endsWith(".png") || u.endsWith(".webp")
                    }

                if (isImage) {
                    val savedPath = ImageStorageHelper.saveUriToInternalStorage(this, imageUri)
                    if (savedPath != null) {
                        initialImagePath = savedPath
                        if (initialTitle.isBlank()) {
                            initialTitle = "Shared Label Photo"
                        }
                    }
                }
            }
        }

        val prefs = getSharedPreferences("counter_app_prefs", Context.MODE_PRIVATE)
        val uiScale = prefs.getFloat("ui_scale", 1.0f)

        setContent {
            val currentDensity = LocalDensity.current
            val scaledDensity = Density(
                density = currentDensity.density * uiScale,
                fontScale = currentDensity.fontScale * uiScale
            )

            CompositionLocalProvider(LocalDensity provides scaledDensity) {
                EvenzaTheme {
                    ShareDialogScreen(
                        initialTitle = initialTitle,
                        initialDescription = initialDescription,
                        initialLinkUrl = initialLinkUrl,
                        initialImagePath = initialImagePath,
                        onDismiss = { finish() },
                        onSave = { newEvent ->
                            lifecycleScope.launch(Dispatchers.IO) {
                                val id = AppDatabase.getDatabase(this@ShareDialogActivity).eventDao().insertEvent(newEvent)
                                val inserted = newEvent.copy(id = id)
                                NotificationScheduler.scheduleReminders(this@ShareDialogActivity, inserted)
                                withContext(Dispatchers.Main) {
                                    CounterWidgetProvider.updateAllWidgets(this@ShareDialogActivity)
                                    Toast.makeText(this@ShareDialogActivity, "Saved to Evenza!", Toast.LENGTH_SHORT).show()
                                    finish()
                                }
                            }
                        }
                    )
                }
            }
        }
    }

    private fun extractSharedImageUri(intent: Intent): Uri? {
        val singleUri: Uri? = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            intent.getParcelableExtra(Intent.EXTRA_STREAM, Uri::class.java)
        } else {
            @Suppress("DEPRECATION")
            intent.getParcelableExtra(Intent.EXTRA_STREAM) as? Uri
        }
        if (singleUri != null) return singleUri

        if (intent.action == Intent.ACTION_SEND_MULTIPLE) {
            val uris = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
                intent.getParcelableArrayListExtra(Intent.EXTRA_STREAM, Uri::class.java)
            } else {
                @Suppress("DEPRECATION")
                intent.getParcelableArrayListExtra<Uri>(Intent.EXTRA_STREAM)
            }
            if (!uris.isNullOrEmpty()) return uris.first()
        }

        val clipData = intent.clipData
        if (clipData != null && clipData.itemCount > 0) {
            for (i in 0 until clipData.itemCount) {
                val uri = clipData.getItemAt(i).uri
                if (uri != null) return uri
            }
        }

        return null
    }
}

private fun loadUserOcrConfig(context: Context): OcrConfig {
    val prefs = context.getSharedPreferences("counter_app_prefs", Context.MODE_PRIVATE)
    val mode = try {
        OcrMode.valueOf(prefs.getString("ocr_mode", OcrMode.DEEP_SCAN.name) ?: OcrMode.DEEP_SCAN.name)
    } catch (_: Exception) {
        OcrMode.DEEP_SCAN
    }
    return OcrConfig(
        mode = mode,
        maxResolution = prefs.getInt("ocr_max_res", 1800),
        contrastBoost = prefs.getBoolean("ocr_contrast_boost", true),
        sharpening = prefs.getBoolean("ocr_sharpening", true),
        checkRotations = prefs.getBoolean("ocr_rotations", false)
    )
}

private fun loadEffectiveModel(context: Context): String {
    val prefs = context.getSharedPreferences("counter_app_prefs", Context.MODE_PRIVATE)
    return prefs.getString("openrouter_model", OpenRouterExpiryService.DEFAULT_MODEL)
        ?.trim()
        ?.takeIf { it.isNotBlank() && it != "~openai/gpt-sol-latest" }
        ?: OpenRouterExpiryService.DEFAULT_MODEL
}

@Composable
fun ShareDialogScreen(
    initialTitle: String,
    initialDescription: String,
    initialLinkUrl: String,
    initialImagePath: String,
    onDismiss: () -> Unit,
    onSave: (EventEntity) -> Unit
) {
    val context = LocalContext.current
    val isDark = isSystemInDarkTheme()
    val now = remember { System.currentTimeMillis() }
    val coroutineScope = rememberCoroutineScope()

    var title by remember { mutableStateOf(initialTitle) }
    var description by remember { mutableStateOf(initialDescription) }
    var extractedOcrText by remember { mutableStateOf("") }
    var showExtractedOcrBox by remember { mutableStateOf(false) }
    var linkUrl by remember { mutableStateOf(initialLinkUrl) }
    var imagePath by remember { mutableStateOf(initialImagePath) }
    var category by remember { mutableStateOf("General") }
    var selectedColor by remember {
        mutableStateOf(CategoryManager.getCategoryByName(context, "General").colorHex)
    }
    var targetTimeMillis by remember { mutableLongStateOf(now + (7L * 24 * 3600 * 1000)) } // default +7 days
    var selectedPresetLabel by remember { mutableStateOf<String?>("1 Week") }
    var isImageEnlarged by remember { mutableStateOf(false) }
    var customModelInput by remember { mutableStateOf(loadEffectiveModel(context)) }
    var showModelEditor by remember { mutableStateOf(false) }

    // Load user configured categories
    val categoryItems = remember { CategoryManager.getCategories(context) }
    val categories = remember(categoryItems) { categoryItems.map { it.name } }
    val colors = listOf("#38BDF8", "#10B981", "#8B5CF6", "#F97316", "#EC4899", "#EAB308", "#6366F1")

    val dateOnlyFormat = remember { SimpleDateFormat("MMM d, yyyy", Locale.getDefault()) }
    val timeOnlyFormat = remember { SimpleDateFormat("h:mm a", Locale.getDefault()) }
    val dateTimeFormat = remember { SimpleDateFormat("MMM d, yyyy 'at' h:mm a", Locale.getDefault()) }

    val cardBorder = if (isDark) Color(0xFF2E2724) else Color(0xFFE2E8F0)
    val textPrimary = if (isDark) Color(0xFFF5F2F0) else Color(0xFF1E293B)
    val textSecondary = Color(0xFF64748B)

    // AI Processing state matching in-app 2-step OCR -> AI flow
    var aiProcessState by remember {
        mutableStateOf<ShareAiProcessState>(
            if (initialImagePath.isNotBlank()) ShareAiProcessState.ReadingOcr(loadUserOcrConfig(context).mode.title)
            else ShareAiProcessState.Idle
        )
    }
    var aiJob by remember { mutableStateOf<Job?>(null) }

    fun syncExtractedTextIntoDescription(rawText: String, baseNotesOverride: String? = null) {
        val marker = "Extracted Text:\n"
        val basePart = when {
            baseNotesOverride != null -> baseNotesOverride.trim()
            description.contains(marker) -> description.substringBefore(marker).trim()
            else -> description.trim()
        }
        description = buildString {
            if (basePart.isNotBlank()) append(basePart)
            if (rawText.isNotBlank()) {
                if (isNotEmpty()) append("\n\n")
                append(marker)
                append(rawText.trim())
            }
        }.trim()
    }

    fun runAiOnExtractedText(ocrText: String, overrideModel: String? = null) {
        if (ocrText.isBlank()) {
            aiProcessState = ShareAiProcessState.Error("No text available to analyze.", ocrText)
            return
        }
        aiJob?.cancel()
        aiJob = coroutineScope.launch {
            try {
                val prefs = context.getSharedPreferences("counter_app_prefs", Context.MODE_PRIVATE)
                val apiKey = prefs.getString("openrouter_api_key", "")
                    ?.trim()
                    ?.ifBlank {
                        context.getSharedPreferences("counter_prefs", Context.MODE_PRIVATE)
                            .getString("openrouter_api_key", "")
                            ?.trim()
                            ?: ""
                    } ?: ""

                if (apiKey.isBlank()) {
                    syncExtractedTextIntoDescription(ocrText)
                    if (title == "Shared Label Photo" || title.isBlank()) {
                        title = ocrText.lines().firstOrNull { it.isNotBlank() }?.trim()?.take(45) ?: "Shared Item"
                    }
                    aiProcessState = ShareAiProcessState.OcrExtracted(
                        ocrText = ocrText,
                        notice = "API key not configured in Settings. Extracted OCR text was added to description."
                    )
                    return@launch
                }

                val effectiveModel = (overrideModel ?: customModelInput)
                    .trim()
                    .takeIf { it.isNotBlank() && it != "~openai/gpt-sol-latest" }
                    ?: loadEffectiveModel(context)

                val baseUrl = prefs.getString("openrouter_base_url", OpenRouterExpiryService.DEFAULT_BASE_URL)
                    ?.trim()
                    ?.ifBlank { OpenRouterExpiryService.DEFAULT_BASE_URL }
                    ?: OpenRouterExpiryService.DEFAULT_BASE_URL

                val customPrompt = prefs.getString("openrouter_system_prompt", null)
                    ?.takeIf { it.isNotBlank() }
                    ?: prefs.getString("openrouter_prompt", null)?.takeIf { it.isNotBlank() }
                    ?: OpenRouterExpiryService.DEFAULT_SYSTEM_PROMPT

                aiProcessState = ShareAiProcessState.CallingAi(ocrText = ocrText, model = effectiveModel)

                val (aiResult, _) = OpenRouterExpiryService().analyzeOcrText(
                    ocrText = ocrText,
                    apiKey = apiKey,
                    baseUrl = baseUrl,
                    model = effectiveModel,
                    customPrompt = customPrompt,
                    availableCategories = CategoryManager.getCategories(context)
                )

                // Apply AI Result cleanly
                if (aiResult.productName.isNotBlank()) {
                    title = aiResult.productName
                }
                if (aiResult.expiryEpochMillis != null) {
                    targetTimeMillis = aiResult.expiryEpochMillis
                    selectedPresetLabel = null
                }

                val aiNotesSummary = buildString {
                    if (aiResult.quantity.isNotBlank()) append("Quantity: ${aiResult.quantity}\n")
                    if (aiResult.manufacturingDate.isNotBlank()) append("MFG Date: ${aiResult.manufacturingDate}\n")
                    if (aiResult.notes.isNotBlank()) append("Notes: ${aiResult.notes}\n")
                    if (aiResult.needsVerification && aiResult.verificationReason.isNotBlank()) {
                        append("[AI Note: ${aiResult.verificationReason}]")
                    }
                }.trim()

                val existingCleanPrefix = description.substringBefore("Extracted Text:\n").trim()
                val mergedNotes = when {
                    existingCleanPrefix.isNotBlank() && aiNotesSummary.isNotBlank() && !existingCleanPrefix.contains(aiNotesSummary) ->
                        "$existingCleanPrefix\n\n$aiNotesSummary"
                    aiNotesSummary.isNotBlank() -> aiNotesSummary
                    else -> existingCleanPrefix
                }
                syncExtractedTextIntoDescription(ocrText, baseNotesOverride = mergedNotes)

                if (aiResult.category.isNotBlank() && categories.any { it.equals(aiResult.category, ignoreCase = true) }) {
                    category = categories.first { it.equals(aiResult.category, ignoreCase = true) }
                    val matchedCat = CategoryManager.getCategoryByName(context, category)
                    selectedColor = matchedCat.colorHex
                }

                aiProcessState = ShareAiProcessState.Success(result = aiResult, ocrText = ocrText)
            } catch (ce: CancellationException) {
                throw ce
            } catch (e: Exception) {
                aiProcessState = ShareAiProcessState.Error(
                    message = e.localizedMessage ?: e.message ?: "AI analysis failed",
                    ocrText = ocrText
                )
            }
        }
    }

    fun startOcrAndAiPipeline() {
        if (imagePath.isBlank()) return
        aiJob?.cancel()
        aiJob = coroutineScope.launch {
            try {
                // Step 1: On-Device OCR using user's saved OCR profile
                val ocrConfig = loadUserOcrConfig(context)
                aiProcessState = ShareAiProcessState.ReadingOcr(ocrConfig.mode.title)

                val ocrText = OcrHelper.extractTextFromPath(imagePath, ocrConfig)
                if (ocrText.isBlank()) {
                    aiProcessState = ShareAiProcessState.Error(
                        message = "No readable text was detected on the shared image. Try adjusting OCR Mode in Settings or fill in details manually.",
                        ocrText = ""
                    )
                    return@launch
                }

                extractedOcrText = ocrText
                syncExtractedTextIntoDescription(ocrText)

                // Step 2: Send extracted text to AI (just like in-app AI expiry scanner)
                runAiOnExtractedText(ocrText)
            } catch (ce: CancellationException) {
                throw ce
            } catch (e: Exception) {
                aiProcessState = ShareAiProcessState.Error(
                    message = "OCR failed: ${e.localizedMessage ?: e.message ?: "Unknown error"}",
                    ocrText = extractedOcrText
                )
            }
        }
    }

    // Auto-start 2-step OCR -> AI pipeline if shared with an image
    LaunchedEffect(initialImagePath) {
        if (initialImagePath.isNotBlank()) {
            startOcrAndAiPipeline()
        }
    }

    // Floating Scrim Box
    Box(
        modifier = Modifier
            .fillMaxSize()
            .background(Color(0x77000000))
            .clickable(
                interactionSource = remember { MutableInteractionSource() },
                indication = null,
                onClick = onDismiss
            ),
        contentAlignment = Alignment.Center
    ) {
        // Dialog Card
        Card(
            modifier = Modifier
                .fillMaxWidth(0.94f)
                .clickable(
                    interactionSource = remember { MutableInteractionSource() },
                    indication = null,
                    onClick = { /* Prevent clicks inside from closing */ }
                ),
            shape = RoundedCornerShape(24.dp),
            colors = CardDefaults.cardColors(
                containerColor = if (isDark) Color(0xFF1E1A18) else Color(0xFFFFFFFF)
            ),
            border = BorderStroke(1.dp, cardBorder)
        ) {
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(20.dp)
                    .verticalScroll(rememberScrollState())
            ) {
                // Header
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Text(
                            text = "Evenza",
                            style = MaterialTheme.typography.titleLarge.copy(
                                fontWeight = FontWeight.Bold,
                                color = Color(0xFF2563EB)
                            )
                        )
                        Text(
                            text = " • Quick Add",
                            style = MaterialTheme.typography.titleMedium.copy(
                                fontWeight = FontWeight.SemiBold,
                                color = if (isDark) Color(0xFFE2E8F0) else Color(0xFF334155)
                            )
                        )
                    }

                    IconButton(
                        onClick = onDismiss,
                        modifier = Modifier.size(32.dp)
                    ) {
                        Icon(
                            imageVector = Icons.Default.Close,
                            contentDescription = "Close",
                            tint = Color(0xFF94A3B8)
                        )
                    }
                }

                Spacer(modifier = Modifier.height(14.dp))

                // Image preview if attached (clickable to enlarge)
                if (imagePath.isNotBlank()) {
                    Box(
                        modifier = Modifier
                            .fillMaxWidth()
                            .height(130.dp)
                            .clip(RoundedCornerShape(16.dp))
                            .background(if (isDark) Color(0xFF141211) else Color(0xFFF1F5F9))
                            .clickable { isImageEnlarged = true }
                    ) {
                        AsyncImage(
                            model = File(imagePath),
                            contentDescription = "Attached image (tap to enlarge)",
                            contentScale = ContentScale.Crop,
                            modifier = Modifier.fillMaxSize()
                        )
                        Surface(
                            shape = CircleShape,
                            color = Color(0xCC000000),
                            modifier = Modifier
                                .align(Alignment.TopEnd)
                                .padding(8.dp)
                                .clickable {
                                    imagePath = ""
                                    aiJob?.cancel()
                                    aiProcessState = ShareAiProcessState.Idle
                                }
                        ) {
                            Icon(
                                imageVector = Icons.Default.Close,
                                contentDescription = "Remove photo",
                                tint = Color.White,
                                modifier = Modifier
                                    .padding(4.dp)
                                    .size(16.dp)
                            )
                        }
                    }
                    Spacer(modifier = Modifier.height(10.dp))
                }

                // 2-Step OCR -> AI Analysis Status Panel
                if (imagePath.isNotBlank() && aiProcessState !is ShareAiProcessState.Idle) {
                    Surface(
                        shape = RoundedCornerShape(16.dp),
                        color = when (aiProcessState) {
                            is ShareAiProcessState.ReadingOcr, is ShareAiProcessState.CallingAi ->
                                if (isDark) Color(0xFF1E293B) else Color(0xFFEFF6FF)
                            is ShareAiProcessState.Success ->
                                if (isDark) Color(0xFF132E20) else Color(0xFFECFDF5)
                            is ShareAiProcessState.OcrExtracted ->
                                if (isDark) Color(0xFF282321) else Color(0xFFF8FAFC)
                            is ShareAiProcessState.Error ->
                                if (isDark) Color(0xFF2C1911) else Color(0xFFFFF7ED)
                            ShareAiProcessState.Idle -> Color.Transparent
                        },
                        border = BorderStroke(
                            1.dp,
                            when (aiProcessState) {
                                is ShareAiProcessState.ReadingOcr, is ShareAiProcessState.CallingAi -> Color(0xFF3B82F6).copy(alpha = 0.5f)
                                is ShareAiProcessState.Success -> Color(0xFF10B981).copy(alpha = 0.5f)
                                is ShareAiProcessState.Error -> Color(0xFFF97316).copy(alpha = 0.6f)
                                else -> cardBorder
                            }
                        ),
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(bottom = 12.dp)
                    ) {
                        Column(modifier = Modifier.padding(12.dp)) {
                            when (val state = aiProcessState) {
                                is ShareAiProcessState.ReadingOcr -> {
                                    Row(
                                        verticalAlignment = Alignment.CenterVertically,
                                        horizontalArrangement = Arrangement.SpaceBetween,
                                        modifier = Modifier.fillMaxWidth()
                                    ) {
                                        Row(
                                            verticalAlignment = Alignment.CenterVertically,
                                            modifier = Modifier.weight(1f)
                                        ) {
                                            CircularProgressIndicator(
                                                modifier = Modifier.size(16.dp),
                                                strokeWidth = 2.dp,
                                                color = Color(0xFFEC4899)
                                            )
                                            Spacer(modifier = Modifier.width(8.dp))
                                            Text(
                                                text = "Step 1: Running ${state.ocrModeTitle} OCR...",
                                                style = MaterialTheme.typography.bodySmall.copy(fontWeight = FontWeight.Bold),
                                                color = if (isDark) Color(0xFFF9A8D4) else Color(0xFFBE185D)
                                            )
                                        }
                                        TextButton(
                                            onClick = {
                                                aiJob?.cancel()
                                                aiProcessState = ShareAiProcessState.OcrExtracted(
                                                    ocrText = extractedOcrText,
                                                    notice = "OCR cancelled."
                                                )
                                            },
                                            contentPadding = PaddingValues(horizontal = 8.dp, vertical = 0.dp)
                                        ) {
                                            Text("Cancel", fontSize = 11.sp, color = Color(0xFFEF4444), fontWeight = FontWeight.Bold)
                                        }
                                    }
                                    Spacer(modifier = Modifier.height(6.dp))
                                    LinearProgressIndicator(
                                        modifier = Modifier
                                            .fillMaxWidth()
                                            .height(4.dp)
                                            .clip(RoundedCornerShape(2.dp)),
                                        color = Color(0xFFEC4899)
                                    )
                                }

                                is ShareAiProcessState.CallingAi -> {
                                    Row(
                                        verticalAlignment = Alignment.CenterVertically,
                                        horizontalArrangement = Arrangement.SpaceBetween,
                                        modifier = Modifier.fillMaxWidth()
                                    ) {
                                        Surface(
                                            shape = RoundedCornerShape(6.dp),
                                            color = if (isDark) Color(0xFF1E2621) else Color(0xFFECFDF5)
                                        ) {
                                            Row(
                                                verticalAlignment = Alignment.CenterVertically,
                                                modifier = Modifier.padding(horizontal = 6.dp, vertical = 3.dp)
                                            ) {
                                                Icon(
                                                    imageVector = Icons.Filled.CheckCircle,
                                                    contentDescription = null,
                                                    tint = Color(0xFF059669),
                                                    modifier = Modifier.size(12.dp)
                                                )
                                                Spacer(modifier = Modifier.width(4.dp))
                                                Text(
                                                    text = "STEP 1: OCR DONE",
                                                    fontSize = 10.sp,
                                                    fontWeight = FontWeight.Bold,
                                                    color = if (isDark) Color(0xFF34D399) else Color(0xFF047857)
                                                )
                                            }
                                        }
                                        TextButton(
                                            onClick = {
                                                aiJob?.cancel()
                                                aiProcessState = ShareAiProcessState.OcrExtracted(
                                                    ocrText = state.ocrText,
                                                    notice = "AI analysis cancelled. Extracted text is preserved below."
                                                )
                                            },
                                            contentPadding = PaddingValues(horizontal = 8.dp, vertical = 0.dp)
                                        ) {
                                            Text("Cancel AI", fontSize = 11.sp, color = Color(0xFFEF4444), fontWeight = FontWeight.Bold)
                                        }
                                    }
                                    Spacer(modifier = Modifier.height(6.dp))
                                    Row(verticalAlignment = Alignment.CenterVertically) {
                                        CircularProgressIndicator(
                                            modifier = Modifier.size(14.dp),
                                            strokeWidth = 2.dp,
                                            color = Color(0xFF2563EB)
                                        )
                                        Spacer(modifier = Modifier.width(8.dp))
                                        Text(
                                            text = "Step 2: Analyzing with ${state.model.substringAfterLast("/")}...",
                                            style = MaterialTheme.typography.bodySmall.copy(fontWeight = FontWeight.SemiBold),
                                            color = if (isDark) Color(0xFF93C5FD) else Color(0xFF1D4ED8)
                                        )
                                    }
                                }

                                is ShareAiProcessState.Success -> {
                                    Row(
                                        verticalAlignment = Alignment.CenterVertically,
                                        horizontalArrangement = Arrangement.SpaceBetween,
                                        modifier = Modifier.fillMaxWidth()
                                    ) {
                                        Row(
                                            verticalAlignment = Alignment.CenterVertically,
                                            modifier = Modifier.weight(1f)
                                        ) {
                                            Icon(
                                                imageVector = Icons.Default.AutoAwesome,
                                                contentDescription = null,
                                                tint = Color(0xFF10B981),
                                                modifier = Modifier.size(16.dp)
                                            )
                                            Spacer(modifier = Modifier.width(6.dp))
                                            Text(
                                                text = "OCR + AI details applied!",
                                                style = MaterialTheme.typography.bodySmall.copy(fontWeight = FontWeight.Bold),
                                                color = if (isDark) Color(0xFF34D399) else Color(0xFF047857)
                                            )
                                        }
                                        TextButton(
                                            onClick = { showModelEditor = !showModelEditor },
                                            contentPadding = PaddingValues(horizontal = 6.dp, vertical = 0.dp)
                                        ) {
                                            Text("Re-run AI", fontSize = 11.sp, color = Color(0xFF2563EB), fontWeight = FontWeight.Bold)
                                        }
                                    }
                                }

                                is ShareAiProcessState.OcrExtracted -> {
                                    Row(
                                        verticalAlignment = Alignment.CenterVertically,
                                        horizontalArrangement = Arrangement.SpaceBetween,
                                        modifier = Modifier.fillMaxWidth()
                                    ) {
                                        Text(
                                            text = state.notice.ifBlank { "Step 1 complete: Text extracted with OCR." },
                                            style = MaterialTheme.typography.bodySmall.copy(fontSize = 11.sp, fontWeight = FontWeight.Medium),
                                            color = textPrimary,
                                            modifier = Modifier.weight(1f)
                                        )
                                    }
                                }

                                is ShareAiProcessState.Error -> {
                                    Text(
                                        text = state.message,
                                        style = MaterialTheme.typography.bodySmall.copy(fontSize = 11.sp, lineHeight = 15.sp),
                                        color = if (isDark) Color(0xFFFDBA74) else Color(0xFFC2410C)
                                    )
                                }

                                ShareAiProcessState.Idle -> {}
                            }

                            // Extracted OCR Text preview / editor (shown whenever OCR produced text)
                            if (extractedOcrText.isNotBlank()) {
                                Spacer(modifier = Modifier.height(8.dp))
                                Surface(
                                    shape = RoundedCornerShape(10.dp),
                                    color = if (isDark) Color(0xFF141211) else Color(0xFFFFFFFF),
                                    border = BorderStroke(1.dp, cardBorder),
                                    modifier = Modifier.fillMaxWidth()
                                ) {
                                    Column(modifier = Modifier.padding(8.dp)) {
                                        Row(
                                            verticalAlignment = Alignment.CenterVertically,
                                            horizontalArrangement = Arrangement.SpaceBetween,
                                            modifier = Modifier
                                                .fillMaxWidth()
                                                .clickable { showExtractedOcrBox = !showExtractedOcrBox }
                                        ) {
                                            Text(
                                                text = "📄 Extracted Text (${extractedOcrText.length} chars)",
                                                fontSize = 11.sp,
                                                fontWeight = FontWeight.Bold,
                                                color = Color(0xFF2563EB)
                                            )
                                            Icon(
                                                imageVector = if (showExtractedOcrBox) Icons.Default.ExpandLess else Icons.Default.ExpandMore,
                                                contentDescription = if (showExtractedOcrBox) "Collapse extracted text" else "Expand extracted text",
                                                tint = Color(0xFF2563EB),
                                                modifier = Modifier.size(16.dp)
                                            )
                                        }
                                        AnimatedVisibility(visible = showExtractedOcrBox || aiProcessState is ShareAiProcessState.CallingAi) {
                                            OutlinedTextField(
                                                value = extractedOcrText,
                                                onValueChange = { updated ->
                                                    extractedOcrText = updated
                                                    syncExtractedTextIntoDescription(updated)
                                                },
                                                textStyle = MaterialTheme.typography.bodySmall.copy(
                                                    fontFamily = FontFamily.Monospace,
                                                    fontSize = 11.sp,
                                                    lineHeight = 14.sp
                                                ),
                                                maxLines = 5,
                                                shape = RoundedCornerShape(8.dp),
                                                modifier = Modifier
                                                    .fillMaxWidth()
                                                    .padding(top = 6.dp)
                                            )
                                        }
                                    }
                                }
                            }

                            // Custom Model ID + Retry controls on Error, OcrExtracted, or when user taps Re-run AI
                            val showRetryControls = aiProcessState is ShareAiProcessState.Error ||
                                aiProcessState is ShareAiProcessState.OcrExtracted ||
                                showModelEditor

                            if (showRetryControls) {
                                Spacer(modifier = Modifier.height(8.dp))
                                OutlinedTextField(
                                    value = customModelInput,
                                    onValueChange = { customModelInput = it },
                                    label = { Text("OpenRouter Model ID", fontSize = 11.sp) },
                                    placeholder = { Text("baidu/ernie-5.5-flash-preview:free", fontSize = 11.sp) },
                                    singleLine = true,
                                    textStyle = MaterialTheme.typography.bodySmall.copy(
                                        fontFamily = FontFamily.Monospace,
                                        fontSize = 11.sp
                                    ),
                                    shape = RoundedCornerShape(10.dp),
                                    modifier = Modifier.fillMaxWidth()
                                )
                                Spacer(modifier = Modifier.height(6.dp))
                                Row(
                                    modifier = Modifier.fillMaxWidth(),
                                    horizontalArrangement = Arrangement.spacedBy(8.dp)
                                ) {
                                    if (extractedOcrText.isNotBlank()) {
                                        Button(
                                            onClick = {
                                                val chosenModel = customModelInput.trim()
                                                if (chosenModel.isNotBlank()) {
                                                    context.getSharedPreferences("counter_app_prefs", Context.MODE_PRIVATE)
                                                        .edit()
                                                        .putString("openrouter_model", chosenModel)
                                                        .apply()
                                                }
                                                showModelEditor = false
                                                runAiOnExtractedText(extractedOcrText, chosenModel)
                                            },
                                            shape = RoundedCornerShape(10.dp),
                                            colors = ButtonDefaults.buttonColors(containerColor = Color(0xFFEC4899)),
                                            contentPadding = PaddingValues(horizontal = 10.dp, vertical = 6.dp),
                                            modifier = Modifier.weight(1f)
                                        ) {
                                            Icon(Icons.Default.AutoAwesome, contentDescription = null, modifier = Modifier.size(14.dp))
                                            Spacer(modifier = Modifier.width(4.dp))
                                            Text("Analyze with AI", fontSize = 11.sp, fontWeight = FontWeight.Bold)
                                        }
                                    }
                                    OutlinedButton(
                                        onClick = {
                                            showModelEditor = false
                                            startOcrAndAiPipeline()
                                        },
                                        shape = RoundedCornerShape(10.dp),
                                        contentPadding = PaddingValues(horizontal = 10.dp, vertical = 6.dp),
                                        modifier = Modifier.weight(1f)
                                    ) {
                                        Icon(Icons.Default.Refresh, contentDescription = null, modifier = Modifier.size(14.dp))
                                        Spacer(modifier = Modifier.width(4.dp))
                                        Text("Re-run OCR + AI", fontSize = 11.sp)
                                    }
                                }
                            }
                        }
                    }
                }

                // Title field
                OutlinedTextField(
                    value = title,
                    onValueChange = { title = it },
                    label = { Text("Event Title") },
                    placeholder = { Text("What are you tracking?") },
                    singleLine = true,
                    shape = RoundedCornerShape(14.dp),
                    colors = OutlinedTextFieldDefaults.colors(
                        focusedBorderColor = Color(0xFF2563EB),
                        unfocusedBorderColor = if (isDark) Color(0xFF38312E) else Color(0xFFE2E8F0)
                    ),
                    modifier = Modifier.fillMaxWidth()
                )

                Spacer(modifier = Modifier.height(10.dp))

                // Description field
                OutlinedTextField(
                    value = description,
                    onValueChange = { description = it },
                    label = { Text("Description / Notes") },
                    placeholder = { Text("Add notes, batch number, or reminders") },
                    maxLines = 4,
                    shape = RoundedCornerShape(14.dp),
                    colors = OutlinedTextFieldDefaults.colors(
                        focusedBorderColor = Color(0xFF2563EB),
                        unfocusedBorderColor = if (isDark) Color(0xFF38312E) else Color(0xFFE2E8F0)
                    ),
                    modifier = Modifier.fillMaxWidth()
                )

                Spacer(modifier = Modifier.height(10.dp))

                // Link URL field
                OutlinedTextField(
                    value = linkUrl,
                    onValueChange = { linkUrl = it },
                    label = { Text("Link URL (optional)") },
                    placeholder = { Text("https://...") },
                    leadingIcon = {
                        Icon(Icons.Default.Link, contentDescription = null, tint = Color(0xFF64748B), modifier = Modifier.size(18.dp))
                    },
                    singleLine = true,
                    shape = RoundedCornerShape(14.dp),
                    colors = OutlinedTextFieldDefaults.colors(
                        focusedBorderColor = Color(0xFF2563EB),
                        unfocusedBorderColor = if (isDark) Color(0xFF38312E) else Color(0xFFE2E8F0)
                    ),
                    modifier = Modifier.fillMaxWidth()
                )

                Spacer(modifier = Modifier.height(12.dp))

                // End Date & End Time (Quick Presets + Custom Pickers)
                Text(
                    text = "End Date & Time",
                    style = MaterialTheme.typography.labelSmall.copy(fontWeight = FontWeight.Bold),
                    color = textSecondary
                )
                Spacer(modifier = Modifier.height(6.dp))

                val presets = listOf(
                    "Tomorrow" to (24L * 3600 * 1000),
                    "3 Days" to (3L * 24 * 3600 * 1000),
                    "1 Week" to (7L * 24 * 3600 * 1000),
                    "1 Month" to (30L * 24 * 3600 * 1000)
                )

                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(6.dp)
                ) {
                    presets.forEach { (label, duration) ->
                        val isPresetSelected = selectedPresetLabel == label
                        Surface(
                            shape = RoundedCornerShape(10.dp),
                            color = if (isPresetSelected) Color(0xFF2563EB) else (if (isDark) Color(0xFF282321) else Color(0xFFF1F5F9)),
                            modifier = Modifier
                                .weight(1f)
                                .clickable {
                                    targetTimeMillis = now + duration
                                    selectedPresetLabel = label
                                }
                        ) {
                            Text(
                                text = label,
                                style = MaterialTheme.typography.labelSmall.copy(fontWeight = FontWeight.SemiBold),
                                color = if (isPresetSelected) Color.White else (if (isDark) Color(0xFFCBD5E1) else Color(0xFF475569)),
                                modifier = Modifier.padding(vertical = 8.dp, horizontal = 2.dp),
                                textAlign = TextAlign.Center
                            )
                        }
                    }
                }

                Spacer(modifier = Modifier.height(8.dp))

                // Custom End Date & End Time Picker Buttons
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    OutlinedButton(
                        onClick = {
                            val cal = Calendar.getInstance().apply { timeInMillis = targetTimeMillis }
                            DatePickerDialog(
                                context,
                                { _, y, m, d ->
                                    cal.set(Calendar.YEAR, y)
                                    cal.set(Calendar.MONTH, m)
                                    cal.set(Calendar.DAY_OF_MONTH, d)
                                    targetTimeMillis = cal.timeInMillis
                                    selectedPresetLabel = null
                                },
                                cal.get(Calendar.YEAR),
                                cal.get(Calendar.MONTH),
                                cal.get(Calendar.DAY_OF_MONTH)
                            ).show()
                        },
                        shape = RoundedCornerShape(12.dp),
                        border = BorderStroke(1.dp, cardBorder),
                        contentPadding = PaddingValues(horizontal = 10.dp, vertical = 10.dp),
                        modifier = Modifier
                            .weight(1.15f)
                            .testTag("share_pick_end_date_button")
                    ) {
                        Icon(
                            imageVector = Icons.Default.CalendarToday,
                            contentDescription = "Pick custom end date",
                            tint = Color(0xFF2563EB),
                            modifier = Modifier.size(15.dp)
                        )
                        Spacer(modifier = Modifier.width(6.dp))
                        Text(
                            text = dateOnlyFormat.format(Date(targetTimeMillis)),
                            fontSize = 12.sp,
                            fontWeight = FontWeight.SemiBold,
                            maxLines = 1
                        )
                    }

                    OutlinedButton(
                        onClick = {
                            val cal = Calendar.getInstance().apply { timeInMillis = targetTimeMillis }
                            TimePickerDialog(
                                context,
                                { _, h, min ->
                                    cal.set(Calendar.HOUR_OF_DAY, h)
                                    cal.set(Calendar.MINUTE, min)
                                    cal.set(Calendar.SECOND, 0)
                                    targetTimeMillis = cal.timeInMillis
                                    selectedPresetLabel = null
                                },
                                cal.get(Calendar.HOUR_OF_DAY),
                                cal.get(Calendar.MINUTE),
                                false
                            ).show()
                        },
                        shape = RoundedCornerShape(12.dp),
                        border = BorderStroke(1.dp, cardBorder),
                        contentPadding = PaddingValues(horizontal = 10.dp, vertical = 10.dp),
                        modifier = Modifier
                            .weight(0.85f)
                            .testTag("share_pick_end_time_button")
                    ) {
                        Icon(
                            imageVector = Icons.Default.AccessTime,
                            contentDescription = "Pick custom end time",
                            tint = Color(0xFF2563EB),
                            modifier = Modifier.size(15.dp)
                        )
                        Spacer(modifier = Modifier.width(6.dp))
                        Text(
                            text = timeOnlyFormat.format(Date(targetTimeMillis)),
                            fontSize = 12.sp,
                            fontWeight = FontWeight.SemiBold,
                            maxLines = 1
                        )
                    }
                }

                Spacer(modifier = Modifier.height(6.dp))
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Icon(
                        imageVector = Icons.Default.Schedule,
                        contentDescription = null,
                        tint = textSecondary,
                        modifier = Modifier.size(14.dp)
                    )
                    Spacer(modifier = Modifier.width(4.dp))
                    Text(
                        text = "Target: ${dateTimeFormat.format(Date(targetTimeMillis))}",
                        style = MaterialTheme.typography.bodySmall.copy(fontSize = 11.sp),
                        color = textSecondary
                    )
                }

                Spacer(modifier = Modifier.height(12.dp))

                // Category selection (Using dynamic CategoryManager list)
                Text(
                    text = "Category",
                    style = MaterialTheme.typography.labelSmall.copy(fontWeight = FontWeight.Bold),
                    color = textSecondary
                )
                Spacer(modifier = Modifier.height(4.dp))
                LazyRow(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                    items(categories) { cat ->
                        val isSelected = category.equals(cat, ignoreCase = true)
                        FilterChip(
                            selected = isSelected,
                            onClick = {
                                category = cat
                                val matched = CategoryManager.getCategoryByName(context, cat)
                                selectedColor = matched.colorHex
                            },
                            label = { Text(cat, fontSize = 11.sp) },
                            shape = RoundedCornerShape(10.dp),
                            colors = FilterChipDefaults.filterChipColors(
                                selectedContainerColor = Color(0xFF2563EB),
                                selectedLabelColor = Color.White
                            )
                        )
                    }
                }

                Spacer(modifier = Modifier.height(10.dp))

                // Accent Color Picker dots
                Text(
                    text = "Accent Color",
                    style = MaterialTheme.typography.labelSmall.copy(fontWeight = FontWeight.Bold),
                    color = textSecondary
                )
                Spacer(modifier = Modifier.height(6.dp))
                Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                    colors.forEach { hex ->
                        val isSelected = selectedColor.equals(hex, ignoreCase = true)
                        Box(
                            modifier = Modifier
                                .size(28.dp)
                                .clip(CircleShape)
                                .background(Color(android.graphics.Color.parseColor(hex)))
                                .clickable { selectedColor = hex },
                            contentAlignment = Alignment.Center
                        ) {
                            if (isSelected) {
                                Box(
                                    modifier = Modifier
                                        .size(10.dp)
                                        .clip(CircleShape)
                                        .background(Color.White)
                                )
                            }
                        }
                    }
                }

                Spacer(modifier = Modifier.height(20.dp))

                // Action Buttons
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(10.dp)
                ) {
                    OutlinedButton(
                        onClick = onDismiss,
                        shape = RoundedCornerShape(14.dp),
                        modifier = Modifier.weight(1f)
                    ) {
                        Text("Cancel")
                    }

                    Button(
                        onClick = {
                            val finalTitle = title.trim().ifEmpty { "Shared Event" }
                            val catItem = CategoryManager.getCategoryByName(context, category)
                            val customRemindersJson = NotificationScheduler.serializeCustomReminders(
                                days = catItem.customReminders,
                                minutes = catItem.customMinuteReminders
                            )
                            val newEvent = EventEntity(
                                title = finalTitle,
                                description = description.trim(),
                                startTimeMillis = now,
                                targetTimeMillis = targetTimeMillis,
                                icon = catItem.icon,
                                colorHex = selectedColor,
                                category = category,
                                linkUrl = linkUrl.trim(),
                                imageUrl = imagePath,
                                notify1DayBefore = catItem.notifyDaysBefore > 0,
                                notifyAtExpiry = true,
                                customRemindersJson = customRemindersJson
                            )
                            onSave(newEvent)
                        },
                        shape = RoundedCornerShape(14.dp),
                        colors = ButtonDefaults.buttonColors(
                            containerColor = Color(0xFF2563EB)
                        ),
                        modifier = Modifier
                            .weight(1.5f)
                            .testTag("share_save_event_button")
                    ) {
                        Text("Save Event", fontWeight = FontWeight.Bold)
                    }
                }
            }
        }
    }

    if (isImageEnlarged && imagePath.isNotBlank()) {
        ImageViewerDialog(
            imageUrl = imagePath,
            onDismiss = { isImageEnlarged = false }
        )
    }
}
