package com.linktovid.rapid

import java.time.LocalDate

enum class ThemeMode(val label: String) {
    AMOLED("AMOLED Black"),
    DARK("Dark"),
    LIGHT("Light"),
    SYSTEM("System")
}

enum class AccentStyle(val label: String) {
    RAPID_CYAN("Rapid Cyan"),
    INDIGO("Indigo"),
    EMERALD("Emerald"),
    ROSE("Rose"),
    AMBER("Amber"),
    DYNAMIC("Dynamic")
}

enum class PowerMode(val wireValue: String, val label: String, val subtitle: String) {
    AUTO_OFF_3M("AUTO_OFF_3M", "Auto-Off (3 min)", "Sleeps after 3 min idle to save battery"),
    SCHEDULED("SCHEDULED", "Scheduled On/Off", "Active only during your chosen AM/PM hours & days"),
    ALWAYS_ON("ALWAYS_ON", "Always On (24/7)", "Stays in lightweight sleep and wakes on any link")
}

enum class LargeFileMode(val wireValue: String, val label: String) {
    SPLIT("SPLIT", "Instant Lossless Split (2 Parts)"),
    COMPRESS("COMPRESS", "Compress to 1.9 GB")
}

enum class BotRunState {
    UNKNOWN,
    RUNNING,
    WATCHING,
    STOPPED
}

data class BotConfig(
    val id: String,
    val name: String,
    val apiId: String,
    val apiHash: String,
    val botToken: String,
    val targetChatId: String = "",
    val backupChannelId: String = "",
    val backupChannelLink: String = "",
    val powerMode: PowerMode = PowerMode.AUTO_OFF_3M,
    val scheduleStart: String = "08:00 AM",
    val scheduleEnd: String = "11:00 PM",
    val scheduleDays: List<String> = listOf(AppDefaults.todayCode()),
    val largeFileMode: LargeFileMode = LargeFileMode.SPLIT
)

data class AppPrefs(
    val bots: List<BotConfig>,
    val defaultBotId: String,
    val themeMode: ThemeMode,
    val accentStyle: AccentStyle,
    val codeUrl: String,
    val setupScriptUrl: String = AppDefaults.DEFAULT_SETUP_SCRIPT_URL
)

object AppDefaults {
    const val MAX_BOTS = 5
    const val DEFAULT_CODE_URL =
        "https://raw.githubusercontent.com/heetjada/linktovid/main/linktovid_bot.py"
    const val DEFAULT_SETUP_SCRIPT_URL =
        "https://raw.githubusercontent.com/heetjada/linktovid/main/setup_termux.sh"
    const val TERMUX_UNIVERSAL_APK_URL =
        "https://github.com/termux/termux-app/releases/download/v0.118.3/termux-app_v0.118.3+github-debug_universal.apk"
    const val TERMUX_RELEASES_URL =
        "https://github.com/termux/termux-app/releases"

    val ALL_DAYS = listOf(
        "MON" to "Mon",
        "TUE" to "Tue",
        "WED" to "Wed",
        "THU" to "Thu",
        "FRI" to "Fri",
        "SAT" to "Sat",
        "SUN" to "Sun"
    )

    fun todayCode(): String = LocalDate.now().dayOfWeek.name.take(3)

    val FIRST_BOT = BotConfig(
        id = "1",
        name = "Linktovid (@heetjada_bot)",
        apiId = "33243174",
        apiHash = "140968e2acab6488b3b4f9f42d74e2bc",
        botToken = "9298522690:AAFLX3vgdJuRXqBcQJW5m_aTVs1Zu98KplU",
        targetChatId = "5407085051",
        backupChannelId = "-1005856573940",
        backupChannelLink = "https://t.me/+0shfj5Rk8vVjYWVl",
        powerMode = PowerMode.AUTO_OFF_3M,
        scheduleStart = "08:00 AM",
        scheduleEnd = "11:00 PM",
        scheduleDays = listOf(todayCode()),
        largeFileMode = LargeFileMode.SPLIT
    )
}
