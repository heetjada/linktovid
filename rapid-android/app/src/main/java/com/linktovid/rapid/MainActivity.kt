package com.linktovid.rapid

import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.content.Intent
import android.net.Uri
import android.os.Bundle
import android.provider.Settings
import android.widget.Toast
import androidx.core.content.ContextCompat
import androidx.activity.result.contract.ActivityResultContracts
import androidx.activity.compose.rememberLauncherForActivityResult
import android.os.PowerManager
import android.content.pm.PackageManager
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp

class MainActivity : ComponentActivity() {
    private val sharedUrlState = mutableStateOf("")

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        handleIncomingIntent(intent)

        val store = PrefsStore(this)
        setContent {
            var appPrefs by remember { mutableStateOf(store.load()) }
            val updatePrefs: (AppPrefs) -> Unit = { updated ->
                appPrefs = updated
                store.save(updated)
            }

            LinktovidRapidTheme(
                themeMode = appPrefs.themeMode,
                accentStyle = appPrefs.accentStyle
            ) {
                Surface(modifier = Modifier.fillMaxSize(), color = MaterialTheme.colorScheme.background) {
                    MainScreen(
                        appPrefs = appPrefs,
                        sharedUrl = sharedUrlState.value,
                        onClearSharedUrl = { sharedUrlState.value = "" },
                        onUpdatePrefs = updatePrefs,
                        store = store
                    )
                }
            }
        }
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        handleIncomingIntent(intent)
    }

    private fun handleIncomingIntent(intent: Intent?) {
        if (intent?.action == Intent.ACTION_SEND && intent.type == "text/plain") {
            val sharedText = intent.getStringExtra(Intent.EXTRA_TEXT).orEmpty()
            val url = TermuxBridge.extractFirstUrl(sharedText) ?: sharedText.trim()
            if (url.isNotBlank()) {
                sharedUrlState.value = url
            }
        }
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun MainScreen(
    appPrefs: AppPrefs,
    sharedUrl: String,
    onClearSharedUrl: () -> Unit,
    onUpdatePrefs: (AppPrefs) -> Unit,
    store: PrefsStore
) {
    val context = LocalContext.current
    var selectedTab by remember { mutableIntStateOf(0) }
    val liveStatus by StatusBus.status.collectAsState()
    val termuxInstalled = remember { TermuxBridge.isTermuxInstalled(context) }
    val termuxPermName = "com.termux.permission.RUN_COMMAND"
    var termuxPermGranted by remember {
        mutableStateOf(
            ContextCompat.checkSelfPermission(context, termuxPermName) == PackageManager.PERMISSION_GRANTED
        )
    }
    val pm = remember { context.getSystemService(Context.POWER_SERVICE) as PowerManager }
    var batteryIgnored by remember { mutableStateOf(pm.isIgnoringBatteryOptimizations(context.packageName)) }
    var showTermuxBatteryDialog by remember { mutableStateOf(false) }
    val openTermuxBatterySettings: () -> Unit = {
        runCatching {
            val i = Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS).apply {
                data = Uri.parse("package:com.termux")
                addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
            }
            context.startActivity(i)
        }.onFailure {
            val i = Intent(Settings.ACTION_IGNORE_BATTERY_OPTIMIZATION_SETTINGS).apply {
                addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
            }
            context.startActivity(i)
        }
    }

    val maybeShowTermuxBatteryDialog: () -> Unit = {
        if (TermuxBridge.isTermuxInstalled(context) && !pm.isIgnoringBatteryOptimizations("com.termux")) {
            showTermuxBatteryDialog = true
        }
    }

    var chainingPerms by remember { mutableStateOf(false) }

    val batteryLauncher = rememberLauncherForActivityResult(
        ActivityResultContracts.StartActivityForResult()
    ) {
        batteryIgnored = pm.isIgnoringBatteryOptimizations(context.packageName)
        if (chainingPerms) {
            chainingPerms = false
            maybeShowTermuxBatteryDialog()
        }
    }

    val requestBatteryExclusion: () -> Unit = {
        val primary = Intent(Settings.ACTION_REQUEST_IGNORE_BATTERY_OPTIMIZATIONS).apply {
            data = Uri.parse("package:${context.packageName}")
        }
        val fallback = Intent(Settings.ACTION_IGNORE_BATTERY_OPTIMIZATION_SETTINGS)
        val launched = runCatching { batteryLauncher.launch(primary) }.isSuccess ||
            runCatching { batteryLauncher.launch(fallback) }.isSuccess
        if (!launched) {
            batteryIgnored = pm.isIgnoringBatteryOptimizations(context.packageName)
            if (chainingPerms) {
                chainingPerms = false
                maybeShowTermuxBatteryDialog()
            }
        }
    }

    val termuxPermLauncher = rememberLauncherForActivityResult(
        ActivityResultContracts.RequestPermission()
    ) { granted ->
        termuxPermGranted = granted
        if (!granted) {
            Toast.makeText(context, "If blocked, tap Open App Permissions to allow Termux.", Toast.LENGTH_LONG).show()
        }
        if (chainingPerms) {
            batteryIgnored = pm.isIgnoringBatteryOptimizations(context.packageName)
            if (!batteryIgnored) {
                requestBatteryExclusion()
            } else {
                chainingPerms = false
                maybeShowTermuxBatteryDialog()
            }
        }
    }

    LaunchedEffect(Unit) {
        termuxPermGranted = ContextCompat.checkSelfPermission(context, termuxPermName) == PackageManager.PERMISSION_GRANTED
        batteryIgnored = pm.isIgnoringBatteryOptimizations(context.packageName)
        if (!termuxPermGranted) {
            chainingPerms = true
            termuxPermLauncher.launch(termuxPermName)
        } else if (!batteryIgnored) {
            chainingPerms = true
            requestBatteryExclusion()
        } else {
            maybeShowTermuxBatteryDialog()
        }
    }

    if (showTermuxBatteryDialog) {
        AlertDialog(
            onDismissRequest = { showTermuxBatteryDialog = false },
            title = { Text("Exclude Termux from Battery Saver") },
            text = {
                Text("Android blocks Linktovid Rapid from starting Termux in the background unless Termux is set to Unrestricted battery. Tap below → Battery → Unrestricted.")
            },
            confirmButton = {
                Button(onClick = {
                    showTermuxBatteryDialog = false
                    openTermuxBatterySettings()
                }) { Text("Open Termux Battery") }
            },
            dismissButton = {
                TextButton(onClick = { showTermuxBatteryDialog = false }) { Text("Later") }
            }
        )
    }

    Scaffold(
        topBar = {
            TopAppBar(
                title = {
                    Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        Icon(Icons.Default.Bolt, contentDescription = null, tint = MaterialTheme.colorScheme.primary)
                        Text("Linktovid Rapid", fontWeight = FontWeight.Bold)
                    }
                },
                actions = {
                    StatusDot(liveStatus.state)
                    Spacer(Modifier.width(12.dp))
                }
            )
        },
        bottomBar = {
            NavigationBar {
                NavigationBarItem(
                    selected = selectedTab == 0,
                    onClick = { selectedTab = 0 },
                    icon = { Icon(Icons.Default.Send, contentDescription = null) },
                    label = { Text("Send") }
                )
                NavigationBarItem(
                    selected = selectedTab == 1,
                    onClick = { selectedTab = 1 },
                    icon = { Icon(Icons.Default.SmartToy, contentDescription = null) },
                    label = { Text("Bots") }
                )
                NavigationBarItem(
                    selected = selectedTab == 2,
                    onClick = { selectedTab = 2 },
                    icon = { Icon(Icons.Default.MenuBook, contentDescription = null) },
                    label = { Text("Setup") }
                )
                NavigationBarItem(
                    selected = selectedTab == 3,
                    onClick = { selectedTab = 3 },
                    icon = { Icon(Icons.Default.Palette, contentDescription = null) },
                    label = { Text("Style") }
                )
            }
        }
    ) { padding ->
        Box(modifier = Modifier.padding(padding)) {
            when (selectedTab) {
                0 -> SendTab(
                    appPrefs = appPrefs,
                    sharedUrl = sharedUrl,
                    onClearSharedUrl = onClearSharedUrl,
                    liveStatus = liveStatus,
                    store = store
                )
                1 -> BotsTab(
                    appPrefs = appPrefs,
                    onUpdatePrefs = onUpdatePrefs,
                    store = store
                )
                2 -> SetupGuideTab(
                    codeUrl = appPrefs.codeUrl,
                    setupScriptUrl = appPrefs.setupScriptUrl,
                    termuxInstalled = termuxInstalled,
                    termuxPermGranted = termuxPermGranted,
                    batteryIgnored = batteryIgnored,
                    onDownloadTermux = { TermuxBridge.openUrl(context, AppDefaults.TERMUX_UNIVERSAL_APK_URL) },
                    onCopySetupCommand = {
                        copyText(context, "Linktovid Setup", TermuxBridge.onePasteSetupCommand(appPrefs.setupScriptUrl, appPrefs.codeUrl))
                        Toast.makeText(context, "1-Paste Setup Command copied!", Toast.LENGTH_SHORT).show()
                    },
                    onOpenTermux = {
                        if (!TermuxBridge.openTermuxApp(context)) {
                            Toast.makeText(context, "Install Termux first (Step 1).", Toast.LENGTH_SHORT).show()
                        }
                    },
                    onRequestTermuxPermission = {
                        termuxPermGranted = ContextCompat.checkSelfPermission(context, termuxPermName) == PackageManager.PERMISSION_GRANTED
                        if (!termuxPermGranted) termuxPermLauncher.launch(termuxPermName)
                        else Toast.makeText(context, "Termux permission already granted!", Toast.LENGTH_SHORT).show()
                    },
                    onOpenAppSettings = {
                        val i = Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS).apply {
                            data = Uri.fromParts("package", context.packageName, null)
                            addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
                        }
                        context.startActivity(i)
                    },
                    onRequestBatteryExclusion = requestBatteryExclusion,
                    onOpenTermuxBatterySettings = {
                        runCatching {
                            val i = Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS).apply {
                                data = Uri.fromParts("package", "com.termux", null)
                                addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
                            }
                            context.startActivity(i)
                        }.onFailure {
                            Toast.makeText(context, "Install Termux first (Step 1).", Toast.LENGTH_SHORT).show()
                        }
                    },
                    onInstallBundledBot = {
                        TermuxBridge.installBundledBotNow(context, appPrefs.defaultBotId)
                            .onSuccess { Toast.makeText(context, "Offline bot script sent to Termux!", Toast.LENGTH_SHORT).show() }
                            .onFailure { Toast.makeText(context, it.message, Toast.LENGTH_SHORT).show() }
                    },
                    onOpenBotInTelegram = { TermuxBridge.openUrl(context, resolveBotTelegramUrl(appPrefs.bots.firstOrNull { it.id == appPrefs.defaultBotId } ?: appPrefs.bots.first())) }
                )
                3 -> StyleAndCodeTab(
                    appPrefs = appPrefs,
                    onUpdatePrefs = onUpdatePrefs
                )
            }
        }
    }
}

