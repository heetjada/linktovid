package com.linktovid.app

import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.Service
import android.content.Context
import android.content.Intent
import android.os.Build
import android.os.Environment
import android.os.IBinder
import androidx.core.app.NotificationCompat
import com.yausername.aria2c.Aria2c
import com.yausername.ffmpeg.FFmpeg
import com.yausername.youtubedl_android.YoutubeDL
import com.yausername.youtubedl_android.YoutubeDLRequest
import kotlinx.coroutines.*
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import org.json.JSONObject
import java.io.DataOutputStream
import java.io.File
import java.io.FileInputStream
import java.net.HttpURLConnection
import java.net.URL

data class JobProgress(
    val active: Boolean = false,
    val progress: Float = 0f,
    val statusText: String = "Ready (No Termux needed)",
    val lastFilePath: String = ""
)

object JobBus {
    private val _state = MutableStateFlow(JobProgress())
    val state: StateFlow<JobProgress> = _state.asStateFlow()

    fun update(active: Boolean, progress: Float, statusText: String, lastFilePath: String = _state.value.lastFilePath) {
        _state.value = JobProgress(active, progress, statusText, lastFilePath)
    }
}

class DownloadService : Service() {
    private val scope = CoroutineScope(Dispatchers.IO + SupervisorJob())
    private var engineReady = false

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onCreate() {
        super.onCreate()
        createChannel()
    }

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        val url = intent?.getStringExtra("url").orEmpty()
        val title = intent?.getStringExtra("title").orEmpty()
        val botToken = intent?.getStringExtra("bot_token").orEmpty()
        val chatId = intent?.getStringExtra("chat_id").orEmpty()
        val backupId = intent?.getStringExtra("backup_id").orEmpty()

        startForeground(101, buildNotif("Preparing download..."))

