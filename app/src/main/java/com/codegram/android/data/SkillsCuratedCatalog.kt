package com.codegram.android.data

/**
 * Curated official open-source SKILL.md entries verified via api.github.com on 2026-12-28.
 * Zero bundled fake/mock placeholder skills — every entry fetches the real upstream source.
 */
data class CuratedSkillEntry(
    val id: String,
    val name: String,
    val description: String,
    val repoSlug: String,
    val license: String,
    val url: String
)

object CuratedOfficialSkills {
    val ALL: List<CuratedSkillEntry> = listOf(
        CuratedSkillEntry(
            id = "firebase-basics",
            name = "Firebase Basics",
            description = "Core setup & CLI workflow from firebase/agent-skills.",
            repoSlug = "firebase/agent-skills",
            license = "Apache-2.0",
            url = "https://github.com/firebase/agent-skills/blob/main/skills/firebase-basics/SKILL.md"
        ),
        CuratedSkillEntry(
            id = "firebase-crashlytics",
            name = "Firebase Crashlytics",
            description = "Crash reporting setup & triage guidance from firebase/agent-skills.",
            repoSlug = "firebase/agent-skills",
            license = "Apache-2.0",
            url = "https://github.com/firebase/agent-skills/blob/main/skills/firebase-crashlytics/SKILL.md"
        ),
        CuratedSkillEntry(
            id = "firebase-analytics",
            name = "Firebase Analytics",
            description = "Event tracking & analytics guidance from firebase/agent-skills.",
            repoSlug = "firebase/agent-skills",
            license = "Apache-2.0",
            url = "https://github.com/firebase/agent-skills/blob/main/skills/firebase-analytics/SKILL.md"
        ),
        CuratedSkillEntry(
            id = "brainstorming",
            name = "Brainstorming",
            description = "Structured design exploration from obra/superpowers.",
            repoSlug = "obra/superpowers",
            license = "MIT",
            url = "https://github.com/obra/superpowers/blob/main/skills/brainstorming/SKILL.md"
        ),
        CuratedSkillEntry(
            id = "systematic-debugging",
            name = "Systematic Debugging",
            description = "Root-cause-first debugging workflow from obra/superpowers.",
            repoSlug = "obra/superpowers",
            license = "MIT",
            url = "https://github.com/obra/superpowers/blob/main/skills/systematic-debugging/SKILL.md"
        ),
        CuratedSkillEntry(
            id = "test-driven-development",
            name = "Test-Driven Development",
            description = "Red-green-refactor cycle from obra/superpowers.",
            repoSlug = "obra/superpowers",
            license = "MIT",
            url = "https://github.com/obra/superpowers/blob/main/skills/test-driven-development/SKILL.md"
        ),
        CuratedSkillEntry(
            id = "coderabbit-review",
            name = "CodeRabbit Review",
            description = "Automated code review workflow from coderabbitai/skills.",
            repoSlug = "coderabbitai/skills",
            license = "MIT",
            url = "https://github.com/coderabbitai/skills/blob/main/skills/coderabbit-review/SKILL.md"
        ),
        CuratedSkillEntry(
            id = "coderabbit-secure",
            name = "CodeRabbit Secure",
            description = "Security-focused review checks from coderabbitai/skills.",
            repoSlug = "coderabbitai/skills",
            license = "MIT",
            url = "https://github.com/coderabbitai/skills/blob/main/skills/coderabbit-secure/SKILL.md"
        )
    )
}