@Composable
fun StatusDot(state: BotRunState) {
    val color = when (state) {
        BotRunState.RUNNING -> Color(0xFF22C55E)
        BotRunState.WATCHING -> Color(0xFFF59E0B)
        BotRunState.STOPPED -> Color(0xFFEF4444)
        BotRunState.UNKNOWN -> Color(0xFF6B7280)
    }
    Box(
        modifier = Modifier
            .size(12.dp)
            .clip(CircleShape)
            .background(color)
    )
}

@Composable
fun SendTab(
    appPrefs: AppPrefs,
    sharedUrl: String,
    onClearSharedUrl: () -> Unit,
    liveStatus: LiveStatusEvent,
    store: PrefsStore
) {
    val context = LocalContext.current
    var selectedBotId by remember(appPrefs.defaultBotId) { mutableStateOf(appPrefs.defaultBotId) }
    val activeBot = appPrefs.bots.firstOrNull { it.id == selectedBotId } ?: appPrefs.bots.first()
    var linkInput by remember { mutableStateOf("") }
    var titleInput by remember { mutableStateOf("") }

    LaunchedEffect(sharedUrl) {
        if (sharedUrl.isNotBlank()) {
            linkInput = sharedUrl
            onClearSharedUrl()
        }
    }

    Column(
        modifier = Modifier
            .fillMaxSize()
            .verticalScroll(rememberScrollState())
            .padding(16.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp)
    ) {
        ElevatedCard(modifier = Modifier.fillMaxWidth()) {
            Column(modifier = Modifier.padding(14.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.SpaceBetween,
                    modifier = Modifier.fillMaxWidth()
                ) {
                    Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        StatusDot(liveStatus.state)
                        Text(activeBot.name, fontWeight = FontWeight.Bold)
                    }
                    TextButton(onClick = {
                        TermuxBridge.checkStatus(context, activeBot).onFailure {
                            Toast.makeText(context, it.message, Toast.LENGTH_SHORT).show()
                        }
                    }) {
                        Text("Refresh")
                    }
                }
                Text(
                    "Power: ${activeBot.powerMode.label}  •  3 GB: ${activeBot.largeFileMode.label}",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
                Text(liveStatus.message, style = MaterialTheme.typography.bodySmall)

                Row(horizontalArrangement = Arrangement.spacedBy(8.dp), modifier = Modifier.fillMaxWidth()) {
                    Button(
                        onClick = {
                            TermuxBridge.startBot(context, activeBot, store.buildTermuxSyncJson(appPrefs), watchMode = false)
                                .onFailure { Toast.makeText(context, it.message, Toast.LENGTH_SHORT).show() }
                        },
                        modifier = Modifier.weight(1f)
                    ) {
                        Text("Start Bot")
                    }
                    OutlinedButton(
                        onClick = {
                            TermuxBridge.startBot(context, activeBot, store.buildTermuxSyncJson(appPrefs), watchMode = true)
                                .onFailure { Toast.makeText(context, it.message, Toast.LENGTH_SHORT).show() }
                        },
                        modifier = Modifier.weight(1f)
                    ) {
                        Text("Sleep/Wake")
                    }
                    OutlinedButton(
                        onClick = {
                            TermuxBridge.stopBot(context, activeBot)
                                .onFailure { Toast.makeText(context, it.message, Toast.LENGTH_SHORT).show() }
                        }
                    ) {
                        Text("Stop")
                    }
                }
                OutlinedButton(
                    onClick = { TermuxBridge.openUrl(context, resolveBotTelegramUrl(activeBot)) },
                    modifier = Modifier.fillMaxWidth()
                ) {
                    Icon(Icons.Default.OpenInNew, contentDescription = null, modifier = Modifier.size(18.dp))
                    Spacer(Modifier.width(6.dp))
                    Text("Open Bot in Telegram (1-Tap Start)")
                }
            }
        }

        Text("Select Bot (${appPrefs.bots.size}/${AppDefaults.MAX_BOTS})", style = MaterialTheme.typography.labelLarge)
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp), modifier = Modifier.fillMaxWidth()) {
            appPrefs.bots.forEach { bot ->
                FilterChip(
                    selected = bot.id == activeBot.id,
                    onClick = { selectedBotId = bot.id },
                    label = {
                        Text(if (bot.id == appPrefs.defaultBotId) "${bot.name.take(12)} ★" else bot.name.take(12))
                    }
                )
            }
        }

        OutlinedTextField(
            value = linkInput,
            onValueChange = { linkInput = it },
            label = { Text("Paste Video Link") },
            placeholder = { Text("https://...") },
            singleLine = false,
            maxLines = 3,
            modifier = Modifier.fillMaxWidth(),
            trailingIcon = {
                if (linkInput.isNotBlank()) {
                    IconButton(onClick = { linkInput = "" }) {
                        Icon(Icons.Default.Clear, contentDescription = "Clear")
                    }
                }
            }
        )

        OutlinedTextField(
            value = titleInput,
            onValueChange = { titleInput = it },
            label = { Text("Custom Title (Optional)") },
            singleLine = true,
            modifier = Modifier.fillMaxWidth()
        )

        Button(
            onClick = {
                val url = TermuxBridge.extractFirstUrl(linkInput) ?: linkInput.trim()
                if (url.isBlank()) {
                    Toast.makeText(context, "Paste a valid video link first.", Toast.LENGTH_SHORT).show()
                } else {
                    TermuxBridge.sendLinkToBot(
                        context,
                        activeBot,
                        store.buildTermuxSyncJson(appPrefs),
                        url,
                        titleInput
                    ).onSuccess {
                        Toast.makeText(context, "Sent to ${activeBot.name}!", Toast.LENGTH_SHORT).show()
                        linkInput = ""
                        titleInput = ""
                    }.onFailure {
                        Toast.makeText(context, it.message, Toast.LENGTH_LONG).show()
                    }
                }
            },
            modifier = Modifier.fillMaxWidth().height(52.dp)
        ) {
            Icon(Icons.Default.Bolt, contentDescription = null)
            Spacer(Modifier.width(8.dp))
            Text("Send to Telegram Bot", fontWeight = FontWeight.Bold)
        }
    }
}

