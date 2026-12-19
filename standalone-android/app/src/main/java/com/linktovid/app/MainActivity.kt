package com.linktovid.app

import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.content.Intent
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.widget.Toast
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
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
            LinktovidTheme(appPrefs.themeMode, appPrefs.accentStyle) {
                Surface(modifier = Modifier.fillMaxSize(), color = MaterialTheme.colorScheme.background) {
                    StandaloneMainScreen(appPrefs, sharedUrlState.value, { sharedUrlState.value = "" }, updatePrefs, store)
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
            val regex = Regex("""https?://[^\s<>"']+""", RegexOption.IGNORE_CASE)
            val url = regex.find(sharedText)?.value ?: sharedText.trim()
            if (url.isNotBlank()) sharedUrlState.value = url
        }
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun StandaloneMainScreen(
    appPrefs: AppPrefs,
    sharedUrl: String,
    onClearSharedUrl: () -> Unit,
    onUpdatePrefs: (AppPrefs) -> Unit,
    store: PrefsStore
) {
    val context = LocalContext.current
    var selectedTab by remember { mutableIntStateOf(0) }
    val jobState by JobBus.state.collectAsState()

    Scaffold(
        topBar = { TopAppBar(title = { Text("Linktovid Standalone", fontWeight = FontWeight.Bold) }) },
        bottomBar = {
            NavigationBar {
                NavigationBarItem(selected = selectedTab == 0, onClick = { selectedTab = 0 }, icon = { Icon(Icons.Default.Download, null) }, label = { Text("Download") })
                NavigationBarItem(selected = selectedTab == 1, onClick = { selectedTab = 1 }, icon = { Icon(Icons.Default.SmartToy, null) }, label = { Text("Bots") })
                NavigationBarItem(selected = selectedTab == 2, onClick = { selectedTab = 2 }, icon = { Icon(Icons.Default.MenuBook, null) }, label = { Text("Guide") })
                NavigationBarItem(selected = selectedTab == 3, onClick = { selectedTab = 3 }, icon = { Icon(Icons.Default.Palette, null) }, label = { Text("Style") })
            }
        }
    ) { padding ->
        Box(modifier = Modifier.padding(padding)) {
            when (selectedTab) {
                0 -> StandaloneDownloadTab(appPrefs, sharedUrl, onClearSharedUrl, jobState)
                1 -> StandaloneBotsTab(appPrefs, onUpdatePrefs, store)
                2 -> SetupGuideTab()
                3 -> StandaloneStyleTab(appPrefs, onUpdatePrefs)
            }
        }
    }
}

@Composable
fun StandaloneDownloadTab(
    appPrefs: AppPrefs,
    sharedUrl: String,
    onClearSharedUrl: () -> Unit,
    jobState: JobProgress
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
        modifier = Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(16.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp)
    ) {
        ElevatedCard(modifier = Modifier.fillMaxWidth()) {
            Column(modifier = Modifier.padding(14.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Text(jobState.statusText, style = MaterialTheme.typography.bodyMedium)
                if (jobState.active) {
                    LinearProgressIndicator(progress = { jobState.progress }, modifier = Modifier.fillMaxWidth())
                }
            }
        }

        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            appPrefs.bots.forEach { bot ->
                FilterChip(
                    selected = bot.id == activeBot.id,
                    onClick = { selectedBotId = bot.id },
                    label = { Text(if (bot.id == appPrefs.defaultBotId) "${bot.name.take(12)} ★" else bot.name.take(12)) }
                )
            }
        }

        OutlinedTextField(
            value = linkInput,
            onValueChange = { linkInput = it },
            label = { Text("Paste Video Link") },
            modifier = Modifier.fillMaxWidth()
        )
        OutlinedTextField(
            value = titleInput,
            onValueChange = { titleInput = it },
            label = { Text("Custom Title (Optional)") },
            singleLine = true,
            modifier = Modifier.fillMaxWidth()
        )

        OutlinedButton(
            onClick = {
                val m = Regex("@([A-Za-z0-9_]{3,})").find(activeBot.name)
                val uname = m?.groupValues?.getOrNull(1) ?: if (activeBot.botToken == AppDefaults.FIRST_BOT.botToken) "heetjada_bot" else ""
                val url = if (uname.isNotBlank()) "https://t.me/$uname?start=linktovid" else "https://t.me/"
                context.startActivity(Intent(Intent.ACTION_VIEW, Uri.parse(url)).apply { addFlags(Intent.FLAG_ACTIVITY_NEW_TASK) })
            },
            modifier = Modifier.fillMaxWidth()
        ) {
            Icon(Icons.Default.OpenInNew, contentDescription = null)
            Spacer(Modifier.width(8.dp))
            Text("Open Bot in Telegram (1-Tap Start)")
        }

        Button(
            onClick = {
                val regex = Regex("""https?://[^\s<>"']+""", RegexOption.IGNORE_CASE)
                val url = regex.find(linkInput)?.value ?: linkInput.trim()
                if (url.isBlank()) {
                    Toast.makeText(context, "Paste a video link first.", Toast.LENGTH_SHORT).show()
                } else {
                    val svc = Intent(context, DownloadService::class.java).apply {
                        putExtra("url", url)
                        putExtra("title", titleInput.trim())
                        putExtra("bot_token", activeBot.botToken)
                        putExtra("chat_id", activeBot.targetChatId)
                        putExtra("backup_id", activeBot.backupChannelId)
                    }
                    if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
                        context.startForegroundService(svc)
                    } else {
                        context.startService(svc)
                    }
                    linkInput = ""
                    titleInput = ""
                }
            },
            modifier = Modifier.fillMaxWidth().height(52.dp)
        ) {
            Icon(Icons.Default.Download, contentDescription = null)
            Spacer(Modifier.width(8.dp))
            Text("Download & Send", fontWeight = FontWeight.Bold)
        }
    }
}

