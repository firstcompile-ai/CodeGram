package com.codegram.android

import com.codegram.android.runtime.JarvisLiveProtocol
import com.codegram.android.runtime.ScreenVisionEngine
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class ScreenVisionEngineTest {

    @Test
    fun enforcesOneFpsThrottleCap() {
        assertTrue(ScreenVisionEngine.shouldEmitFrame(lastEmitMs = 0L, nowMs = 500L))
        assertFalse(ScreenVisionEngine.shouldEmitFrame(lastEmitMs = 1_000L, nowMs = 1_400L))
        assertFalse(ScreenVisionEngine.shouldEmitFrame(lastEmitMs = 1_000L, nowMs = 1_999L))
        assertTrue(ScreenVisionEngine.shouldEmitFrame(lastEmitMs = 1_000L, nowMs = 2_000L))
        assertTrue(ScreenVisionEngine.shouldEmitFrame(lastEmitMs = 1_000L, nowMs = 3_500L))
    }

    @Test
    fun downscalesWidthToMax720PreservingAspectAndEvenDimensions() {
        val (w1, h1) = ScreenVisionEngine.computeDownscaledSize(1080, 2400)
        assertEquals(720, w1)
        assertEquals(1600, h1)
        assertTrue(w1 % 2 == 0 && h1 % 2 == 0)

        // Never upscales smaller images
        val (w2, h2) = ScreenVisionEngine.computeDownscaledSize(541, 961)
        assertEquals(540, w2)
        assertEquals(960, h2)

        assertEquals(65, ScreenVisionEngine.JPEG_QUALITY)
        assertEquals(1_000L, ScreenVisionEngine.FRAME_INTERVAL_MS)
    }

    @Test
    fun staticFrameHashSkipIgnoresUnchangedAndAllowsForcedSingleFrame() {
        val a = IntArray(64) { if (it < 32) 12 else 220 }
        val same = IntArray(64) { if (it < 32) 13 else 219 }
        val changed = IntArray(64) { if (it % 2 == 0) 20 else 230 }

        val ha = ScreenVisionEngine.computePixelHash(a)
        val hs = ScreenVisionEngine.computePixelHash(same)
        val hc = ScreenVisionEngine.computePixelHash(changed)

        assertTrue(ScreenVisionEngine.hasFrameChanged(null, ha))
        assertFalse(ScreenVisionEngine.hasFrameChanged(ha, hs))
        assertTrue(ScreenVisionEngine.hasFrameChanged(ha, hs, force = true))
        assertTrue(ScreenVisionEngine.hasFrameChanged(ha, hc))
    }

    @Test
    fun stateTransitionsAlwaysClearRedPrivacyDotOnStopErrorOrDisconnect() {
        val engine = ScreenVisionEngine()
        assertFalse(engine.isPrivacyDotVisible())
        assertEquals(ScreenVisionEngine.Mode.IDLE, engine.current().mode)

        engine.onRequestConsent()
        assertFalse(engine.isPrivacyDotVisible())
        assertEquals(ScreenVisionEngine.Mode.REQUESTING_CONSENT, engine.current().mode)

        engine.onProjectionStarted()
        assertTrue(engine.isPrivacyDotVisible())
        assertEquals(ScreenVisionEngine.Mode.ACTIVE_PROJECTION, engine.current().mode)

        engine.onFrameSent()
        engine.onFrameSkipped()
        assertEquals(1L, engine.current().framesSent)
        assertEquals(1L, engine.current().framesSkipped)

        engine.onStopped()
        assertFalse("Privacy dot MUST turn off on stop", engine.isPrivacyDotVisible())
        assertEquals(ScreenVisionEngine.Mode.STOPPED, engine.current().mode)

        engine.onPixelCopyStarted()
        assertTrue(engine.isPrivacyDotVisible())
        engine.onError("projection revoked")
        assertFalse("Privacy dot MUST turn off on error", engine.isPrivacyDotVisible())
        assertEquals(ScreenVisionEngine.Mode.ERROR, engine.current().mode)

        engine.onProjectionStarted()
        assertTrue(engine.isPrivacyDotVisible())
        engine.onDisconnected()
        assertFalse("Privacy dot MUST turn off on disconnect", engine.isPrivacyDotVisible())
        assertEquals(ScreenVisionEngine.Mode.IDLE, engine.current().mode)
    }

    @Test
    fun mediaChunksVideoPayloadUsesJpegMimeType() {
        val json = JSONObject(JarvisLiveProtocol.buildRealtimeVideoMessage("dGVzdA=="))
        val mediaChunks = json.getJSONObject("realtimeInput").getJSONArray("mediaChunks")
        assertEquals(1, mediaChunks.length())
        assertEquals("image/jpeg", mediaChunks.getJSONObject(0).getString("mimeType"))
        assertEquals("dGVzdA==", mediaChunks.getJSONObject(0).getString("data"))
    }
}
