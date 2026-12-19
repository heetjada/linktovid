package com.linktovid.rapid

import android.content.Context
import org.json.JSONArray
import org.json.JSONObject

class PrefsStore(context: Context) {
    private val prefs = context.getSharedPreferences("linktovid_rapid_prefs", Context.MODE_PRIVATE)

    fun load(): AppPrefs {
        val rawBots = prefs.getString("bots_json", null)
        val bots = if (rawBots.isNullOrBlank()) {
            listOf(AppDefaults.FIRST_BOT)
        } else {
            parseBotsArray(rawBots).ifEmpty { listOf(AppDefaults.FIRST_BOT) }
        }
        val defaultId = prefs.getString("default_bot_id", bots.first().id) ?: bots.first().id
        val theme = runCatching {
            ThemeMode.valueOf(prefs.getString("theme_mode", ThemeMode.AMOLED.name) ?: ThemeMode.AMOLED.name)
        }.getOrDefault(ThemeMode.AMOLED)
        val accent = runCatching {
            AccentStyle.valueOf(prefs.getString("accent_style", AccentStyle.RAPID_CYAN.name) ?: AccentStyle.RAPID_CYAN.name)
        }.getOrDefault(AccentStyle.RAPID_CYAN)
        val codeUrl = prefs.getString("code_url", AppDefaults.DEFAULT_CODE_URL)
            ?.ifBlank { AppDefaults.DEFAULT_CODE_URL } ?: AppDefaults.DEFAULT_CODE_URL
        val setupScriptUrl = prefs.getString("setup_script_url", AppDefaults.DEFAULT_SETUP_SCRIPT_URL)
            ?.ifBlank { AppDefaults.DEFAULT_SETUP_SCRIPT_URL } ?: AppDefaults.DEFAULT_SETUP_SCRIPT_URL

        return AppPrefs(
            bots = bots.take(AppDefaults.MAX_BOTS),
            defaultBotId = if (bots.any { it.id == defaultId }) defaultId else bots.first().id,
            themeMode = theme,
            accentStyle = accent,
            codeUrl = codeUrl,
            setupScriptUrl = setupScriptUrl
        )
    }

    fun save(appPrefs: AppPrefs) {
        val arr = JSONArray()
        appPrefs.bots.take(AppDefaults.MAX_BOTS).forEach { b ->
            arr.put(botToJson(b))
        }
        prefs.edit()
            .putString("bots_json", arr.toString())
            .putString("default_bot_id", appPrefs.defaultBotId)
            .putString("theme_mode", appPrefs.themeMode.name)
            .putString("accent_style", appPrefs.accentStyle.name)
            .putString("code_url", appPrefs.codeUrl)
            .putString("setup_script_url", appPrefs.setupScriptUrl)
            .apply()
    }

    fun exportBotsJson(appPrefs: AppPrefs): String {
        val root = JSONObject()
        root.put("version", 2)
        root.put("defaultBotId", appPrefs.defaultBotId)
        val arr = JSONArray()
        appPrefs.bots.take(AppDefaults.MAX_BOTS).forEach { arr.put(botToJson(it)) }
        root.put("bots", arr)
        return root.toString(2)
    }

    fun importBotsJson(rawJson: String, existing: AppPrefs, replaceAll: Boolean): Result<AppPrefs> {
        return runCatching {
            val trimmed = rawJson.trim()
            val importedList = mutableListOf<BotConfig>()
            var importedDefault: String? = null

            if (trimmed.startsWith("[")) {
                importedList.addAll(parseBotsArray(trimmed))
            } else {
                val obj = JSONObject(trimmed)
                if (obj.has("bots")) {
                    importedDefault = obj.optString("defaultBotId", "")
                    val arr = obj.getJSONArray("bots")
                    for (i in 0 until arr.length()) {
                        importedList.add(jsonToBot(arr.getJSONObject(i), (i + 1).toString()))
                    }
                } else {
                    importedList.add(jsonToBot(obj, "1"))
                }
            }

            require(importedList.isNotEmpty()) { "No valid bot entries found in JSON." }

            val finalList = if (replaceAll) {
                importedList.take(AppDefaults.MAX_BOTS)
            } else {
                val merged = existing.bots.toMutableList()
                for (b in importedList) {
                    if (merged.size >= AppDefaults.MAX_BOTS) break
                    val nextId = ((merged.mapNotNull { it.id.toIntOrNull() }.maxOrNull() ?: 0) + 1).toString()
                    val existingIdx = merged.indexOfFirst { it.botToken == b.botToken && b.botToken.isNotBlank() }
                    if (existingIdx >= 0) {
                        merged[existingIdx] = b.copy(id = merged[existingIdx].id)
                    } else {
                        merged.add(b.copy(id = nextId))
                    }
                }
                merged.take(AppDefaults.MAX_BOTS)
            }

            val defId = when {
                !importedDefault.isNullOrBlank() && finalList.any { it.id == importedDefault } -> importedDefault
                finalList.any { it.id == existing.defaultBotId } -> existing.defaultBotId
                else -> finalList.first().id
            }
            existing.copy(bots = finalList, defaultBotId = defId)
        }
    }

