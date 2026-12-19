package com.linktovid.app

enum class ThemeMode(val label: String) {
    AMOLED("AMOLED Black"),
    DARK("Dark"),
    LIGHT("Light"),
    SYSTEM("System")
}

enum class AccentStyle(val label: String) {
    INDIGO("Indigo"),
    EMERALD("Emerald"),
    ROSE("Rose"),
    AMBER("Amber"),
    TEAL("Teal"),
    DYNAMIC("Dynamic")
}

data class BotConfig(
    val id: String,
    val name: String,
    val apiId: String,
    val apiHash: String,
    val botToken: String,
    val targetChatId: String = "",
    val backupChannelId: String = "",
    val backupChannelLink: String = ""
)

data class AppPrefs(
    val bots: List<BotConfig>,
    val defaultBotId: String,
    val themeMode: ThemeMode,
    val accentStyle: AccentStyle
)

object AppDefaults {
    const val MAX_BOTS = 5
    val FIRST_BOT = BotConfig(
        id = "1",
        name = "Linktovid (@heetjada_bot)",
        apiId = "33243174",
        apiHash = "140968e2acab6488b3b4f9f42d74e2bc",
        botToken = "9298522690:AAFLX3vgdJuRXqBcQJW5m_aTVs1Zu98KplU",
        targetChatId = "5407085051",
        backupChannelId = "-1005856573940",
        backupChannelLink = "https://t.me/+0shfj5Rk8vVjYWVl"
    )
}
