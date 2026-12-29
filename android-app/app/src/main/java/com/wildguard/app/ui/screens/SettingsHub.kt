package com.wildguard.app.ui.screens

import android.Manifest
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.net.Uri
import android.provider.Settings
import android.widget.Toast
import androidx.activity.compose.BackHandler
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.*
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.core.app.NotificationManagerCompat
import androidx.core.content.ContextCompat
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.compose.LocalLifecycleOwner
import com.wildguard.app.ai.DetectionHistoryStore
import com.wildguard.app.service.DrivingVoiceAlerts
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

private fun Context.notice(message: String) = Toast.makeText(this, message, Toast.LENGTH_LONG).show()
private fun Context.openPanel(intent: Intent) {
    try { startActivity(intent) } catch (_: Exception) { notice("Open Android Settings → Apps → WildGuard instead.") }
}

@Composable
private fun Group(title: String, content: @Composable ColumnScope.() -> Unit) {
    Text(title, style = MaterialTheme.typography.labelLarge, color = MaterialTheme.colorScheme.primary,
        modifier = Modifier.padding(start = 4.dp, top = 18.dp, bottom = 7.dp))
    Surface(shape = RoundedCornerShape(18.dp), color = MaterialTheme.colorScheme.surfaceVariant) {
        Column(Modifier.fillMaxWidth(), content = content)
    }
}

@Composable
private fun Option(title: String, detail: String = "", checked: Boolean? = null,
                   destructive: Boolean = false, action: (() -> Unit)? = null) {
    val click = if (action == null) Modifier else Modifier.clickable { action() }
    Row(Modifier.fillMaxWidth().then(click).heightIn(min = 58.dp).padding(horizontal = 18.dp, vertical = 13.dp),
        verticalAlignment = Alignment.CenterVertically) {
        Column(Modifier.weight(1f)) {
            Text(title, style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.Medium,
                color = if (destructive) MaterialTheme.colorScheme.error else MaterialTheme.colorScheme.onSurface)
            if (detail.isNotBlank()) Text(detail, style = MaterialTheme.typography.bodyMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant, modifier = Modifier.padding(top = 3.dp))
        }
        if (checked != null) Switch(checked = checked, onCheckedChange = null)
        else if (action != null) Text("›", style = MaterialTheme.typography.headlineSmall, modifier = Modifier.padding(start = 12.dp))
    }
}