    fun buildTermuxSyncJson(appPrefs: AppPrefs): String {
        val root = JSONObject()
        root.put("defaultBotId", appPrefs.defaultBotId)
        val arr = JSONArray()
        appPrefs.bots.take(AppDefaults.MAX_BOTS).forEach { b ->
            val obj = botToJson(b)
            obj.put("apiId", b.apiId.trim().toIntOrNull() ?: 0)
            arr.put(obj)
        }
        root.put("bots", arr)
        return root.toString()
    }

    private fun botToJson(b: BotConfig): JSONObject {
        return JSONObject().apply {
            put("id", b.id)
            put("name", b.name)
            put("apiId", b.apiId)
            put("apiHash", b.apiHash)
            put("botToken", b.botToken)
            put("targetChatId", b.targetChatId)
            put("backupChannelId", b.backupChannelId)
            put("backupChannelLink", b.backupChannelLink)
            put("powerMode", b.powerMode.wireValue)
            put("scheduleStart", b.scheduleStart)
            put("scheduleEnd", b.scheduleEnd)
            put("scheduleDays", JSONArray(b.scheduleDays.ifEmpty { listOf(AppDefaults.todayCode()) }))
            put("largeFileMode", b.largeFileMode.wireValue)
        }
    }

    private fun jsonToBot(obj: JSONObject, fallbackId: String): BotConfig {
        val pmWire = obj.optString("powerMode", PowerMode.AUTO_OFF_3M.wireValue)
        val pm = PowerMode.entries.firstOrNull { it.wireValue == pmWire } ?: PowerMode.AUTO_OFF_3M
        val lfWire = obj.optString("largeFileMode", LargeFileMode.SPLIT.wireValue)
        val lf = LargeFileMode.entries.firstOrNull { it.wireValue == lfWire } ?: LargeFileMode.SPLIT
        return BotConfig(
            id = obj.optString("id", fallbackId).ifBlank { fallbackId },
            name = obj.optString("name", "Bot $fallbackId").ifBlank { "Bot $fallbackId" },
            apiId = obj.opt("apiId")?.toString() ?: "",
            apiHash = obj.optString("apiHash", ""),
            botToken = obj.optString("botToken", ""),
            targetChatId = obj.optString("targetChatId", ""),
            backupChannelId = obj.optString("backupChannelId", ""),
            backupChannelLink = obj.optString("backupChannelLink", ""),
            powerMode = pm,
            scheduleStart = obj.optString("scheduleStart", "08:00 AM").ifBlank { "08:00 AM" },
            scheduleEnd = obj.optString("scheduleEnd", "11:00 PM").ifBlank { "11:00 PM" },
            scheduleDays = run {
                val dArr = obj.optJSONArray("scheduleDays")
                val list = if (dArr != null) (0 until dArr.length()).mapNotNull { dArr.optString(it).takeIf { s -> s.isNotBlank() } } else emptyList()
                list.ifEmpty { listOf(AppDefaults.todayCode()) }
            },
            largeFileMode = lf
        )
    }

    private fun parseBotsArray(raw: String): List<BotConfig> {
        return runCatching {
            val arr = JSONArray(raw)
            (0 until arr.length()).map { idx ->
                jsonToBot(arr.getJSONObject(idx), (idx + 1).toString())
            }
        }.getOrDefault(emptyList())
    }
}
