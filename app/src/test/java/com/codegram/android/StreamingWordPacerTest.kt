package com.codegram.android

import com.codegram.android.data.RevealUnitKind
import com.codegram.android.data.StreamRevealMode
import com.codegram.android.data.StreamingMemoryMarkerFilter
import com.codegram.android.data.StreamingTitleMarkerFilter
import com.codegram.android.data.StreamingWordPacer
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File

class StreamingWordPacerTest {

    private fun resolveSource(relPath: String): File {
        val candidates = listOf(
            File("src/main/$relPath"),
            File("app/src/main/$relPath")
        )
        return candidates.firstOrNull { it.isFile }
            ?: error("Source file not found: $relPath (cwd=${File(".").absolutePath})")
    }

    @Test
    fun splitUnits_preservesExactText_handlesHeadingsInlineCodeFencesAndTables() {
        val sample = """
            # Quick Setup Guide
            Use `npm install` and run the app.

            ```kotlin
            fun greet() = "hi"
            println(greet())
            ```

            | Option | Value |
            | --- | --- |
            | Fast | Yes |
        """.trimIndent()

        val units = StreamingWordPacer.splitUnits(sample)
        val reconstructed = units.joinToString("") { sample.substring(it.startOffset, it.endOffset) }
        assertEquals(sample, reconstructed)

        var cursor = 0
        units.forEach { u ->
            assertEquals(cursor, u.startOffset)
            assertTrue(u.endOffset > u.startOffset)
            cursor = u.endOffset
        }
        assertEquals(sample.length, cursor)

        // Calm reference timings requested for clearly visible live word-by-word reveal
        val headingUnits = units.filter { it.kind == RevealUnitKind.HEADING_WORD }
        assertTrue(headingUnits.isNotEmpty())
        assertEquals(62L, StreamingWordPacer.baseDelayMs(RevealUnitKind.WORD))
        assertEquals(130L, StreamingWordPacer.baseDelayMs(RevealUnitKind.HEADING_WORD))
        assertEquals(95L, StreamingWordPacer.baseDelayMs(RevealUnitKind.LINE_BREAK))
        assertEquals(300L, StreamingWordPacer.FADE_DURATION_MS)
        assertEquals(4f, StreamingWordPacer.GLIDE_OFFSET_DP, 0.0001f)

        val inlineCode = units.filter { it.kind == RevealUnitKind.INLINE_CODE }
        assertEquals(1, inlineCode.size)
        assertTrue(sample.substring(inlineCode[0].startOffset, inlineCode[0].endOffset).contains("`npm install`"))

        val codeLines = units.filter { it.kind == RevealUnitKind.CODE_BLOCK_LINE }
        assertEquals(4, codeLines.size)

        val tableRows = units.filter { it.kind == RevealUnitKind.TABLE_ROW }
        assertEquals(3, tableRows.size)
    }

    @Test
    fun splitUnits_preservesDevanagariHindiCombiningMarksAndGraphemes() {
        val hindi = "नमस्ते कोडग्राम! ऑथेंटिकेशन सेटअप पूरा हुआ और परीक्षण सफल रहा।"
        val units = StreamingWordPacer.splitUnits(hindi)
        val rebuilt = units.joinToString("") { hindi.substring(it.startOffset, it.endOffset) }
        assertEquals(hindi, rebuilt)

        units.forEach { u ->
            assertEquals(u.endOffset, StreamingWordPacer.clampToGraphemeBoundary(hindi, u.endOffset))
            val slice = hindi.substring(u.startOffset, u.endOffset)
            val trimmed = slice.trim()
            if (trimmed.isNotEmpty()) {
                val firstCp = trimmed.codePointAt(0)
                val firstType = Character.getType(firstCp)
                assertFalse(
                    "Unit started with dangling combining mark: '$slice'",
                    firstType == Character.NON_SPACING_MARK.toInt() ||
                        firstType == Character.COMBINING_SPACING_MARK.toInt()
                )
            }
        }
    }