@Composable
internal fun SettingsHub(dark: Boolean, setDark: (Boolean) -> Unit, modifier: Modifier = Modifier) {
    val ctx = LocalContext.current
    val owner = LocalLifecycleOwner.current
    val voicePrefs = remember(ctx) { ctx.getSharedPreferences("wildguard_voice", Context.MODE_PRIVATE) }
    var voice by remember { mutableStateOf(voicePrefs.getBoolean("enabled", true)) }
    var page by rememberSaveable { mutableStateOf("Settings") }
    var confirm by remember { mutableStateOf("") }
    var refresh by remember { mutableIntStateOf(0) }
    val export = rememberHistoryExport()
    DisposableEffect(owner, voicePrefs) {
        val observer = LifecycleEventObserver { _, event -> if (event == Lifecycle.Event.ON_RESUME) refresh++ }
        val listener = android.content.SharedPreferences.OnSharedPreferenceChangeListener { prefs, key ->
            if (key == "enabled") voice = prefs.getBoolean("enabled", true)
        }
        owner.lifecycle.addObserver(observer)
        voicePrefs.registerOnSharedPreferenceChangeListener(listener)
        onDispose {
            owner.lifecycle.removeObserver(observer)
            voicePrefs.unregisterOnSharedPreferenceChangeListener(listener)
        }
    }
    val records = remember(refresh, page) { DetectionHistoryStore.load(ctx).size }
    val root = page == "Settings"
    BackHandler(enabled = !root) { page = "Settings" }
    val appDetails = { ctx.openPanel(Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS, Uri.parse("package:" + ctx.packageName))) }
    val channel = {
        if (android.os.Build.VERSION.SDK_INT >= 26) {
            val id = "wildguard_alerts"
            val exists = ctx.getSystemService(android.app.NotificationManager::class.java)?.getNotificationChannel(id) != null
            val intent = Intent(if (exists) Settings.ACTION_CHANNEL_NOTIFICATION_SETTINGS else Settings.ACTION_APP_NOTIFICATION_SETTINGS)
                .putExtra(Settings.EXTRA_APP_PACKAGE, ctx.packageName)
            if (exists) intent.putExtra(Settings.EXTRA_CHANNEL_ID, id)
            ctx.openPanel(intent)
        } else appDetails()
    }
    val scroll = rememberScrollState()
    val detailScroll = key(page) { rememberScrollState() }
    Column(modifier.fillMaxSize().verticalScroll(if (root) scroll else detailScroll)
        .padding(horizontal = 20.dp).padding(top = 16.dp, bottom = 36.dp)) {
        if (!root) TextButton(onClick = { page = "Settings" }) { Text("‹  Settings") }
        Text(page, style = MaterialTheme.typography.headlineMedium, fontWeight = FontWeight.Bold)
        when (page) {
            "Settings" -> {
                com.wildguard.app.account.AccountSettingsRow()
                Group("Driving alerts") {
                    Option("Voice alerts", if (voice) "Spoken warnings enabled" else "Spoken warnings muted", voice) {
                        voicePrefs.edit().putBoolean("enabled", !voice).apply()
                    }
                    HorizontalDivider()
                    Option("Test voice & sound", "Media volume, test tone and speech output") { page = "Test voice" }
                    HorizontalDivider()
                    Option("Notification sound & vibration", "Manage in Android") { channel() }
                }
                Group("System performance") {
                    Option(
                        "Performance analytics",
                        "Detection speed, alert timing and CSV export"
                    ) { page = "Performance analytics" }
                }
                Group("AI configuration") {
                    Option(
                        "Detection settings",
                        "Processing mode and experimental classification controls"
                    ) { page = "Detection settings" }
                }
                Group("Appearance") {
                    Option("Dark mode", checked = dark) { setDark(!dark) }
                }
                Group("Privacy & data") {
                    Option("App permissions", "Camera, location and notifications") { page = "App permissions" }
                    HorizontalDivider()
                    Option("Detection history", "Export CSV or clear $records records") { page = "Detection history" }
                    HorizontalDivider()
                    Option("Privacy policy") { page = "Privacy policy" }
                }
                Group("Support") {
                    Option("Help & troubleshooting") { page = "Help & troubleshooting" }
                    HorizontalDivider()
                    Option("Terms of use") { page = "Terms of use" }
                    HorizontalDivider()
                    Option("About WildGuard") { page = "About WildGuard" }
                }
            }
            "Performance analytics" -> {
                PerformanceDashboard()
            }
            "Detection settings" -> {
                InferenceSettings()
            }
            "Test voice" -> {
                var result by remember { mutableStateOf("Offline clips ready. No speech engine needed.") }
                val controller = remember(ctx) { DrivingVoiceAlerts(ctx) }
                DisposableEffect(controller) {
                    controller.onDiagnostic = { result = it }
                    onDispose { controller.onDiagnostic = null; controller.close() }
                }
                SoundCheck()
                Group("Speech check") {
                    Option("Android Text-to-Speech", result)
                    Option("Play sample", if (voice) "Test only. Possible deer detected." else "Enable Voice alerts in Settings first.") {
                        if (voice) controller.testSpeech() else ctx.notice("Voice alerts are muted.")
                    }
                    Option("Sound settings", "Check media volume and Bluetooth output") {
                        ctx.openPanel(Intent(Settings.ACTION_SOUND_SETTINGS))
                    }
                }
                Text("Test while stationary. A successful playback request does not confirm you heard it.",
                    style = MaterialTheme.typography.bodySmall, modifier = Modifier.padding(top = 12.dp))
            }
            "App permissions" -> key(refresh) {
                fun granted(p: String) = ContextCompat.checkSelfPermission(ctx, p) == PackageManager.PERMISSION_GRANTED
                Group("Android access") {
                    Option("Camera", if (granted(Manifest.permission.CAMERA)) "Allowed" else "Not allowed") { appDetails() }
                    Option("Location", when {
                        granted(Manifest.permission.ACCESS_FINE_LOCATION) -> "Precise access allowed"
                        granted(Manifest.permission.ACCESS_COARSE_LOCATION) -> "Approximate access allowed"
                        else -> "Not allowed"
                    }) { appDetails() }
                    Option("Notifications", if (NotificationManagerCompat.from(ctx).areNotificationsEnabled())
                        "Allowed at app level" else "Blocked at app level") { channel() }
                }
                Group("Location logging") {
                    Option("Your choice each trip", "Choose whether to save encounter locations when you start Driving Mode. Permission alone does not enable logging.")
                }
            }
            "Detection history" -> Group("On this device") {
                Option("Saved records", "$records of the latest 100 detections")
                Option("Export CSV", "Time, label, confidence and visual score. No coordinates.") {
                    if (records == 0) ctx.notice("No records to export.")
                    else export.launch("WildGuard-history.csv")
                }
                Option("Clear history", "Includes saved encounter locations", destructive = true) {
                    if (records == 0) ctx.notice("History is already empty.") else confirm = "clear"
                }
            }
            "Privacy policy" -> {
                Group("Optional account") {
                    Option("Account information", "If you sign up, Supabase handles your email, password authentication and display name. An encrypted session token is saved on this device. Guest use needs no account.")
                    Option("Shared device", "Detection history and optional locations are stored separately from your account. Anyone using this installation can see them, even after sign-out. Clear history before sharing a device.")
                }
                Group("Camera & media") {
                    Option("On-device detection", "WildGuard processes camera frames and selected media on this device. Driving Mode can use the rear camera while another app is visible. Stop Driving Mode to end monitoring.")
                    Option("History", "The app stores up to 100 recent records, which can include labels, scores, times and optional phone locations. The history records do not contain photos or video.")
                }
                Group("Location & sharing") {
                    Option("Optional location", "During opted-in monitoring the app checks location updates and saves available fixes with encounters, not a route. A fix describes the phone, not the animal.")
                    Option("External apps", "Open in maps shares the selected coordinates with a maps app. Export saves a separate file at the destination you choose. Clearing history does not delete those copies.")
                    Option(
                    "Encounter snapshots",
                    "Optional Driving Mode photos are stored privately on this device. Photos may include people or vehicles. Turning off snapshots prevents future capture but does not delete existing records."
                )
                Option(
                    "Detection feedback",
                    "Reported detections and suggested corrections are stored locally with their history records. Feedback does not automatically retrain the AI model."
                )
                Option(
                    "Performance data",
                    "The latest completed monitoring report is stored locally. Performance CSV exports include device and processing information."
                )
                Option("Your controls", "Review access in App permissions and remove records in Detection history. Encounter history is not synced to your account.")
                }
            }
            "Terms of use" -> Group("Prototype use") {
                Option("Purpose", "WildGuard is a CAT304 research prototype for wildlife awareness. It does not drive the vehicle, calculate braking distance or guarantee collision prevention.")
                Option("Limitations", "Detections can be wrong, missed or late. Visual scores are experimental, not collision probabilities. Audio, location and background monitoring can fail.")
                Option("Responsible use", "Configure and test while stationary. Do not rely on the app for driving decisions. Use only media you are allowed to analyse and respect other people’s privacy.")
            }
            "Help & troubleshooting" -> Group("Common questions") {
                Option("No spoken alerts?", "Turn on Voice alerts, play the test tone and bundled voice clip, then check media volume and Bluetooth output. No installed speech engine is needed.")
                Option("No notification sound?", "Check the Wildlife Alerts channel in Android. Notification sound and speech are separate.")
                Option("No saved location?", "Choose Start with location, allow location and enable device location. A recent fix may not be available, especially indoors.")
                Option("Why is the label wrong?", "The model can confuse unfamiliar subjects. Confidence is not proof of identification. Keep a note of the test input and mode for the team.")
                Option("Report a problem", "Share a report with the project team. No location or history is attached.") {
                    ctx.openPanel(Intent.createChooser(Intent(Intent.ACTION_SEND).apply {
                        type = "text/plain"
                        putExtra(Intent.EXTRA_TEXT, "WildGuard issue | Android " + android.os.Build.VERSION.RELEASE +
                            "\nMode:\nSteps:\nExpected:\nActual:")
                    }, "Share issue report"))
                }
            }
            "About WildGuard" -> {
                val version = remember { ctx.packageManager.getPackageInfo(ctx.packageName, 0).versionName ?: "Unknown" }
                Group("WildGuard") {
                    Option("App version", version)
                    Option("Project", "Universiti Sains Malaysia · CAT304 · Group 39")
                    Option("Detection model", com.wildguard.app.ai.WildGuardDetector.MODEL_NAME.removeSuffix(".onnx") + " · YOLO11n")
                    Option("Inference", "ONNX Runtime · On-device · Experimental")
                    Option("Voice playback", "Android Text-to-Speech. Offline playback depends on installed voice data.")
                    Option("Supported classes", "Cow, monkey, tapir, dog, person and deer")
                }
            }
        }
    }
    if (confirm == "clear") AlertDialog(onDismissRequest = { confirm = "" },
        title = { Text("Clear detection history?") },
        text = { Text("This removes all saved detections and their locations from this device. It cannot be undone. Exported files are not affected.") },
        confirmButton = { TextButton(onClick = {
            DetectionHistoryStore.clear(ctx)
            refresh++
            confirm = ""
            ctx.notice("History cleared.")
        }) { Text("Clear history", color = MaterialTheme.colorScheme.error) } },
        dismissButton = { TextButton(onClick = { confirm = "" }) { Text("Cancel") } })
}

