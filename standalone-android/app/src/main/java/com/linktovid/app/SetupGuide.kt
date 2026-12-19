package com.linktovid.app

import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.*
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp

@Composable
fun SetupGuideTab() {
    Column(
        modifier = Modifier
            .fillMaxSize()
            .verticalScroll(rememberScrollState())
            .padding(16.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp)
    ) {
        Text("Standalone Android Guide (No Termux)", style = MaterialTheme.typography.titleLarge, fontWeight = FontWeight.Bold)
        listOf(
            "Step 1: Zero External Apps" to "Linktovid Standalone has yt-dlp, FFmpeg, and Aria2 built directly inside the APK. No Termux needed.",
            "Step 2: Optional Bot Setup" to "Open your bot in Telegram and tap Start so Auto Chat ID can find your chat.",
            "Step 3: Paste or Share Any Link" to "Share any video link from YouTube, Instagram, or Chrome -> Linktovid, or paste it in the Download tab.",
            "Step 4: Saved & Sent" to "Videos save to Movies/Linktovid on your phone. Videos up to 50 MB also auto-upload to your Telegram bot (use Linktovid Rapid for 2 GB - 3 GB Telegram uploads)."
        ).forEach { (title, body) ->
            ElevatedCard(modifier = Modifier.fillMaxWidth()) {
                Column(modifier = Modifier.padding(14.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                    Text(title, style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.SemiBold)
                    Text(body, style = MaterialTheme.typography.bodyMedium)
                }
            }
        }
    }
}