    @Test
    fun calmPacing_neverDumpsOnTurnDoneAndFloorsCatchUpAt38msSingleWord() {
        val normalWord = StreamingWordPacer.pacingFor(RevealUnitKind.WORD, remainingUnits = 20, isDrainingOnDone = false)
        assertEquals(62L, normalWord.delayMs)
        assertEquals(1, normalWord.batchCount)

        val normalHeading = StreamingWordPacer.pacingFor(RevealUnitKind.HEADING_WORD, remainingUnits = 50, isDrainingOnDone = false)
        assertEquals(130L, normalHeading.delayMs)
        assertEquals(1, normalHeading.batchCount)

        val normalBreak = StreamingWordPacer.pacingFor(RevealUnitKind.LINE_BREAK, remainingUnits = 120, isDrainingOnDone = false)
        assertEquals(95L, normalBreak.delayMs)
        assertEquals(1, normalBreak.batchCount)

        // TurnDone with a buffered burst MUST continue revealing calmly 1 unit at a time (NO instant dump!)
        val drainBurst = StreamingWordPacer.pacingFor(RevealUnitKind.WORD, remainingUnits = 60, isDrainingOnDone = true)
        assertEquals(62L, drainBurst.delayMs)
        assertEquals(1, drainBurst.batchCount)

        // Massive backlog (> 120 units): gentle mild speedup, strictly floored >= 38ms, still 1 unit/tick
        val hugeWord = StreamingWordPacer.pacingFor(RevealUnitKind.WORD, remainingUnits = 250, isDrainingOnDone = true)
        assertTrue("Expected delay >= 38ms, got ${hugeWord.delayMs}", hugeWord.delayMs >= 38L)
        assertTrue("Expected mild speedup < 62ms, got ${hugeWord.delayMs}", hugeWord.delayMs < 62L)
        assertEquals(1, hugeWord.batchCount)

        val hugeCode = StreamingWordPacer.pacingFor(RevealUnitKind.CODE_BLOCK_LINE, remainingUnits = 250, isDrainingOnDone = false)
        assertEquals(38L, hugeCode.delayMs)
        assertEquals(1, hugeCode.batchCount)
    }

    @Test
    fun revealMode_neverReanimatesHistory_freezesOnStop_flushesOnDone_handlesFirstBurst() {
        assertEquals(
            StreamRevealMode.STATIC_IMMEDIATE,
            StreamingWordPacer.resolveRevealMode(
                isStreaming = false,
                everStreamedHere = false,
                wasStoppedOrErrored = false,
                reduceMotion = false,
                hasBacklog = true
            )
        )
        assertEquals(
            StreamRevealMode.STATIC_IMMEDIATE,
            StreamingWordPacer.resolveRevealMode(
                isStreaming = false,
                everStreamedHere = false,
                wasStoppedOrErrored = true,
                reduceMotion = false,
                hasBacklog = false
            )
        )
        assertEquals(
            StreamRevealMode.LIVE_PROGRESSIVE,
            StreamingWordPacer.resolveRevealMode(
                isStreaming = true,
                everStreamedHere = true,
                wasStoppedOrErrored = false,
                reduceMotion = false,
                hasBacklog = true
            )
        )
        assertEquals(
            StreamRevealMode.FROZEN_ON_STOP,
            StreamingWordPacer.resolveRevealMode(
                isStreaming = false,
                everStreamedHere = true,
                wasStoppedOrErrored = true,
                reduceMotion = false,
                hasBacklog = true
            )
        )
        assertEquals(
            StreamRevealMode.DRAIN_ON_DONE,
            StreamingWordPacer.resolveRevealMode(
                isStreaming = false,
                everStreamedHere = true,
                wasStoppedOrErrored = false,
                reduceMotion = false,
                hasBacklog = true
            )
        )
        assertEquals(
            StreamRevealMode.STATIC_IMMEDIATE,
            StreamingWordPacer.resolveRevealMode(
                isStreaming = true,
                everStreamedHere = true,
                wasStoppedOrErrored = false,
                reduceMotion = true,
                hasBacklog = true
            )
        )

        val giantFirstBurst = "Firebase Auth lets you sign in users safely across platforms. ".repeat(12)
        val giantUnits = StreamingWordPacer.splitUnits(giantFirstBurst)
        // Fresh live turn observed starting blank: ALWAYS begin at word 0 even for a huge first chunk!
        assertEquals(
            0,
            StreamingWordPacer.initialRevealedUnitCount(giantFirstBurst, isStreaming = true, giantUnits, startedFromBlank = true)
        )
        // Genuine mid-turn resume (never observed blank): seed to end so old paragraphs don't replay.
        assertEquals(
            giantUnits.size,
            StreamingWordPacer.initialRevealedUnitCount(giantFirstBurst, isStreaming = true, giantUnits, startedFromBlank = false)
        )
        val shortText = "Hello world"
        val shortUnits = StreamingWordPacer.splitUnits(shortText)
        assertEquals(shortUnits.size, StreamingWordPacer.initialRevealedUnitCount(shortText, isStreaming = false, shortUnits))
    }

