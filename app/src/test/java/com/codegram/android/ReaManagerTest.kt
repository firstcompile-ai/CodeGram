package com.codegram.android

import com.codegram.android.data.ReaGroupState
import com.codegram.android.data.ReaInstallStatus
import com.codegram.android.data.ReaLogic
import com.codegram.android.data.ReaToolGroup
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class ReaManagerTest {

    @Test
    fun parsesDynamicStatusOutputAndAdvertisesOnlyInstalledGroupsInTaskMode() {
        val output = """
            REA_GROUP:apk_core|INSTALLED|jadx 1.5.1 / apktool 2.11.0|jadx=1.5.1, apktool=2.11.0, aapt2=/usr/bin/aapt2
            REA_GROUP:cross_platform|NOT_INSTALLED||Helpers not installed
            REA_GROUP:native_bin|INSTALLED|GNU readelf (GNU Binutils) 2.42|readelf, objdump, nm, strings ready
        """.trimIndent()
        val parsed = ReaLogic.parseStatusOutput(output)
        assertEquals(ReaInstallStatus.INSTALLED, parsed[ReaToolGroup.APK_CORE]?.status)
        assertEquals("jadx 1.5.1 / apktool 2.11.0", parsed[ReaToolGroup.APK_CORE]?.detectedVersion)
        assertEquals(ReaInstallStatus.NOT_INSTALLED, parsed[ReaToolGroup.CROSS_PLATFORM]?.status)
        assertEquals(ReaInstallStatus.INSTALLED, parsed[ReaToolGroup.NATIVE_BIN]?.status)

        val merged = ReaLogic.mergeStates(ReaLogic.defaultStates(), parsed)
        val promptSection = ReaLogic.buildTaskPromptSection(merged)
        assertTrue(promptSection.contains("jadx"))
        assertTrue(promptSection.contains("readelf"))
        assertFalse(promptSection.contains("codegram-rea-rn-inspect"))

        // Empty when nothing is installed
        assertEquals("", ReaLogic.buildTaskPromptSection(ReaLogic.defaultStates()))

        // Persistence round-trip
        val decoded = ReaLogic.decodeStatesJson(ReaLogic.encodeStatesJson(merged))
        assertEquals(ReaInstallStatus.INSTALLED, decoded.first { it.group == ReaToolGroup.APK_CORE }.status)
        assertEquals(ReaInstallStatus.NOT_INSTALLED, decoded.first { it.group == ReaToolGroup.CROSS_PLATFORM }.status)

        // Allowlisted command builder
        assertEquals("bash /usr/local/bin/rea-setup.sh status", ReaLogic.buildSetupCommand("status").getOrThrow())
        assertEquals("bash /usr/local/bin/rea-setup.sh install apk_core", ReaLogic.buildSetupCommand("install", ReaToolGroup.APK_CORE).getOrThrow())
        assertTrue(ReaLogic.buildSetupCommand("rm -rf /", ReaToolGroup.APK_CORE).isFailure)
        assertTrue(ReaLogic.buildSetupCommand("install", null).isFailure)
    }
}