@Composable
fun BotsTab(
    appPrefs: AppPrefs,
    onUpdatePrefs: (AppPrefs) -> Unit,
    store: PrefsStore
) {
    val context = LocalContext.current
    var editingBot by remember { mutableStateOf<BotConfig?>(null) }
    var showImportDialog by remember { mutableStateOf(false) }
    var importText by remember { mutableStateOf("") }
    var replaceOnImport by remember { mutableStateOf(false) }

    Column(
        modifier = Modifier
            .fillMaxSize()
            .verticalScroll(rememberScrollState())
            .padding(16.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp)
    ) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically
        ) {
            Text("Saved Bots (${appPrefs.bots.size}/${AppDefaults.MAX_BOTS})", style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.Bold)
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                OutlinedButton(onClick = {
                    val exported = store.exportBotsJson(appPrefs)
                    copyText(context, "Linktovid Bots JSON", exported)
                    Toast.makeText(context, "Exported all bots JSON to clipboard!", Toast.LENGTH_SHORT).show()
                }) {
                    Text("Export")
                }
                OutlinedButton(onClick = { showImportDialog = true }) {
                    Text("Import")
                }
            }
        }

        if (appPrefs.bots.size < AppDefaults.MAX_BOTS) {
            Button(
                onClick = {
                    val nextId = ((appPrefs.bots.mapNotNull { it.id.toIntOrNull() }.maxOrNull() ?: 0) + 1).toString()
                    editingBot = BotConfig(
                        id = nextId,
                        name = "Bot $nextId",
                        apiId = "",
                        apiHash = "",
                        botToken = ""
                    )
                },
                modifier = Modifier.fillMaxWidth()
            ) {
                Icon(Icons.Default.Add, contentDescription = null)
                Spacer(Modifier.width(6.dp))
                Text("Add New Bot (${appPrefs.bots.size}/${AppDefaults.MAX_BOTS})")
            }
        }

        appPrefs.bots.forEach { bot ->
            val isDefault = bot.id == appPrefs.defaultBotId
            ElevatedCard(modifier = Modifier.fillMaxWidth()) {
                Column(modifier = Modifier.padding(14.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Text(
                            if (isDefault) "${bot.name} ★ Default" else bot.name,
                            fontWeight = FontWeight.Bold,
                            style = MaterialTheme.typography.titleMedium
                        )
                        Row {
                            if (!isDefault) {
                                TextButton(onClick = { onUpdatePrefs(appPrefs.copy(defaultBotId = bot.id)) }) {
                                    Text("Set Default")
                                }
                            }
                            IconButton(onClick = { editingBot = bot }) {
                                Icon(Icons.Default.Edit, contentDescription = "Edit")
                            }
                            if (appPrefs.bots.size > 1) {
                                IconButton(onClick = {
                                    val remaining = appPrefs.bots.filterNot { it.id == bot.id }
                                    val nextDef = if (isDefault) remaining.first().id else appPrefs.defaultBotId
                                    onUpdatePrefs(appPrefs.copy(bots = remaining, defaultBotId = nextDef))
                                }) {
                                    Icon(Icons.Default.Delete, contentDescription = "Delete")
                                }
                            }
                        }
                    }
                    Text(
                        "Power: ${bot.powerMode.label}  •  3 GB: ${bot.largeFileMode.label}",
                        style = MaterialTheme.typography.bodySmall
                    )
                    Text(
                        "Chat ID: ${bot.targetChatId.ifBlank { "Auto-detect on /start" }}",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                    if (bot.backupChannelId.isNotBlank()) {
                        Text(
                            "Optional Backup Channel: ${bot.backupChannelId}",
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                    }
                }
            }
        }
    }

    editingBot?.let { bot ->
        BotEditorDialog(
            initial = bot,
            onDismiss = { editingBot = null },
            onSave = { saved ->
                val list = appPrefs.bots.toMutableList()
                val idx = list.indexOfFirst { it.id == saved.id }
                if (idx >= 0) list[idx] = saved else if (list.size < AppDefaults.MAX_BOTS) list.add(saved)
                onUpdatePrefs(appPrefs.copy(bots = list))
                editingBot = null
            }
        )
    }

    if (showImportDialog) {
        AlertDialog(
            onDismissRequest = { showImportDialog = false },
            title = { Text("Import Bots JSON") },
            text = {
                Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    OutlinedTextField(
                        value = importText,
                        onValueChange = { importText = it },
                        label = { Text("Paste exported JSON here") },
                        maxLines = 6,
                        modifier = Modifier.fillMaxWidth()
                    )
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Checkbox(checked = replaceOnImport, onCheckedChange = { replaceOnImport = it })
                        Text("Replace existing bots")
                    }
                }
            },
            confirmButton = {
                Button(onClick = {
                    store.importBotsJson(importText, appPrefs, replaceOnImport)
                        .onSuccess {
                            onUpdatePrefs(it)
                            showImportDialog = false
                            importText = ""
                            Toast.makeText(context, "Bots imported!", Toast.LENGTH_SHORT).show()
                        }
                        .onFailure {
                            Toast.makeText(context, "Invalid JSON: ${it.message}", Toast.LENGTH_LONG).show()
                        }
                }) {
                    Text("Import")
                }
            },
            dismissButton = {
                TextButton(onClick = { showImportDialog = false }) { Text("Cancel") }
            }
        )
    }
}