@Composable
fun StandaloneBotsTab(
    appPrefs: AppPrefs,
    onUpdatePrefs: (AppPrefs) -> Unit,
    store: PrefsStore
) {
    val context = LocalContext.current
    var editingBot by remember { mutableStateOf<BotConfig?>(null) }
    var showImport by remember { mutableStateOf(false) }
    var importText by remember { mutableStateOf("") }
    var replaceAll by remember { mutableStateOf(false) }

    Column(
        modifier = Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(16.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp)
    ) {
        Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
            Text("Saved Bots (${appPrefs.bots.size}/${AppDefaults.MAX_BOTS})", style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.Bold)
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                OutlinedButton(onClick = {
                    val cm = context.getSystemService(Context.CLIPBOARD_SERVICE) as ClipboardManager
                    cm.setPrimaryClip(ClipData.newPlainText("Bots JSON", store.exportBotsJson(appPrefs)))
                    Toast.makeText(context, "Exported bots JSON!", Toast.LENGTH_SHORT).show()
                }) { Text("Export") }
                OutlinedButton(onClick = { showImport = true }) { Text("Import") }
            }
        }

        if (appPrefs.bots.size < AppDefaults.MAX_BOTS) {
            Button(onClick = {
                val nextId = ((appPrefs.bots.mapNotNull { it.id.toIntOrNull() }.maxOrNull() ?: 0) + 1).toString()
                editingBot = BotConfig(id = nextId, name = "Bot $nextId", apiId = "", apiHash = "", botToken = "")
            }, modifier = Modifier.fillMaxWidth()) {
                Text("+ Add Bot (${appPrefs.bots.size}/${AppDefaults.MAX_BOTS})")
            }
        }

        appPrefs.bots.forEach { bot ->
            val isDefault = bot.id == appPrefs.defaultBotId
            ElevatedCard(modifier = Modifier.fillMaxWidth()) {
                Column(modifier = Modifier.padding(14.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                    Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween, verticalAlignment = Alignment.CenterVertically) {
                        Text(if (isDefault) "${bot.name} ★ Default" else bot.name, fontWeight = FontWeight.Bold)
                        Row {
                            if (!isDefault) TextButton(onClick = { onUpdatePrefs(appPrefs.copy(defaultBotId = bot.id)) }) { Text("Set Default") }
                            IconButton(onClick = { editingBot = bot }) { Icon(Icons.Default.Edit, null) }
                            if (appPrefs.bots.size > 1) {
                                IconButton(onClick = {
                                    val rem = appPrefs.bots.filterNot { it.id == bot.id }
                                    onUpdatePrefs(appPrefs.copy(bots = rem, defaultBotId = if (isDefault) rem.first().id else appPrefs.defaultBotId))
                                }) { Icon(Icons.Default.Delete, null) }
                            }
                        }
                    }
                    Text("Chat ID: ${bot.targetChatId.ifBlank { "Auto on /start" }}", style = MaterialTheme.typography.bodySmall)
                }
            }
        }
    }

    editingBot?.let { bot ->
        var name by remember { mutableStateOf(bot.name) }
        var token by remember { mutableStateOf(bot.botToken) }
        var chatId by remember { mutableStateOf(bot.targetChatId) }
        var showBackup by remember { mutableStateOf(bot.backupChannelId.isNotBlank()) }
        var backupId by remember { mutableStateOf(bot.backupChannelId) }
        AlertDialog(
            onDismissRequest = { editingBot = null },
            title = { Text("Configure Bot") },
            text = {
                Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    OutlinedTextField(value = name, onValueChange = { name = it }, label = { Text("Bot Label") })
                    OutlinedTextField(value = token, onValueChange = { token = it }, label = { Text("Bot Token") })
                    OutlinedTextField(value = chatId, onValueChange = { chatId = it }, label = { Text("Chat ID (Optional)") })
                    TextButton(onClick = { showBackup = !showBackup }) {
                        Text(if (showBackup) "Hide Optional Backup Channel" else "+ Optional Backup Channel")
                    }
                    AnimatedVisibility(visible = showBackup) {
                        OutlinedTextField(value = backupId, onValueChange = { backupId = it }, label = { Text("Backup Channel ID (Optional)") })
                    }
                }
            },
            confirmButton = {
                Button(onClick = {
                    val updated = bot.copy(name = name.ifBlank { "Bot ${bot.id}" }, botToken = token.trim(), targetChatId = chatId.trim(), backupChannelId = backupId.trim())
                    val list = appPrefs.bots.toMutableList()
                    val idx = list.indexOfFirst { it.id == updated.id }
                    if (idx >= 0) list[idx] = updated else list.add(updated)
                    onUpdatePrefs(appPrefs.copy(bots = list))
                    editingBot = null
                }) { Text("Save") }
            },
            dismissButton = { TextButton(onClick = { editingBot = null }) { Text("Cancel") } }
        )
    }

    if (showImport) {
        AlertDialog(
            onDismissRequest = { showImport = false },
            title = { Text("Import Bots JSON") },
            text = {
                Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    OutlinedTextField(value = importText, onValueChange = { importText = it }, label = { Text("Paste JSON") }, maxLines = 6)
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Checkbox(checked = replaceAll, onCheckedChange = { replaceAll = it })
                        Text("Replace existing bots")
                    }
                }
            },
            confirmButton = {
                Button(onClick = {
                    store.importBotsJson(importText, appPrefs, replaceAll)
                        .onSuccess { onUpdatePrefs(it); showImport = false; importText = ""; Toast.makeText(context, "Imported!", Toast.LENGTH_SHORT).show() }
                        .onFailure { Toast.makeText(context, it.message, Toast.LENGTH_LONG).show() }
                }) { Text("Import") }
            },
            dismissButton = { TextButton(onClick = { showImport = false }) { Text("Cancel") } }
        )
    }
}

@Composable
fun StandaloneStyleTab(appPrefs: AppPrefs, onUpdatePrefs: (AppPrefs) -> Unit) {
    Column(modifier = Modifier.fillMaxSize().padding(16.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
        Text("Theme", style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.Bold)
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            ThemeMode.entries.forEach { tm ->
                FilterChip(selected = appPrefs.themeMode == tm, onClick = { onUpdatePrefs(appPrefs.copy(themeMode = tm)) }, label = { Text(tm.label) })
            }
        }
        Text("Accent Color", style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.Bold)
        AccentStyle.entries.chunked(3).forEach { row ->
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                row.forEach { acc ->
                    FilterChip(selected = appPrefs.accentStyle == acc, onClick = { onUpdatePrefs(appPrefs.copy(accentStyle = acc)) }, label = { Text(acc.label) })
                }
            }
        }
    }
}