@Composable
private fun rememberHistoryExport(): androidx.activity.result.ActivityResultLauncher<String> {
    val ctx = LocalContext.current
    val scope = rememberCoroutineScope()
    val export = rememberLauncherForActivityResult(ActivityResultContracts.CreateDocument("text/csv")) { uri ->
        if (uri != null) scope.launch {
            val ok = withContext(Dispatchers.IO) {
                runCatching {
                    val entries = DetectionHistoryStore.load(ctx)
                    val stream = ctx.contentResolver.openOutputStream(uri, "wt") ?: error("No stream")
                    stream.bufferedWriter(Charsets.UTF_8).use { writer ->
                        writer.write("timestamp_utc,label,confidence_fraction,visual_level,visual_score\r\n")
                        val format = java.text.SimpleDateFormat("yyyy-MM-dd'T'HH:mm:ss'Z'", java.util.Locale.US)
                        format.timeZone = java.util.TimeZone.getTimeZone("UTC")
                        for (item in entries) {
                            val fields = listOf(format.format(java.util.Date(item.timestamp)), item.label,
                                item.confidence.toString(), item.hazardLevel.orEmpty(), item.hazardScore?.toString().orEmpty())
                            writer.write(fields.joinToString(",") { "\"" + it.replace("\"", "\"\"") + "\"" } + "\r\n")
                        }
                    }
                }.isSuccess
            }
            ctx.notice(if (ok) "History exported without coordinates." else "Export failed. Try a different folder.")
        }
    }
    return export
}