@Composable
fun BotEditorDialog(
    initial: BotConfig,
    onDismiss: () -> Unit,
    onSave: (BotConfig) -> Unit
) {
    var name by remember { mutableStateOf(initial.name) }
    var apiId by remember { mutableStateOf(initial.apiId) }
    var apiHash by remember { mutableStateOf(initial.apiHash) }
    var botToken by remember { mutableStateOf(initial.botToken) }
    var chatId by remember { mutableStateOf(initial.targetChatId) }
    var powerMode by remember { mutableStateOf(initial.powerMode) }
    var scheduleStart by remember { mutableStateOf(to24HourStr(initial.scheduleStart.ifBlank { "08:00" })) }
    var scheduleEnd by remember { mutableStateOf(to24HourStr(initial.scheduleEnd.ifBlank { "23:00" })) }
    var scheduleDays by remember {
        mutableStateOf(initial.scheduleDays.ifEmpty { listOf(AppDefaults.todayCode()) })
    }
    var largeFileMode by remember { mutableStateOf(initial.largeFileMode) }
    var showBackup by remember { mutableStateOf(initial.backupChannelId.isNotBlank()) }
    var backupId by remember { mutableStateOf(initial.backupChannelId) }
    var backupLink by remember { mutableStateOf(initial.backupChannelLink) }

    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text("Configure Bot") },
        text = {
            Column(
                modifier = Modifier.verticalScroll(rememberScrollState()),
                verticalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                OutlinedTextField(value = name, onValueChange = { name = it }, label = { Text("Bot Label") })
                OutlinedTextField(value = apiId, onValueChange = { apiId = it }, label = { Text("API ID") })
                OutlinedTextField(value = apiHash, onValueChange = { apiHash = it }, label = { Text("API Hash") })
                OutlinedTextField(value = botToken, onValueChange = { botToken = it }, label = { Text("Bot Token") })
                OutlinedTextField(
                    value = chatId,
                    onValueChange = { chatId = it },
                    label = { Text("Chat ID (Optional - Auto on /start)") }
                )

                Text("Power Mode", fontWeight = FontWeight.SemiBold)
                PowerMode.entries.forEach { pm ->
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        modifier = Modifier.fillMaxWidth().clickable { powerMode = pm }
                    ) {
                        RadioButton(selected = powerMode == pm, onClick = { powerMode = pm })
                        Column {
                            Text(pm.label, style = MaterialTheme.typography.bodyMedium)
                            Text(pm.subtitle, style = MaterialTheme.typography.bodySmall)
                        }
                    }
                }
                if (powerMode == PowerMode.SCHEDULED) {
                    Text("Alarm Schedule (24-Hour)", style = MaterialTheme.typography.labelLarge, fontWeight = FontWeight.SemiBold)
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.spacedBy(8.dp)
                    ) {
                        AlarmTime24Card(
                            label = "From",
                            value24 = scheduleStart,
                            modifier = Modifier.weight(1f),
                            onChange = { scheduleStart = it }
                        )
                        AlarmTime24Card(
                            label = "To",
                            value24 = scheduleEnd,
                            modifier = Modifier.weight(1f),
                            onChange = { scheduleEnd = it }
                        )
                    }
                    Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                        val todayOnly = scheduleDays == listOf(AppDefaults.todayCode())
                        val weekdays = listOf("MON", "TUE", "WED", "THU", "FRI")
                        val allCodes = AppDefaults.ALL_DAYS.map { it.first }
                        FilterChip(
                            selected = todayOnly,
                            onClick = { scheduleDays = listOf(AppDefaults.todayCode()) },
                            label = { Text("Today") }
                        )
                        FilterChip(
                            selected = scheduleDays.sorted() == weekdays.sorted(),
                            onClick = { scheduleDays = weekdays },
                            label = { Text("Weekdays") }
                        )
                        FilterChip(
                            selected = scheduleDays.sorted() == allCodes.sorted(),
                            onClick = { scheduleDays = allCodes },
                            label = { Text("Every day") }
                        )
                    }
                    Text("Select 1 day (single-day) or multiple days:", style = MaterialTheme.typography.labelSmall)
                    Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
                        AppDefaults.ALL_DAYS.chunked(4).forEach { rowDays ->
                            Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                                rowDays.forEach { (code, label) ->
                                    val selected = code in scheduleDays
                                    FilterChip(
                                        selected = selected,
                                        onClick = {
                                            scheduleDays = if (selected && scheduleDays.size > 1) {
                                                scheduleDays - code
                                            } else if (!selected) {
                                                scheduleDays + code
                                            } else {
                                                scheduleDays
                                            }
                                        },
                                        label = { Text(label) }
                                    )
                                }
                            }
                        }
                    }
                }

                Text("Videos 1.95 GB - 3.0 GB", fontWeight = FontWeight.SemiBold)
                LargeFileMode.entries.forEach { lf ->
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        modifier = Modifier.fillMaxWidth().clickable { largeFileMode = lf }
                    ) {
                        RadioButton(selected = largeFileMode == lf, onClick = { largeFileMode = lf })
                        Text(lf.label, style = MaterialTheme.typography.bodyMedium)
                    }
                }

                TextButton(onClick = { showBackup = !showBackup }) {
                    Text(if (showBackup) "Hide Optional Backup Channel" else "+ Optional Backup Channel")
                }
                AnimatedVisibility(visible = showBackup) {
                    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                        OutlinedTextField(
                            value = backupId,
                            onValueChange = { backupId = it },
                            label = { Text("Backup Channel ID (Optional)") }
                        )
                        OutlinedTextField(
                            value = backupLink,
                            onValueChange = { backupLink = it },
                            label = { Text("Backup Invite Link (Optional)") }
                        )
                    }
                }
            }
        },
        confirmButton = {
            Button(onClick = {
                onSave(
                    initial.copy(
                        name = name.ifBlank { "Bot ${initial.id}" },
                        apiId = apiId.trim(),
                        apiHash = apiHash.trim(),
                        botToken = botToken.trim(),
                        targetChatId = chatId.trim(),
                        backupChannelId = backupId.trim(),
                        backupChannelLink = backupLink.trim(),
                        powerMode = powerMode,
                        scheduleStart = to24HourStr(scheduleStart.trim().ifBlank { "08:00" }),
                        scheduleEnd = to24HourStr(scheduleEnd.trim().ifBlank { "23:00" }),
                        scheduleDays = scheduleDays.ifEmpty { listOf(AppDefaults.todayCode()) },
                        largeFileMode = largeFileMode
                    )
                )
            }) {
                Text("Save")
            }
        },
        dismissButton = {
            TextButton(onClick = onDismiss) { Text("Cancel") }
        }
    )
}

