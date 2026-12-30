package com.codegram.android

import com.codegram.android.runtime.JarvisDirectToolRouter
import com.codegram.android.runtime.JarvisFastPathAction
import com.codegram.android.runtime.JarvisFastPathRouter
import com.codegram.android.runtime.JarvisLiveProtocol
import com.codegram.android.runtime.JarvisSystemStatsParser
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class JarvisDirectSystemStatsTest {

    @Test
    fun systemStatsAndAliasesDispatchDirectlyWithoutCallingDelegation() = runBlocking {
        var nativeCalls = 0
        var agyCalls = 0
        val fakeStats = mapOf<String, Any?>("ok" to true, "batteryPercent" to 82, "source" to "direct_android_native")

        val res1 = JarvisDirectToolRouter.executeSystemStatsOrDelegate(
            toolName = JarvisLiveProtocol.TOOL_GET_SYSTEM_STATS,
            args = emptyMap(),
            nativeStatsProvider = { nativeCalls++; fakeStats },
            delegateToAgy = { agyCalls++; mapOf("ok" to false) }
        )
        assertEquals(true, res1["ok"])
        assertEquals(1, nativeCalls)
        assertEquals(0, agyCalls)

        val res2 = JarvisDirectToolRouter.executeSystemStatsOrDelegate(
            toolName = "get_device_info",
            args = emptyMap(),
            nativeStatsProvider = { nativeCalls++; fakeStats },
            delegateToAgy = { agyCalls++; mapOf("ok" to false) }
        )
        assertEquals(true, res2["ok"])
        assertEquals(2, nativeCalls)
        assertEquals(0, agyCalls)

        // Accidental send_to_agy delegation of pure device-info question is intercepted locally!
        val res3 = JarvisDirectToolRouter.executeSystemStatsOrDelegate(
            toolName = JarvisLiveProtocol.TOOL_SEND_TO_AGY,
            args = mapOf("prompt" to "mere phone ki device info battery RAM storage batao"),
            nativeStatsProvider = { nativeCalls++; fakeStats },
            delegateToAgy = { agyCalls++; mapOf("ok" to false) }
        )
        assertEquals("direct_android_native", res3["source"])
        assertEquals(3, nativeCalls)
        assertEquals(0, agyCalls)

        // Real coding request referencing "battery" MUST still delegate to agy!
        val res4 = JarvisDirectToolRouter.executeSystemStatsOrDelegate(
            toolName = JarvisLiveProtocol.TOOL_SEND_TO_AGY,
            args = mapOf("prompt" to "fix the battery status UI card in Compose"),
            nativeStatsProvider = { nativeCalls++; fakeStats },
            delegateToAgy = { agyCalls++; mapOf("ok" to true, "delegated" to true) }
        )
        assertEquals(true, res4["delegated"])
        assertEquals(3, nativeCalls)
        assertEquals(1, agyCalls)
    }

    @Test
    fun memInfoAndLoadAvgParsersHandleMissingPartialAndBlockedFilesSafely() {
        assertNull(JarvisSystemStatsParser.parseMemInfoSwapMb(""))
        assertNull(JarvisSystemStatsParser.parseMemInfoSwapMb("MemTotal: 4096 kB\n"))
        assertNull(JarvisSystemStatsParser.parseMemInfoSwapMb("SwapTotal: 2048 kB\n"))
        assertNull(JarvisSystemStatsParser.parseMemInfoSwapMb("Permission denied"))
        assertEquals(2048L to 512L, JarvisSystemStatsParser.parseMemInfoSwapMb("SwapTotal: 2097152 kB\nSwapFree: 524288 kB\n"))

        assertNull(JarvisSystemStatsParser.parseLoadAvg(""))
        assertNull(JarvisSystemStatsParser.parseLoadAvg("Permission denied"))
        assertNull(JarvisSystemStatsParser.parseLoadAvg("1.23 2.34"))
        assertEquals("1.23, 0.98, 0.77", JarvisSystemStatsParser.parseLoadAvg("1.23 0.98 0.77 2/412 12345\n"))

        assertEquals("AC", JarvisSystemStatsParser.formatPluggedType(1))
        assertEquals("USB", JarvisSystemStatsParser.formatPluggedType(2))
        assertEquals("Wireless", JarvisSystemStatsParser.formatPluggedType(4))
        assertEquals("Battery", JarvisSystemStatsParser.formatPluggedType(0))
    }

    @Test
    fun responseMapPreservesValidFieldsWhenThermalSwapAndLoadAvgFail() {
        val res = JarvisSystemStatsParser.buildResponseMap(
            batteryPercent = 76,
            isCharging = true,
            pluggedType = "USB",
            batteryTempC = 34.5,
            voltageMv = 4120,
            ramTotalMb = 8192L,
            ramAvailableMb = 3072L,
            isLowMemory = false,
            swapMb = null,
            storageTotalBytes = 128L * 1024L * 1024L * 1024L,
            storageFreeBytes = 40L * 1024L * 1024L * 1024L,
            manufacturer = "OnePlus",
            model = "CPH2581",
            androidVersion = "14",
            sdkInt = 34,
            supportedAbis = listOf("arm64-v8a"),
            thermalStatus = null,
            loadAvg = null
        )
        assertEquals(true, res["ok"])
        assertEquals("direct_android_native", res["source"])
        assertEquals(76, res["batteryPercent"])
        assertEquals("76%", res["battery"])
        assertEquals(true, res["isCharging"])
        assertEquals("USB", res["pluggedType"])
        assertEquals(34.5, res["batteryTempC"])
        assertEquals(4120, res["voltageMv"])
        assertEquals(5120L, res["ramUsedMb"])
        assertEquals(62, res["ramUsedPercent"])
        assertEquals(false, res["isLowMemory"])
        assertEquals(88.0, res["storageUsedGb"])
        assertEquals(40.0, res["storageFreeGb"])
        assertEquals(128.0, res["storageTotalGb"])
        assertEquals("OnePlus", res["manufacturer"])
        assertEquals("CPH2581", res["model"])
        assertEquals("14", res["androidVersion"])
        assertEquals(34, res["sdkInt"])
        assertEquals("arm64-v8a", res["supportedAbis"])
        // Blocked / restricted fields stay honestly "unavailable"
        assertEquals("unavailable", res["thermalStatus"])
        assertEquals("unavailable", res["swap_zram"])
        assertEquals("unavailable", res["loadAvg"])
    }

    @Test
    fun fastPathRoutesDeviceInfoQueriesButSkipsCodingRequests() {
        assertEquals(JarvisFastPathAction.SystemStats, JarvisFastPathRouter.route("device info batao"))
        assertEquals(JarvisFastPathAction.SystemStats, JarvisFastPathRouter.route("phone ki jankari do"))
        assertEquals(JarvisFastPathAction.SystemStats, JarvisFastPathRouter.route("battery kitni hai"))
        assertEquals(JarvisFastPathAction.SystemStats, JarvisFastPathRouter.route("android version kya hai"))
        assertEquals(JarvisFastPathAction.SystemStats, JarvisFastPathRouter.route("डिवाइस जानकारी बताओ"))
        assertFalse(JarvisDirectToolRouter.isPureSystemStatsQuery("edit the storage manager class"))
        assertTrue(JarvisDirectToolRouter.isPureSystemStatsQuery("RAM aur storage kitna free hai"))
    }
}
