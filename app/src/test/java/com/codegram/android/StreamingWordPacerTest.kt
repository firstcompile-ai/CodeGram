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
        assertEquals(260L, StreamingWordPacer.FADE_DURATION_MS)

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
    fun perWordWave_neverResetsEarlierWords_andExcludesCodeTablesAndBreaks() {
        val text = "One two three four five six"
        val units = StreamingWordPacer.splitUnits(text)
        assertEquals(6, units.size)

        // Append words every 62ms with immutable birth timestamps
        var births = StreamingWordPacer.recordNewBirthTimes(emptyMap(), fromIndex = 0, toIndex = 1, nowMs = 0L)
        assertEquals(0L, births[0])
        assertEquals(0f, StreamingWordPacer.computeWordAlpha(births[0]!!, frameTimeMs = 0L), 0.0001f)

        births = StreamingWordPacer.recordNewBirthTimes(births, fromIndex = 1, toIndex = 2, nowMs = 62L)
        births = StreamingWordPacer.recordNewBirthTimes(births, fromIndex = 2, toIndex = 3, nowMs = 124L)
        births = StreamingWordPacer.recordNewBirthTimes(births, fromIndex = 3, toIndex = 4, nowMs = 186L)
        births = StreamingWordPacer.recordNewBirthTimes(births, fromIndex = 4, toIndex = 5, nowMs = 248L)

        // Attempting to re-record index 0 must NEVER overwrite its original timestamp
        val reRecorded = StreamingWordPacer.recordNewBirthTimes(births, fromIndex = 0, toIndex = 1, nowMs = 248L)
        assertEquals(0L, reRecorded[0])

        // At t = 260ms: word #0 is strictly settled (alpha == 1f), while word #4 (born 248ms) is < 1f!
        assertEquals(1f, StreamingWordPacer.computeWordAlpha(reRecorded[0]!!, frameTimeMs = 260L), 0.0001f)
        val a1 = StreamingWordPacer.computeWordAlpha(reRecorded[1]!!, frameTimeMs = 260L)
        val a2 = StreamingWordPacer.computeWordAlpha(reRecorded[2]!!, frameTimeMs = 260L)
        val a3 = StreamingWordPacer.computeWordAlpha(reRecorded[3]!!, frameTimeMs = 260L)
        val a4 = StreamingWordPacer.computeWordAlpha(reRecorded[4]!!, frameTimeMs = 260L)
        assertTrue("Expected wave order 1 >= a1 > a2 > a3 > a4 >= 0, got $a1, $a2, $a3, $a4", a1 > a2 && a2 > a3 && a3 > a4 && a4 < 1f && a4 >= 0f)

        // Word #0 is omitted from active fade spans (stays permanently alpha = 1f in base text)
        val activeAt260 = StreamingWordPacer.buildActiveWordFades(
            units = units,
            displayedLength = units[4].endOffset,
            birthTimestampsMs = reRecorded,
            frameTimeMs = 260L
        )
        assertTrue(activeAt260.none { it.startOffset == units[0].startOffset })
        assertTrue(activeAt260.any { it.startOffset == units[4].startOffset && it.alpha < 1f })

        // Append word #5 at t = 310ms — word #0 stays settled (pruned / alpha == 1f)
        val birthsAt310 = StreamingWordPacer.recordNewBirthTimes(reRecorded, fromIndex = 5, toIndex = 6, nowMs = 310L)
        assertFalse(birthsAt310.containsKey(0))
        assertEquals(310L, birthsAt310[5])

        // Code block lines, table rows, and line breaks NEVER enter active fade spans (always 100% opaque)
        val mixed = "Hi\n```kt\nval x = 1\n```\n| A | B |"
        val mixedUnits = StreamingWordPacer.splitUnits(mixed)
        val allFreshBirths = mixedUnits.indices.associateWith { 1000L }
        val mixedFades = StreamingWordPacer.buildActiveWordFades(
            units = mixedUnits,
            displayedLength = mixed.length,
            birthTimestampsMs = allFreshBirths,
            frameTimeMs = 1000L
        )
        assertEquals(1, mixedFades.size) // Only "Hi" fades; newline, fence lines, and table row stay alpha=1f
        assertEquals("Hi", mixed.substring(mixedFades[0].startOffset, mixedFades[0].endOffset))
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

        val drainBurst = StreamingWordPacer.pacingFor(RevealUnitKind.WORD, remainingUnits = 60, isDrainingOnDone = true)
        assertEquals(62L, drainBurst.delayMs)
        assertEquals(1, drainBurst.batchCount)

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
        assertEquals(
            0,
            StreamingWordPacer.initialRevealedUnitCount(giantFirstBurst, isStreaming = true, giantUnits, startedFromBlank = true)
        )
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
    fun upstreamPythonAndUiWiring_zeroWholeBlockAlphaAndStablePacerKey() {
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
        assertTrue(chatSrc.contains("if (isStreaming || isMarkdownRevealing) {"))
        assertTrue(chatSrc.contains("val waitMs = 250L - (nowMs - lastAutoScrollAtMs)"))
        assertTrue(chatSrc.contains("msg.role == \"user\" && !reduceMotion && animatedMessageIds.add(msg.id)"))
        assertTrue(chatSrc.contains("liveRevealedCharCount"))
        assertFalse(chatSrc.contains("moveTaskToBack("))

        val mdSrc = resolveSource("java/com/codegram/android/ui/chat/MarkdownRenderer.kt").readText()
        assertFalse(mdSrc.contains("withFrameNanos"))
        assertFalse(mdSrc.contains("applyTailWordFade"))
        assertFalse(mdSrc.contains("cardGlideModifier"))
        assertFalse(mdSrc.contains("blockGlideModifier"))
        assertFalse(mdSrc.contains("LaunchedEffect(messageId, text, mode)"))
        assertTrue(mdSrc.contains("rememberUpdatedState(units)"))
        assertTrue(mdSrc.contains("lastReportedRevealing != isVisuallyRevealing"))
        assertTrue(mdSrc.contains("onRevealActiveChanged"))
    }
}