@Composable
fun StyleAndCodeTab(
    appPrefs: AppPrefs,
    onUpdatePrefs: (AppPrefs) -> Unit
) {
    val context = LocalContext.current
    var unlockUrlEdit by remember { mutableStateOf(false) }
    var codeUrlDraft by remember(appPrefs.codeUrl) { mutableStateOf(appPrefs.codeUrl) }
    var setupUrlDraft by remember(appPrefs.setupScriptUrl) { mutableStateOf(appPrefs.setupScriptUrl) }

    Column(
        modifier = Modifier
            .fillMaxSize()
            .verticalScroll(rememberScrollState())
            .padding(16.dp),
        verticalArrangement = Arrangement.spacedBy(14.dp)
    ) {
        Text("Theme", style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.Bold)
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp), modifier = Modifier.fillMaxWidth()) {
            ThemeMode.entries.forEach { tm ->
                FilterChip(
                    selected = appPrefs.themeMode == tm,
                    onClick = { onUpdatePrefs(appPrefs.copy(themeMode = tm)) },
                    label = { Text(tm.label) }
                )
            }
        }

        Text("Accent Color", style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.Bold)
        Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
            AccentStyle.entries.chunked(3).forEach { row ->
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    row.forEach { acc ->
                        FilterChip(
                            selected = appPrefs.accentStyle == acc,
                            onClick = { onUpdatePrefs(appPrefs.copy(accentStyle = acc)) },
                            label = { Text(acc.label) }
                        )
                    }
                }
            }
        }

        HorizontalDivider()

        Text("Rapid Code Manager", style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.Bold)
        Text(
            "Pre-configured to your official GitHub bot script. Unlock only if you want to test a custom URL.",
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant
        )
        OutlinedTextField(
            value = codeUrlDraft,
            onValueChange = { codeUrlDraft = it },
            enabled = unlockUrlEdit,
            label = { Text("GitHub Raw Bot URL") },
            singleLine = false,
            maxLines = 3,
            textStyle = LocalTextStyle.current.copy(fontFamily = FontFamily.Monospace),
            modifier = Modifier.fillMaxWidth()
        )
        OutlinedTextField(
            value = setupUrlDraft,
            onValueChange = { setupUrlDraft = it },
            enabled = unlockUrlEdit,
            label = { Text("GitHub Termux Setup Script URL") },
            singleLine = false,
            maxLines = 3,
            textStyle = LocalTextStyle.current.copy(fontFamily = FontFamily.Monospace),
            modifier = Modifier.fillMaxWidth()
        )
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            OutlinedButton(onClick = {
                TermuxBridge.runRemoteSetup(context, appPrefs.setupScriptUrl, appPrefs.codeUrl, appPrefs.defaultBotId)
                    .onSuccess { Toast.makeText(context, "Running remote setup in Termux...", Toast.LENGTH_SHORT).show() }
                    .onFailure { Toast.makeText(context, it.message, Toast.LENGTH_SHORT).show() }
            }) {
                Text("Run Termux Setup")
            }
        }
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            OutlinedButton(onClick = {
                if (unlockUrlEdit) {
                    onUpdatePrefs(
                        appPrefs.copy(
                            codeUrl = codeUrlDraft.trim().ifBlank { AppDefaults.DEFAULT_CODE_URL },
                            setupScriptUrl = setupUrlDraft.trim().ifBlank { AppDefaults.DEFAULT_SETUP_SCRIPT_URL }
                        )
                    )
                }
                unlockUrlEdit = !unlockUrlEdit
            }) {
                Text(if (unlockUrlEdit) "Lock & Save URL" else "Edit URL")
            }
            Button(onClick = {
                TermuxBridge.updateBotCode(context, appPrefs.codeUrl, appPrefs.defaultBotId)
                    .onSuccess { Toast.makeText(context, "Updating bot code in Termux...", Toast.LENGTH_SHORT).show() }
                    .onFailure { Toast.makeText(context, it.message, Toast.LENGTH_SHORT).show() }
            }) {
                Text("Update Bot Code Now")
            }
        }
    }
}

