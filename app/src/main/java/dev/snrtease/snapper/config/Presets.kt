package dev.snrtease.snapper.config

data class RulePreset(
    val id: String,
    val title: String,
    val packages: Set<String> = emptySet(),
    val domains: Set<String> = emptySet(),
)

object Presets {
    val YOUTUBE = RulePreset(
        id = "youtube",
        title = "YouTube",
        packages = setOf("com.google.android.youtube"),
        domains = setOf(
            "youtube.com",
            "googlevideo.com",
            "ytimg.com",
            "ggpht.com",
        ),
    )

    val BRAWL_STARS = RulePreset(
        id = "brawl_stars",
        title = "Brawl Stars",
        packages = setOf("com.supercell.brawlstars"),
    )

    val ALL: List<RulePreset> = listOf(YOUTUBE, BRAWL_STARS)

    fun findById(id: String): RulePreset? = ALL.firstOrNull { it.id == id }
}