@Composable
private fun SoundCheck() {
    val ctx = LocalContext.current
    val prefs = remember(ctx) { ctx.getSharedPreferences("wildguard_voice", Context.MODE_PRIVATE) }
    val manager = remember(ctx) { ctx.getSystemService(android.media.AudioManager::class.java) }
    var media by remember { mutableStateOf(prefs.getBoolean("media_route", true)) }
    var volume by remember { mutableStateOf("Checking…") }
    var status by remember { mutableStateOf("Play a tone first, then compare it with speech.") }
    val tone = remember { runCatching { android.media.ToneGenerator(android.media.AudioManager.STREAM_MUSIC, 55) }.getOrNull() }
    DisposableEffect(tone) { onDispose { tone?.release() } }
    LaunchedEffect(manager) {
        val stream = android.media.AudioManager.STREAM_MUSIC
        while (true) {
            volume = if (manager == null) "Unavailable" else {
                val n = manager.getStreamVolume(stream)
                val max = manager.getStreamMaxVolume(stream)
                if (n == 0 || manager.isStreamMute(stream)) "Muted · Check device volume" else "$n / $max"
            }
            kotlinx.coroutines.delay(800L)
        }
    }
    Group("Audio output") {
        Option("Media volume", volume)
        Option("Test tone", status) {
            val started = runCatching {
                tone?.startTone(android.media.ToneGenerator.TONE_PROP_BEEP2, 500) == true
            }.getOrDefault(false)
            status = if (started) "Tone requested. If silent, check device and laptop audio." else "Tone failed to start."
        }
        HorizontalDivider()
        Option("Use media for speech", if (media) "Media audio · also used in Driving Mode" else "Navigation audio · also used in Driving Mode", media) {
            media = !media
            prefs.edit().putBoolean("media_route", media).apply()
        }
    }
}