fun copyText(context: Context, label: String, text: String) {
    val cm = context.getSystemService(Context.CLIPBOARD_SERVICE) as ClipboardManager
    cm.setPrimaryClip(ClipData.newPlainText(label, text))
}

@Composable
fun TimeAmPmSelector(
    label: String,
    value: String,
    onChange: (String) -> Unit
) {
    val parts = value.trim().split(" ", ":")
    val initHour = parts.getOrNull(0)?.toIntOrNull()?.let { if (it in 1..12) it else if (it == 0) 12 else if (it > 12) it - 12 else 8 } ?: 8
    val initMin = parts.getOrNull(1)?.toIntOrNull()?.let { if (it in listOf(0, 15, 30, 45)) it else 0 } ?: 0
    val initAmPm = if (value.uppercase().contains("PM")) "PM" else if (value.uppercase().contains("AM")) "AM" else if ((parts.getOrNull(0)?.toIntOrNull() ?: 8) >= 12) "PM" else "AM"

    var hour by remember(value) { mutableIntStateOf(initHour) }
    var minute by remember(value) { mutableIntStateOf(initMin) }
    var amPm by remember(value) { mutableStateOf(initAmPm) }

    fun emit(h: Int, m: Int, ap: String) {
        hour = h
        minute = m
        amPm = ap
        onChange("%02d:%02d %s".format(h, m, ap))
    }

    Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
        Text("$label: %02d:%02d %s".format(hour, minute, amPm), style = MaterialTheme.typography.labelMedium)
        Row(horizontalArrangement = Arrangement.spacedBy(6.dp), verticalAlignment = Alignment.CenterVertically) {
            OutlinedButton(onClick = { emit(if (hour >= 12) 1 else hour + 1, minute, amPm) }, contentPadding = PaddingValues(horizontal = 10.dp)) {
                Text("Hr: %02d".format(hour))
            }
            OutlinedButton(onClick = {
                val nextM = when (minute) { 0 -> 15; 15 -> 30; 30 -> 45; else -> 0 }
                emit(hour, nextM, amPm)
            }, contentPadding = PaddingValues(horizontal = 10.dp)) {
                Text("Min: %02d".format(minute))
            }
            FilterChip(selected = amPm == "AM", onClick = { emit(hour, minute, "AM") }, label = { Text("AM") })
            FilterChip(selected = amPm == "PM", onClick = { emit(hour, minute, "PM") }, label = { Text("PM") })
        }
    }
}