        if (url.isNotBlank()) {
            scope.launch {
                runJob(url, title, botToken, chatId, backupId)
                stopForeground(STOP_FOREGROUND_REMOVE)
                stopSelf()
            }
        } else {
            stopSelf()
        }
        return START_NOT_STICKY
    }

    private fun initEngines() {
        if (engineReady) return
        YoutubeDL.getInstance().init(applicationContext)
        FFmpeg.getInstance().init(applicationContext)
        Aria2c.getInstance().init(applicationContext)
        engineReady = true
    }

    private fun runJob(url: String, customTitle: String, botToken: String, rawChatId: String, backupId: String) {
        runCatching {
            JobBus.update(true, 0.05f, "Initializing built-in yt-dlp + FFmpeg + Aria2...")
            initEngines()

            val outDir = File(
                Environment.getExternalStoragePublicDirectory(Environment.DIRECTORY_MOVIES),
                "Linktovid"
            ).apply { mkdirs() }

            val template = if (customTitle.isNotBlank()) {
                val safe = customTitle.replace(Regex("[^a-zA-Z0-9._ -]"), "_").take(60)
                File(outDir, "$safe.%(ext)s").absolutePath
            } else {
                File(outDir, "%(title).70s.%(ext)s").absolutePath
            }

            val req = YoutubeDLRequest(url).apply {
                addOption("-f", "bestvideo[ext=mp4]+bestaudio[ext=m4a]/best[ext=mp4]/best")
                addOption("--merge-output-format", "mp4")
                addOption("-o", template)
                addOption("--downloader", "libaria2c")
                addOption("--concurrent-fragments", "8")
            }

            JobBus.update(true, 0.1f, "Downloading video on phone...")
            YoutubeDL.getInstance().execute(req) { progress, _, line ->
                val pct = (progress / 100f).coerceIn(0f, 1f)
                JobBus.update(true, pct, "Downloading: ${progress.toInt()}%  ${line.take(45)}")
            }

            val latest = outDir.listFiles()?.filter { it.isFile }?.maxByOrNull { it.lastModified() }
                ?: error("Download completed but output file was not found.")

            val sizeMb = latest.length() / (1024.0 * 1024.0)
            JobBus.update(true, 0.92f, "Saved to Movies/Linktovid/${latest.name} (${"%.1f".format(sizeMb)} MB)", latest.absolutePath)

            val resolvedChatId = rawChatId.ifBlank { fetchLatestChatId(botToken) }
            if (botToken.isNotBlank() && resolvedChatId.isNotBlank() && latest.length() <= 49L * 1024L * 1024L) {
                JobBus.update(true, 0.96f, "Uploading to Telegram...", latest.absolutePath)
                uploadVideoToBotApi(botToken, resolvedChatId, latest, customTitle.ifBlank { latest.nameWithoutExtension })
                if (backupId.isNotBlank()) {
                    runCatching {
                        uploadVideoToBotApi(botToken, backupId, latest, customTitle.ifBlank { latest.nameWithoutExtension })
                    }
                }
                JobBus.update(false, 1f, "Sent to Telegram & saved to Movies/Linktovid/${latest.name}", latest.absolutePath)
            } else {
                JobBus.update(
                    false,
                    1f,
                    "Saved (${"%.1f".format(sizeMb)} MB) to Movies/Linktovid/${latest.name}. Files >50 MB use local save (use Rapid edition for 2 GB/3 GB Telegram upload).",
                    latest.absolutePath
                )
            }
        }.onFailure { err ->
            JobBus.update(false, 0f, "Error: ${err.message}")
        }
    }

    private fun fetchLatestChatId(botToken: String): String {
        if (botToken.isBlank()) return ""
        return runCatching {
            val conn = URL("https://api.telegram.org/bot$botToken/getUpdates?limit=10").openConnection() as HttpURLConnection
            conn.connectTimeout = 10000
            conn.readTimeout = 10000
            val text = conn.inputStream.bufferedReader().readText()
            val arr = JSONObject(text).optJSONArray("result") ?: return ""
            for (i in arr.length() - 1 downTo 0) {
                val msg = arr.getJSONObject(i).optJSONObject("message") ?: continue
                val id = msg.optJSONObject("chat")?.optLong("id")
                if (id != null && id != 0L) return id.toString()
            }
            ""
        }.getOrDefault("")
    }

    private fun uploadVideoToBotApi(botToken: String, chatId: String, file: File, caption: String) {
        val boundary = "----LinktovidBoundary" + System.currentTimeMillis()
        val conn = URL("https://api.telegram.org/bot$botToken/sendVideo").openConnection() as HttpURLConnection
        conn.requestMethod = "POST"
        conn.doOutput = true
        conn.setChunkedStreamingMode(65536)
        conn.setRequestProperty("Content-Type", "multipart/form-data; boundary=$boundary")
        val crlf = "\r\n"

        DataOutputStream(conn.outputStream).use { out ->
            fun writeField(name: String, value: String) {
                out.writeBytes("--$boundary$crlf")
                out.writeBytes("Content-Disposition: form-data; name=\"$name\"$crlf$crlf")
                out.write(value.toByteArray(Charsets.UTF_8))
                out.writeBytes(crlf)
            }
            writeField("chat_id", chatId)
            writeField("caption", caption.take(900))
            writeField("supports_streaming", "true")

            out.writeBytes("--$boundary$crlf")
            out.writeBytes("Content-Disposition: form-data; name=\"video\"; filename=\"${file.name}\"$crlf")
            out.writeBytes("Content-Type: video/mp4$crlf$crlf")
            FileInputStream(file).use { fis ->
                val buf = ByteArray(65536)
                while (true) {
                    val read = fis.read(buf)
                    if (read <= 0) break
                    out.write(buf, 0, read)
                }
            }
            out.writeBytes("$crlf--$boundary--$crlf")
        }
        if (conn.responseCode !in 200..299) {
            val err = conn.errorStream?.bufferedReader()?.readText().orEmpty()
            error("Telegram HTTP ${conn.responseCode}: $err")
        }
    }

    private fun createChannel() {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            val nm = getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager
            nm.createNotificationChannel(
                NotificationChannel("linktovid_dl", "Linktovid Downloads", NotificationManager.IMPORTANCE_LOW)
            )
        }
    }

    private fun buildNotif(text: String) = NotificationCompat.Builder(this, "linktovid_dl")
        .setContentTitle("Linktovid Standalone")
        .setContentText(text)
        .setSmallIcon(android.R.drawable.stat_sys_download)
        .setOngoing(true)
        .build()

    override fun onDestroy() {
        scope.cancel()
        super.onDestroy()
    }
}