@Composable
internal fun EncounterLog(modifier: Modifier = Modifier) {
    val ctx = LocalContext.current
    val export = rememberHistoryExport()
    var rows by remember { mutableStateOf(DetectionHistoryStore.load(ctx)) }
    var query by rememberSaveable { mutableStateOf("") }
    var filter by rememberSaveable { mutableStateOf("All") }
    var deleteId by remember { mutableStateOf<Long?>(null) }
    var clear by remember { mutableStateOf(false) }
    val prefs = remember(ctx) { ctx.getSharedPreferences("wildguard_history", Context.MODE_PRIVATE) }
    DisposableEffect(ctx) {
        val listener = android.content.SharedPreferences.OnSharedPreferenceChangeListener { _, _ ->
            rows = DetectionHistoryStore.load(ctx)
        }
        prefs.registerOnSharedPreferenceChangeListener(listener)
        onDispose { prefs.unregisterOnSharedPreferenceChangeListener(listener) }
    }
    val animals = setOf(
        "cow", "dog", "monkey", "deer", "tapir",
        "elephant", "monitor lizard", "monitor_lizard",
        "cat", "unidentified animal"
    )
    fun category(label: String) = when (label.trim().lowercase()) {
        in animals -> "Animals"
        "person", "human" -> "People"
        else -> "Other"
    }
    val results = rows.filter { entry ->
        val matchesFilter = when (filter) {
            "All" -> true
            "Reported" -> entry.feedbackReason != null
            "With photo" -> entry.snapshotFile != null
            else -> category(entry.label) == filter
        }

        val search = query.trim()
        matchesFilter && (
            entry.label.replace("_", " ").contains(search, true) ||
            entry.correctedLabel?.contains(search, true) == true ||
            entry.feedbackReason?.contains(search, true) == true
        )
    }
    val date = remember { java.text.SimpleDateFormat("d MMM yyyy · h:mm a", java.util.Locale.getDefault()) }
    androidx.compose.foundation.lazy.LazyColumn(
        modifier = modifier.fillMaxSize(),
        contentPadding = PaddingValues(horizontal = 18.dp, vertical = 16.dp),
        verticalArrangement = Arrangement.spacedBy(10.dp)
    ) {
        item {
            Text("History", style = MaterialTheme.typography.headlineMedium, fontWeight = FontWeight.Bold)
            Text("${rows.size} records · ${rows.count { category(it.label) == "Animals" }} animal-labelled records",
                style = MaterialTheme.typography.bodyMedium)
            Spacer(Modifier.height(12.dp))

            EncounterEvidencePanel(
                photoCount = rows.count { it.snapshotFile != null },
                reportedCount = rows.count { it.feedbackReason != null }
            )

            Spacer(Modifier.height(12.dp))

            val namedAnimals = setOf(
                "cow", "monkey", "tapir", "dog", "deer",
                "elephant", "monitor lizard", "monitor_lizard", "cat"
            )
            val animalCounts = rows.filter { it.label.trim().lowercase() in namedAnimals }
                .groupingBy { it.label.trim().lowercase().replace("_", " ") }.eachCount().entries
                .sortedWith(compareByDescending<Map.Entry<String, Int>> { it.value }.thenBy { it.key })
            if (animalCounts.isNotEmpty()) {
                Surface(shape = RoundedCornerShape(16.dp), color = MaterialTheme.colorScheme.surfaceVariant) {
                    Column(Modifier.fillMaxWidth().padding(14.dp), verticalArrangement = Arrangement.spacedBy(7.dp)) {
                        Text("Recorded animal labels", style = MaterialTheme.typography.titleMedium)
                        for ((label, n) in animalCounts) {
                            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
                                Text(label.replaceFirstChar { it.uppercaseChar() })
                                Text(n.toString(), fontWeight = FontWeight.SemiBold)
                            }
                            LinearProgressIndicator(progress = { n.toFloat() / animalCounts.sumOf { it.value } },
                                modifier = Modifier.fillMaxWidth())
                        }
                        Text("Counts from saved model labels, not verified sightings or unique animals.",
                            style = MaterialTheme.typography.bodySmall)
                    }
                }
            }
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
                TextButton(enabled = rows.isNotEmpty(), onClick = { export.launch("WildGuard-history.csv") }) { Text("Export all CSV") }
                TextButton(enabled = rows.isNotEmpty(), onClick = { clear = true }) {
                    Text("Clear all", color = MaterialTheme.colorScheme.error)
                }
            }
            OutlinedTextField(value = query, onValueChange = { query = it }, singleLine = true,
                label = { Text("Search detections") }, modifier = Modifier.fillMaxWidth())
            Row(Modifier.horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                for (name in listOf("All", "Animals", "People", "Other", "Reported", "With photo")) {
                    FilterChip(selected = filter == name, onClick = { filter = name }, label = { Text(name) })
                }
            }
        }
        if (results.isEmpty()) item { Text(if (rows.isEmpty()) "No detections saved yet." else "No matching records.") }
        items(results.size, key = { index -> results[index].id }) { i ->
            val entry = results[i]
            Surface(shape = RoundedCornerShape(16.dp), color = MaterialTheme.colorScheme.surfaceVariant) {
                Column(Modifier.fillMaxWidth().padding(16.dp), verticalArrangement = Arrangement.spacedBy(5.dp)) {
                    Text(entry.label, style = MaterialTheme.typography.titleLarge)
                    Text(date.format(java.util.Date(entry.timestamp)), style = MaterialTheme.typography.bodySmall)
                    Text("Model confidence: ${(entry.confidence * 100).toInt()}%")
                    if (entry.hazardLevel != null && entry.hazardScore != null)
                        Text("Visual attention: ${entry.hazardLevel} · ${entry.hazardScore}/100")
                    EncounterLocationDetails(entry)

                    EncounterEvidence(
                        entry = entry,
                        onChanged = {
                            rows = DetectionHistoryStore.load(ctx)
                        }
                    )
                    TextButton(onClick = { deleteId = entry.id }) {
                        Text("Delete record", color = MaterialTheme.colorScheme.error)
                    }
                }
            }
        }
    }
    if (clear || deleteId != null) AlertDialog(
        onDismissRequest = { clear = false; deleteId = null },
        title = { Text(if (clear) "Clear all history?" else "Delete this record?") },
        text = { Text(if (clear) "All records, including hidden records, saved photos, feedback and locations will be removed. Exported files remain." else "This record, its saved photo, feedback and location will be removed. This cannot be undone.") },
        confirmButton = { TextButton(onClick = {
            if (clear) DetectionHistoryStore.clear(ctx)
            else deleteId?.let { if (!DetectionHistoryStore.removeOne(ctx, it)) ctx.notice("Record changed or ID is not unique. Nothing deleted.") }
            rows = DetectionHistoryStore.load(ctx)
            clear = false
            deleteId = null
        }) { Text(if (clear) "Clear all" else "Delete", color = MaterialTheme.colorScheme.error) } },
        dismissButton = { TextButton(onClick = { clear = false; deleteId = null }) { Text("Cancel") } }
    )
}