fun to24HourStr(raw: String): String {
    val clean = raw.trim().uppercase()
    val isPm = clean.contains("PM")
    val isAm = clean.contains("AM")
    val timeOnly = clean.replace("AM", "").replace("PM", "").trim()
    val parts = timeOnly.split(":")
    var h = parts.getOrNull(0)?.toIntOrNull() ?: 8
    val m = parts.getOrNull(1)?.toIntOrNull()?.coerceIn(0, 59) ?: 0
    if (isPm && h in 1..11) h += 12
    if (isAm && h == 12) h = 0
    h = h.coerceIn(0, 23)
    return "%02d:%02d".format(h, m)
}

@Composable
fun AlarmTime24Card(
    label: String,
    value24: String,
    modifier: Modifier = Modifier,
    onChange: (String) -> Unit
) {
    val context = LocalContext.current
    val normalized = to24HourStr(value24)
    val parts = normalized.split(":")
    val hour = parts.getOrNull(0)?.toIntOrNull()?.coerceIn(0, 23) ?: 8
    val minute = parts.getOrNull(1)?.toIntOrNull()?.coerceIn(0, 59) ?: 0
    OutlinedCard(
        modifier = modifier.clickable {
            android.app.TimePickerDialog(
                context,
                { _, selectedHour, selectedMin ->
                    onChange("%02d:%02d".format(selectedHour, selectedMin))
                },
                hour,
                minute,
                true
            ).show()
        }
    ) {
        Column(
            modifier = Modifier.fillMaxWidth().padding(vertical = 10.dp, horizontal = 12.dp),
            horizontalAlignment = Alignment.CenterHorizontally
        ) {
            Text(label, style = MaterialTheme.typography.labelSmall)
            Text(
                normalized,
                style = MaterialTheme.typography.headlineSmall,
                fontWeight = FontWeight.Bold
            )
        }
    }
}

fun resolveBotTelegramUrl(bot: BotConfig): String {
    val m = Regex("@([A-Za-z0-9_]{3,})").find(bot.name)
    val username = m?.groupValues?.getOrNull(1)
        ?: if (bot.botToken == AppDefaults.FIRST_BOT.botToken) "heetjada_bot" else ""
    return if (username.isNotBlank()) "https://t.me/$username?start=linktovid" else "https://t.me/"
}
