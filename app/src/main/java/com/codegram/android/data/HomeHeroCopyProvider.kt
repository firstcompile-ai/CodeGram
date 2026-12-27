package com.codegram.android.data

import kotlin.random.Random

data class HomeHeroCopy(
    val headline: String,
    val subtitle: String
)

/**
 * Curated rotating hero headlines & subtitles for CodeGram's Gemini-style
 * left-aligned Home screen (separate pools for Chat vs Task modes).
 */
object HomeHeroCopyProvider {
    val CHAT_PAIRS: List<HomeHeroCopy> = listOf(
        HomeHeroCopy(
            headline = "Where should we start?",
            subtitle = "Ideas, docs, HTML previews, and everyday answers."
        ),
        HomeHeroCopy(
            headline = "What's on your mind today?",
            subtitle = "Ask anything, draft files, or explore concepts cleanly."
        ),
        HomeHeroCopy(
            headline = "Ready when you are.",
            subtitle = "Fast answers, visual previews, and clear thinking."
        ),
        HomeHeroCopy(
            headline = "Let's figure it out.",
            subtitle = "From quick questions to structured PDFs and notes."
        ),
        HomeHeroCopy(
            headline = "What can I help with?",
            subtitle = "Clear answers, code explanations, and instant drafts."
        )
    )

    val TASK_PAIRS: List<HomeHeroCopy> = listOf(
        HomeHeroCopy(
            headline = "What are we shipping today?",
            subtitle = "Full-stack builds, GitHub CI monitoring, and APK delivery."
        ),
        HomeHeroCopy(
            headline = "Ready to build something real?",
            subtitle = "Plan, code, push to GitHub, and watch live builds."
        ),
        HomeHeroCopy(
            headline = "Let's turn an idea into an APK.",
            subtitle = "Isolated workspaces, live CI logs, and auto-fix builds."
        ),
        HomeHeroCopy(
            headline = "What should we build next?",
            subtitle = "Android apps, websites, and automated GitHub workflows."
        ),
        HomeHeroCopy(
            headline = "Time to build.",
            subtitle = "Real repositories, real commits, and ready-to-install builds."
        )
    )

    fun pairsFor(mode: SessionMode): List<HomeHeroCopy> =
        if (mode == SessionMode.CHAT) CHAT_PAIRS else TASK_PAIRS

    /**
     * Picks a fresh index for [mode] without repeating [previousIndex] back-to-back.
     */
    fun pickNext(
        mode: SessionMode,
        previousIndex: Int? = null,
        random: Random = Random.Default
    ): Pair<Int, HomeHeroCopy> {
        val pool = pairsFor(mode)
        if (pool.size <= 1) return 0 to pool.first()
        val candidates = pool.indices.filter { it != previousIndex }
        val chosenIdx = candidates[random.nextInt(candidates.size)]
        return chosenIdx to pool[chosenIdx]
    }
}
