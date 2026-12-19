package com.linktovid.rapid

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow

data class LiveStatusEvent(
    val botId: String = "1",
    val state: BotRunState = BotRunState.UNKNOWN,
    val message: String = "Tap Refresh or Start to check status"
)

object StatusBus {
    private val _status = MutableStateFlow(LiveStatusEvent())
    val status: StateFlow<LiveStatusEvent> = _status.asStateFlow()

    fun update(botId: String, state: BotRunState, message: String) {
        _status.value = LiveStatusEvent(botId, state, message)
    }
}

class StatusReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent) {
        val botId = intent.getStringExtra("bot_id") ?: "1"
        val resultBundle = intent.getBundleExtra("result")
        val stdout = resultBundle?.getString("stdout")?.trim().orEmpty()
        val stderr = resultBundle?.getString("stderr")?.trim().orEmpty()
        val exitCode = resultBundle?.getInt("exitCode", -1) ?: -1

        val state = when {
            stdout.contains("RUNNING") -> BotRunState.RUNNING
            stdout.contains("WATCHING") -> BotRunState.WATCHING
            stdout.contains("STOPPED") -> BotRunState.STOPPED
            exitCode == 0 && stdout.isNotBlank() -> BotRunState.RUNNING
            else -> BotRunState.STOPPED
        }
        val msg = when {
            stdout.isNotBlank() -> stdout.lines().lastOrNull().orEmpty()
            stderr.isNotBlank() -> stderr.lines().lastOrNull().orEmpty()
            else -> "Command finished (exit $exitCode)"
        }
        StatusBus.update(botId, state, msg)
    }
}
