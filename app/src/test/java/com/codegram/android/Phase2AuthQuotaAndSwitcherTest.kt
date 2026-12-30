package com.codegram.android

import com.codegram.android.data.AgyQuotaBucket
import com.codegram.android.data.AgyQuotaCacheByAccount
import com.codegram.android.data.AgyQuotaSnapshot
import com.codegram.android.data.AgyQuotaSource
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File

class Phase2AuthQuotaAndSwitcherTest {

    private fun sampleSnapshot(weeklyPct: Int, fiveHourPct: Int, fetchedAtMs: Long) = AgyQuotaSnapshot(
        groupName = "Gemini Models",
        weekly = AgyQuotaBucket("w", "Weekly", "weekly", weeklyPct / 100.0, weeklyPct, "2026-12-31T00:00:00Z"),
        fiveHour = AgyQuotaBucket("5h", "5-Hour", "5h", fiveHourPct / 100.0, fiveHourPct, "2026-12-30T10:00:00Z"),
        fetchedAtMs = fetchedAtMs,
        source = AgyQuotaSource.LIVE
    )

    private fun resolveSource(relPath: String): File {
        val direct = File("src/main/java/$relPath")
        if (direct.exists()) return direct
        return File("app/src/main/java/$relPath")
    }

    @Test
    fun perAccountQuotaCache_roundTripsRemovesPrunesAndBoundsAtTwenty() {
        var json = ""
        json = AgyQuotaCacheByAccount.upsert(json, "acct_1", sampleSnapshot(82, 95, 1_000L))
        json = AgyQuotaCacheByAccount.upsert(json, "acct_2", sampleSnapshot(34, 18, 2_000L))
        val map = AgyQuotaCacheByAccount.deserializeMap(json)
        assertEquals(2, map.size)
        assertEquals(82, map["acct_1"]?.weekly?.remainingPercent)
        assertEquals(95, map["acct_1"]?.fiveHour?.remainingPercent)
        assertEquals(AgyQuotaSource.CACHED, map["acct_1"]?.source)
        assertEquals(34, map["acct_2"]?.weekly?.remainingPercent)
        assertEquals(18, map["acct_2"]?.fiveHour?.remainingPercent)
        assertEquals("W 82% \u00B7 5h 95%", AgyQuotaCacheByAccount.formatCompactChipLabel(map["acct_1"]!!))

        // Removing 1 account preserves others
        val afterRemove = AgyQuotaCacheByAccount.remove(json, "acct_1")
        val afterRemoveMap = AgyQuotaCacheByAccount.deserializeMap(afterRemove)
        assertFalse(afterRemoveMap.containsKey("acct_1"))
        assertTrue(afterRemoveMap.containsKey("acct_2"))

        // Pruning drops orphaned entries
        val pruned = AgyQuotaCacheByAccount.prune(json, setOf("acct_1"))
        assertEquals(setOf("acct_1"), AgyQuotaCacheByAccount.deserializeMap(pruned).keys)

        // Bound at MAX_CACHED_ACCOUNTS (keeps newest)
        var crowded = ""
        for (i in 1..25) {
            crowded = AgyQuotaCacheByAccount.upsert(crowded, "acct_$i", sampleSnapshot(50, 50, i.toLong()))
        }
        val bounded = AgyQuotaCacheByAccount.deserializeMap(crowded)
        assertEquals(AgyQuotaCacheByAccount.MAX_CACHED_ACCOUNTS, bounded.size)
        assertFalse(bounded.containsKey("acct_1"))
        assertTrue(bounded.containsKey("acct_25"))

        // Invalid JSON fails safely
        assertTrue(AgyQuotaCacheByAccount.deserializeMap("{broken").isEmpty())
    }

    @Test
    fun quickSwitcherAndReauthContracts_useIconOnlySvgButtons() {
        val phase4Src = resolveSource("com/codegram/android/ui/settings/Phase4SettingsScreens.kt").readText()
        assertTrue(phase4Src.contains("fun QuickAccountSwitcherSheet("))
        assertTrue(phase4Src.contains("AgyQuotaCacheByAccount.formatCompactChipLabel"))
        assertTrue(phase4Src.contains("AccountSwitchGuard.shouldWarnBeforeSwitch(isTurnRunning)"))
        assertTrue(phase4Src.contains("R.drawable.ic_person_add"))
        assertTrue(phase4Src.contains("R.drawable.ic_settings"))
        assertTrue(phase4Src.contains("R.drawable.ic_refresh"))
        assertTrue(phase4Src.contains("R.drawable.ic_swap_horiz"))

        val authSrc = resolveSource("com/codegram/android/ui/settings/WorkspaceSubScreens.kt").readText()
        assertTrue(authSrc.contains("savedQuotasByAccount"))
        assertTrue(authSrc.contains("Re-authenticate \${account.displayTitle}"))
        assertTrue(authSrc.contains("AgyQuotaCacheByAccount.formatCompactChipLabel"))
    }
}
