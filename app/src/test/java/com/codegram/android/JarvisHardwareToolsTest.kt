package com.codegram.android

import com.codegram.android.runtime.JarvisHardwarePolicy
import com.codegram.android.runtime.JarvisLiveProtocol
import com.codegram.android.runtime.JarvisToolRegistry
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class JarvisHardwareToolsTest {

    @Test
    fun gatewayToolIsRegisteredInAllAndCoreToolsWithContract() {
        assertTrue(JarvisLiveProtocol.TOOL_DEVICE_CONTROL_GATEWAY in JarvisLiveProtocol.ALL_TOOL_NAMES)
        assertTrue(JarvisLiveProtocol.TOOL_DEVICE_CONTROL_GATEWAY in JarvisLiveProtocol.CORE_TOOL_NAMES)
        assertEquals(36, JarvisLiveProtocol.ALL_TOOL_NAMES.size)
        val spec = JarvisToolRegistry.specFor(JarvisLiveProtocol.TOOL_DEVICE_CONTROL_GATEWAY)
        assertNotNull(spec)
        assertEquals(listOf("action"), spec!!.inputs)
        assertEquals(false, spec.requiresConfirmation)
    }

    @Test
    fun policyNormalizesActionsAndDirectAliasesCleanly() {
        assertEquals(19, JarvisHardwarePolicy.SUPPORTED_ACTIONS.size)
        assertEquals("set_torch", JarvisHardwarePolicy.normalizeAction("flashlight"))
        assertEquals("set_torch", JarvisHardwarePolicy.resolveAliasAction("toggle_flashlight"))
        assertEquals("get_time", JarvisHardwarePolicy.normalizeAction("clock"))
        assertEquals("get_network_info", JarvisHardwarePolicy.normalizeAction("internet"))
        assertEquals("set_volume", JarvisHardwarePolicy.resolveAliasAction("set_stream_volume"))
        assertEquals("mute_vibrate", JarvisHardwarePolicy.normalizeAction("silent"))
        assertEquals("get_wifi_status", JarvisHardwarePolicy.normalizeAction("wi-fi"))
        assertEquals("get_bluetooth_status", JarvisHardwarePolicy.normalizeAction("bt"))
        assertEquals("get_dnd_status", JarvisHardwarePolicy.normalizeAction("do_not_disturb"))
        assertEquals("open_settings_panel", JarvisHardwarePolicy.resolveAliasAction("open_system_settings_panel"))
        assertEquals("audio_routing_info", JarvisHardwarePolicy.resolveAliasAction("audio_routing_and_bt_info"))
        assertNull(JarvisHardwarePolicy.normalizeAction("delete_everything"))
        assertNull(JarvisHardwarePolicy.resolveAliasAction("send_to_agy"))
    }

    @Test
    fun volumeBrightnessToggleAndPanelConversionsAreExactAndClamped() {
        assertEquals(0, JarvisHardwarePolicy.percentToStreamIndex(-10, 15))
        assertEquals(8, JarvisHardwarePolicy.percentToStreamIndex(50, 15))
        assertEquals(15, JarvisHardwarePolicy.percentToStreamIndex(140, 15))
        assertEquals(53, JarvisHardwarePolicy.streamIndexToPercent(8, 15))

        assertEquals(1, JarvisHardwarePolicy.percentToBrightnessByte(0))
        assertEquals(128, JarvisHardwarePolicy.percentToBrightnessByte(50))
        assertEquals(255, JarvisHardwarePolicy.percentToBrightnessByte(100))
        assertEquals(50, JarvisHardwarePolicy.brightnessByteToPercent(128))

        assertEquals(true, JarvisHardwarePolicy.parseBooleanToggle("on"))
        assertEquals(true, JarvisHardwarePolicy.parseBooleanToggle("chalu"))
        assertEquals(false, JarvisHardwarePolicy.parseBooleanToggle("off"))
        assertEquals(false, JarvisHardwarePolicy.parseBooleanToggle("band"))
        assertNull(JarvisHardwarePolicy.parseBooleanToggle("maybe"))

        assertEquals(70, JarvisHardwarePolicy.parsePercent("70%"))
        assertEquals(100, JarvisHardwarePolicy.parsePercent("150"))
        assertNull(JarvisHardwarePolicy.parsePercent("louder"))

        assertEquals("ring", JarvisHardwarePolicy.resolveStreamKey("ringtone"))
        assertEquals("alarm", JarvisHardwarePolicy.resolveStreamKey("alarms"))
        assertEquals("notification", JarvisHardwarePolicy.resolveStreamKey("notif"))
        assertEquals("call", JarvisHardwarePolicy.resolveStreamKey("voice_call"))
        assertEquals("media", JarvisHardwarePolicy.resolveStreamKey(null))

        assertEquals("wifi", JarvisHardwarePolicy.resolveSettingsPanelKey("wi-fi"))
        assertEquals("dnd", JarvisHardwarePolicy.resolveSettingsPanelKey("do_not_disturb"))
        assertEquals("overlay", JarvisHardwarePolicy.resolveSettingsPanelKey("draw_over_apps"))
        assertEquals("settings", JarvisHardwarePolicy.resolveSettingsPanelKey("unknown_panel"))
    }
}