    @Test
    fun markerFilters_passNormalProseAndAngleBracketsImmediatelyWithoutBuffering() {
        val capturedMemory = mutableListOf<String>()
        val capturedTitles = mutableListOf<String>()
        val memFilter = StreamingMemoryMarkerFilter { capturedMemory += it }
        val titleFilter = StreamingTitleMarkerFilter { capturedTitles += it }

        val chunk1 = "First sentence with a < b comparison. "
        val chunk2 = "Use <AuthProvider> inside Compose.\nSecond paragraph."
        val out1 = titleFilter.feed(memFilter.feed(chunk1))
        val out2 = titleFilter.feed(memFilter.feed(chunk2))
        assertEquals(chunk1, out1)
        assertEquals(chunk2, out2)
        assertEquals("", memFilter.finish() + titleFilter.finish())
        assertTrue(capturedMemory.isEmpty())
        assertTrue(capturedTitles.isEmpty())
    }

    @Test
    fun upstreamPythonAndUiWiring_useUnbufferedReadlineCalmPacingAndGatedActions() {
        val acpPy = resolveSource("assets/runtime/agy_acp_client.py").readText()
        assertTrue(acpPy.contains("raw = proc.stdout.readline()"))
        assertFalse(acpPy.contains("for raw in proc.stdout:"))

        val runnerPy = resolveSource("assets/runtime/agent_stdio_runner.py").readText()
        assertTrue(runnerPy.contains("line = proc.stdout.readline()"))
        assertFalse(runnerPy.contains("for line in proc.stdout:"))

        val chatSrc = resolveSource("java/com/codegram/android/ui/chat/ChatScreen.kt").readText()
        assertTrue(chatSrc.contains("LiveStreamingMarkdownBlock("))
        assertTrue(chatSrc.contains("startedFromBlank = startedLiveFromBlank.value"))
        assertTrue(chatSrc.contains("val showAssistantActionRow = !isStreaming && ("))
        assertTrue(chatSrc.contains("!isMarkdownRevealing && ("))
        assertTrue(chatSrc.contains("liveRevealedCharCount"))
        assertFalse(chatSrc.contains("moveTaskToBack("))

        val mdSrc = resolveSource("java/com/codegram/android/ui/chat/MarkdownRenderer.kt").readText()
        assertTrue(mdSrc.contains("CubicBezierEasing(0.22f, 1f, 0.36f, 1f)"))
        assertTrue(mdSrc.contains("withFrameNanos"))
        assertTrue(mdSrc.contains("onRevealActiveChanged"))
    }
}
