package com.linktovid.rapid

import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.BatteryChargingFull
import androidx.compose.material.icons.filled.CheckCircle
import androidx.compose.material.icons.filled.ContentCopy
import androidx.compose.material.icons.filled.Download
import androidx.compose.material.icons.filled.OpenInNew
import androidx.compose.material.icons.filled.Security
import androidx.compose.material3.*
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp

@Composable
fun SetupGuideTab(
    codeUrl: String,
    setupScriptUrl: String,
    termuxInstalled: Boolean,
    termuxPermGranted: Boolean,
    batteryIgnored: Boolean,
    onDownloadTermux: () -> Unit,
    onCopySetupCommand: () -> Unit,
    onOpenTermux: () -> Unit,
    onRequestTermuxPermission: () -> Unit,
    onOpenAppSettings: () -> Unit,
    onRequestBatteryExclusion: () -> Unit,
    onOpenTermuxBatterySettings: () -> Unit,
    onInstallBundledBot: () -> Unit,
    onOpenBotInTelegram: () -> Unit
) {
    Column(
        modifier = Modifier
            .fillMaxSize()
            .verticalScroll(rememberScrollState())
            .padding(16.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp)
    ) {
        Text(
            "7-Step Beginner Setup (Rapid Edition)",
            style = MaterialTheme.typography.titleLarge,
            fontWeight = FontWeight.Bold
        )
        Text(
            "Follow these steps once on your phone. After that, share any video link directly to Linktovid Rapid!",
            style = MaterialTheme.typography.bodyMedium,
            color = MaterialTheme.colorScheme.onSurfaceVariant
        )

        GuideStepCard(
            step = "1",
            title = if (termuxInstalled) "Termux Installed" else "Install Termux (GitHub Universal APK)",
            body = "Use the official GitHub Termux APK (do NOT use Google Play Termux, which is outdated)."
        ) {
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.CenterVertically) {
                Button(onClick = onDownloadTermux) {
                    Icon(Icons.Default.Download, contentDescription = null, modifier = Modifier.size(18.dp))
                    Spacer(Modifier.width(6.dp))
                    Text(if (termuxInstalled) "Re-download Termux" else "Download Termux APK", maxLines = 1)
                }
                if (termuxInstalled) {
                    Icon(Icons.Default.CheckCircle, contentDescription = "Installed", tint = MaterialTheme.colorScheme.primary)
                }
            }
        }

        GuideStepCard(
            step = "2",
            title = "Copy Remote Setup Command (Auto-Updates from GitHub)",
            body = "Non-interactive install: updates libc++/libplacebo/libjxl, installs Python, FFmpeg, Aria2 (16x), Telethon, yt-dlp, auto-Rust + safe cryptg, and enables Termux external apps."
        ) {
            Surface(
                color = MaterialTheme.colorScheme.surfaceVariant,
                shape = MaterialTheme.shapes.small,
                modifier = Modifier.fillMaxWidth()
            ) {
                Text(
                    TermuxBridge.onePasteSetupCommand(setupScriptUrl, codeUrl),
                    style = MaterialTheme.typography.bodySmall,
                    fontFamily = FontFamily.Monospace,
                    modifier = Modifier.padding(10.dp)
                )
            }
            Spacer(Modifier.height(8.dp))
            Column(verticalArrangement = Arrangement.spacedBy(8.dp), modifier = Modifier.fillMaxWidth()) {
                Button(onClick = onCopySetupCommand, modifier = Modifier.fillMaxWidth()) {
                    Icon(Icons.Default.ContentCopy, contentDescription = null, modifier = Modifier.size(18.dp))
                    Spacer(Modifier.width(6.dp))
                    Text("Copy Setup Command", maxLines = 1, overflow = TextOverflow.Ellipsis)
                }
                OutlinedButton(onClick = onOpenTermux, modifier = Modifier.fillMaxWidth()) {
                    Icon(Icons.Default.OpenInNew, contentDescription = null, modifier = Modifier.size(18.dp))
                    Spacer(Modifier.width(6.dp))
                    Text("Open Termux", maxLines = 1, overflow = TextOverflow.Ellipsis)
                }
            }
        }

        GuideStepCard(
            step = "3",
            title = "Paste in Termux & Press Enter",
            body = "Long-press inside Termux, tap Paste, and press Enter. Wait until you see LINKTOVID_SETUP_OK (no manual Y/N prompts needed)."
        )

        GuideStepCard(
            step = "4",
            title = if (termuxPermGranted) "Termux Permission Allowed" else "Allow Termux Permission",
            body = "Grant Linktovid Rapid permission to run commands in Termux directly, or open App Info if Android blocked the prompt."
        ) {
            Column(verticalArrangement = Arrangement.spacedBy(8.dp), modifier = Modifier.fillMaxWidth()) {
                Button(onClick = onRequestTermuxPermission, modifier = Modifier.fillMaxWidth()) {
                    Icon(
                        if (termuxPermGranted) Icons.Default.CheckCircle else Icons.Default.Security,
                        contentDescription = null,
                        modifier = Modifier.size(18.dp)
                    )
                    Spacer(Modifier.width(6.dp))
                    Text(if (termuxPermGranted) "Permission Granted" else "Allow Termux Command Permission", maxLines = 1)
                }
                OutlinedButton(onClick = onOpenAppSettings, modifier = Modifier.fillMaxWidth()) {
                    Text("Open App Permissions", maxLines = 1)
                }
            }
        }

        GuideStepCard(
            step = "5",
            title = "Exclude Background Battery Restrictions",
            body = "Exclude both Linktovid Rapid and Termux from battery optimization so downloads and Sleep/Wake stay active."
        ) {
            Column(verticalArrangement = Arrangement.spacedBy(8.dp), modifier = Modifier.fillMaxWidth()) {
                Button(onClick = onRequestBatteryExclusion, modifier = Modifier.fillMaxWidth()) {
                    Icon(
                        if (batteryIgnored) Icons.Default.CheckCircle else Icons.Default.BatteryChargingFull,
                        contentDescription = null,
                        modifier = Modifier.size(18.dp)
                    )
                    Spacer(Modifier.width(6.dp))
                    Text(if (batteryIgnored) "Linktovid Battery Unrestricted" else "Exclude Linktovid Rapid", maxLines = 1)
                }
                OutlinedButton(onClick = onOpenTermuxBatterySettings, modifier = Modifier.fillMaxWidth()) {
                    Text("Open Termux Battery Settings", maxLines = 1)
                }
                OutlinedButton(onClick = onInstallBundledBot, modifier = Modifier.fillMaxWidth()) {
                    Text("Install Offline Bot Script to Termux", maxLines = 1)
                }
            }
        }

        GuideStepCard(
            step = "6",
            title = "Auto Chat ID (1-Tap Start in Telegram)",
            body = "Tap below to open the bot directly in Telegram and tap Start. No searching needed!"
        ) {
            Button(onClick = onOpenBotInTelegram, modifier = Modifier.fillMaxWidth()) {
                Icon(Icons.Default.OpenInNew, contentDescription = null, modifier = Modifier.size(18.dp))
                Spacer(Modifier.width(6.dp))
                Text("Open Bot in Telegram", maxLines = 1)
            }
        }

        GuideStepCard(
            step = "7",
            title = "Send Any Link!",
            body = "Go to the Send tab (or tap Share -> Linktovid Rapid from YouTube/Instagram/Chrome) and tap Send to Bot."
        )
    }
}

@Composable
private fun GuideStepCard(
    step: String,
    title: String,
    body: String,
    extra: @Composable (() -> Unit)? = null
) {
    ElevatedCard(modifier = Modifier.fillMaxWidth()) {
        Column(modifier = Modifier.padding(14.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
            Text(
                "Step $step: $title",
                style = MaterialTheme.typography.titleMedium,
                fontWeight = FontWeight.SemiBold
            )
            Text(body, style = MaterialTheme.typography.bodyMedium)
            if (extra != null) {
                Spacer(Modifier.height(4.dp))
                extra()
            }
        }
    }
}
