package com.linktovid.rapid

import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.net.Uri
import android.util.Base64
import org.json.JSONObject

object TermuxBridge {
    private const val TERMUX_PKG = "com.termux"
    private const val TERMUX_SERVICE = "com.termux.app.RunCommandService"
    private const val ACTION_RUN = "com.termux.RUN_COMMAND"
    private const val EXTRA_COMMAND = "com.termux.RUN_COMMAND_PATH"
    private const val EXTRA_ARGS = "com.termux.RUN_COMMAND_ARGUMENTS"
    private const val EXTRA_WORKDIR = "com.termux.RUN_COMMAND_WORKDIR"
    private const val EXTRA_BACKGROUND = "com.termux.RUN_COMMAND_BACKGROUND"
    private const val EXTRA_PENDING_INTENT = "com.termux.RUN_COMMAND_PENDING_INTENT"
    private const val BASH_PATH = "/data/data/com.termux/files/usr/bin/bash"
    private const val HOME_DIR = "/data/data/com.termux/files/home"

    fun isTermuxInstalled(context: Context): Boolean {
        return runCatching {
            context.packageManager.getPackageInfo(TERMUX_PKG, 0)
            true
        }.getOrDefault(false)
    }

    fun onePasteSetupCommand(setupScriptUrl: String, codeUrl: String = AppDefaults.DEFAULT_CODE_URL): String {
        val safeSetup = setupScriptUrl.ifBlank { AppDefaults.DEFAULT_SETUP_SCRIPT_URL }
        val safeCode = codeUrl.ifBlank { AppDefaults.DEFAULT_CODE_URL }
        return "curl -fsSL '$safeSetup' -o ~/setup_termux.sh && bash ~/setup_termux.sh '$safeCode'"
    }

    fun runRemoteSetup(context: Context, setupScriptUrl: String, codeUrl: String, botId: String): Result<Unit> {
        val cmd = onePasteSetupCommand(setupScriptUrl, codeUrl)
        return runBash(context, cmd, botId, background = false)
    }

    fun openTermuxApp(context: Context): Boolean {
        val launch = context.packageManager.getLaunchIntentForPackage(TERMUX_PKG) ?: return false
        launch.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        context.startActivity(launch)
        return true
    }

    fun openUrl(context: Context, url: String) {
        val intent = Intent(Intent.ACTION_VIEW, Uri.parse(url)).apply {
            addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        }
        context.startActivity(intent)
    }

    fun extractFirstUrl(text: String): String? {
        val regex = Regex("""https?://[^\s<>"']+""", RegexOption.IGNORE_CASE)
        return regex.find(text)?.value
    }

    private fun encodeB64(text: String): String {
        return Base64.encodeToString(text.toByteArray(Charsets.UTF_8), Base64.NO_WRAP)
    }

    private fun runBash(
        context: Context,
        script: String,
        botId: String,
        background: Boolean = true
    ): Result<Unit> {
        if (!isTermuxInstalled(context)) {
            return Result.failure(IllegalStateException("Termux is not installed."))
        }
        return runCatching {
            val cbIntent = Intent(context, StatusReceiver::class.java).apply {
                action = "com.linktovid.rapid.TERMUX_RESULT"
                putExtra("bot_id", botId)
            }
            val pi = PendingIntent.getBroadcast(
                context,
                botId.hashCode(),
                cbIntent,
                PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_MUTABLE
            )
            val intent = Intent(ACTION_RUN).apply {
                setClassName(TERMUX_PKG, TERMUX_SERVICE)
                putExtra(EXTRA_COMMAND, BASH_PATH)
                putExtra(EXTRA_ARGS, arrayOf("-lc", script))
                putExtra(EXTRA_WORKDIR, HOME_DIR)
                putExtra(EXTRA_BACKGROUND, background)
                putExtra(EXTRA_PENDING_INTENT, pi)
            }
            context.startService(intent)
        }
    }

    private fun ensureBundledBotPrefix(context: Context): String {
        val b64 = runCatching {
            val bytes = context.assets.open("linktovid_bot.py").readBytes()
            Base64.encodeToString(bytes, Base64.NO_WRAP)
        }.getOrDefault("")
        return if (b64.isNotBlank()) {
            "if [ ! -s ~/linktovid_bot.py ]; then printf '%s' '$b64' | base64 -d > ~/linktovid_bot.py; fi && "
        } else {
            ""
        }
    }

    fun installBundledBotNow(context: Context, botId: String): Result<Unit> {
        val b64 = runCatching {
            val bytes = context.assets.open("linktovid_bot.py").readBytes()
            Base64.encodeToString(bytes, Base64.NO_WRAP)
        }.getOrElse { return Result.failure(it) }
        val script = "printf '%s' '$b64' | base64 -d > ~/linktovid_bot.py && echo 'RUNNING: Installed bundled bot engine'"
        return runBash(context, script, botId, background = true)
    }

    private fun syncConfigPrefix(syncJson: String): String {
        val b64 = encodeB64(syncJson)
        return "mkdir -p ~/.linktovid && printf '%s' '$b64' | base64 -d > ~/.linktovid/bots.json"
    }

    fun startBot(context: Context, bot: BotConfig, syncJson: String, watchMode: Boolean = false): Result<Unit> {
        val useWatch = watchMode || bot.powerMode != PowerMode.AUTO_OFF_3M
        StatusBus.update(
            bot.id,
            if (useWatch) BotRunState.WATCHING else BotRunState.RUNNING,
            if (useWatch) "Starting Sleep/Wake watcher..." else "Starting bot engine..."
        )
        val flag = if (useWatch) "--watch" else ""
        val script = ensureBundledBotPrefix(context) + syncConfigPrefix(syncJson) + " && " +
            "nohup python3 ~/linktovid_bot.py --bot-id ${bot.id} $flag " +
            "> ~/.linktovid/bot_${bot.id}.log 2>&1 < /dev/null & " +
            "sleep 1 && echo '${if (watchMode) "WATCHING" else "RUNNING"}: ${bot.name}'"
        return runBash(context, script, bot.id, background = true)
    }

    fun stopBot(context: Context, bot: BotConfig): Result<Unit> {
        val script = "python3 ~/linktovid_bot.py --bot-id ${bot.id} --stop && echo 'STOPPED: ${bot.name}'"
        StatusBus.update(bot.id, BotRunState.STOPPED, "Stopping bot...")
        return runBash(context, script, bot.id, background = true)
    }

    fun checkStatus(context: Context, bot: BotConfig): Result<Unit> {
        val script = "if [ -f ~/.linktovid/bot_${bot.id}.pid ] && kill -0 ${'$'}(cat ~/.linktovid/bot_${bot.id}.pid) 2>/dev/null; then " +
            "echo 'RUNNING: Active'; " +
            "elif [ -f ~/.linktovid/sleep_${bot.id}.pid ] && kill -0 ${'$'}(cat ~/.linktovid/sleep_${bot.id}.pid) 2>/dev/null; then " +
            "echo 'WATCHING: Sleep/Wake active'; " +
            "else echo 'STOPPED: Sleeping / Off'; fi"
        return runBash(context, script, bot.id, background = true)
    }

    fun updateBotCode(context: Context, codeUrl: String, botId: String): Result<Unit> {
        val safeUrl = codeUrl.ifBlank { AppDefaults.DEFAULT_CODE_URL }
        val script = "curl -fsSL '$safeUrl' -o ~/linktovid_bot.py && echo 'RUNNING: Code updated from GitHub'"
        return runBash(context, script, botId, background = true)
    }

    fun sendLinkToBot(
        context: Context,
        bot: BotConfig,
        syncJson: String,
        url: String,
        title: String
    ): Result<Unit> {
        val payload = JSONObject().apply {
            put("url", url.trim())
            put("title", title.trim())
            if (bot.targetChatId.isNotBlank()) {
                put("chat_id", bot.targetChatId.trim())
            }
        }.toString()
        val lineB64 = encodeB64(payload + "\n")
        val script = ensureBundledBotPrefix(context) + syncConfigPrefix(syncJson) + " && " +
            "printf '%s' '$lineB64' | base64 -d >> ~/.linktovid/queue_bot_${bot.id}.jsonl && " +
            "if ! ([ -f ~/.linktovid/bot_${bot.id}.pid ] && kill -0 ${'$'}(cat ~/.linktovid/bot_${bot.id}.pid) 2>/dev/null); then " +
            "nohup python3 ~/linktovid_bot.py --bot-id ${bot.id} > ~/.linktovid/bot_${bot.id}.log 2>&1 < /dev/null & " +
            "fi && echo 'RUNNING: Link queued for ${bot.name}'"
        StatusBus.update(bot.id, BotRunState.RUNNING, "Link sent to ${bot.name}")
        return runBash(context, script, bot.id, background = true)
    }
}
