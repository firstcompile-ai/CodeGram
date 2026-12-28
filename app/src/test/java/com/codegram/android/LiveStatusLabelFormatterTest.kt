package com.codegram.android

import com.codegram.android.data.LiveStatusLabelFormatter
import com.codegram.android.data.LiveStatusTracker
import com.codegram.android.data.RunningToolSnapshot
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class LiveStatusLabelFormatterTest {

    @Test
    fun mapsEveryToolCategoryAndMissingTargetsToBareVerbs() {
        val ws = "/root/workspace/demo"

        assertEquals(
            "Exploring app/src",
            LiveStatusLabelFormatter.formatTool(RunningToolSnapshot("1", "list_dir", "list", detail = "$ws/app/src"), ws)
        )
        assertEquals(
            "Exploring",
            LiveStatusLabelFormatter.formatTool(RunningToolSnapshot("1", "list_dir", "list"), ws)
        )
        assertEquals(
            "Searching auth_token",
            LiveStatusLabelFormatter.formatTool(
                RunningToolSnapshot("2", "grep_search", "search", summary = "Searching for auth_token", detail = "$ws/app"),
                ws
            )
        )
        assertEquals(
            "Searching",
            LiveStatusLabelFormatter.formatTool(RunningToolSnapshot("2", "grep_search", "search", summary = "Searching code", detail = "$ws/app"), ws)
        )
        assertEquals(
            "Reading MainActivity.kt",
            LiveStatusLabelFormatter.formatTool(RunningToolSnapshot("3", "read_file", "read", detail = "$ws/app/MainActivity.kt"), ws)
        )
        assertEquals(
            "Reading",
            LiveStatusLabelFormatter.formatTool(RunningToolSnapshot("3", "read_file", "read"), ws)
        )
        // write_file does not prove file is new -> Editing
        assertEquals(
            "Editing notes.md",
            LiveStatusLabelFormatter.formatTool(RunningToolSnapshot("4", "write_file", "write", detail = "$ws/notes.md"), ws)
        )
        // Explicit new file proof -> Creating
        assertEquals(
            "Creating notes.md",
            LiveStatusLabelFormatter.formatTool(RunningToolSnapshot("5", "write_file", "write", detail = "$ws/notes.md", isNewFile = true), ws)
        )
        assertEquals(
            "Creating fresh.kt",
            LiveStatusLabelFormatter.formatTool(RunningToolSnapshot("6", "create_file", "create", detail = "$ws/fresh.kt"), ws)
        )
        assertEquals(
            "Deleting temp.txt",
            LiveStatusLabelFormatter.formatTool(RunningToolSnapshot("7", "delete_file", "delete", detail = "$ws/temp.txt"), ws)
        )
        assertEquals(
            "Deleting",
            LiveStatusLabelFormatter.formatTool(RunningToolSnapshot("7", "delete_file", "delete"), ws)
        )
        assertEquals(
            "Generating image\u2026",
            LiveStatusLabelFormatter.formatTool(RunningToolSnapshot("8", "generate_image", "other", detail = "a car"), ws)
        )
        assertEquals(
            "Browsing developer.android.com",
            LiveStatusLabelFormatter.formatTool(
                RunningToolSnapshot("9", "fetch_url", "other", detail = "https://developer.android.com/guide?token=abc123#top"),
                ws
            )
        )
        assertEquals(
            "Browsing",
            LiveStatusLabelFormatter.formatTool(RunningToolSnapshot("9", "fetch_url", "other"), ws)
        )
        assertEquals(
            "Calling create_issue",
            LiveStatusLabelFormatter.formatTool(RunningToolSnapshot("10", "mcp__github__create_issue", "other"), ws)
        )
        assertEquals(
            "Working\u2026",
            LiveStatusLabelFormatter.formatTool(RunningToolSnapshot("11", "custom_opaque_action", "other"), ws)
        )
    }

    @Test
    fun matchesSpecialShellCommandsAndRedactsSecretsAndMultilineSetup() {
        assertEquals(
            "Building APK",
            LiveStatusLabelFormatter.formatShellCommand("./gradlew assembleDebug --stacktrace")
        )
        assertEquals(
            "Running tests",
            LiveStatusLabelFormatter.formatShellCommand("./gradlew :app:testDebugUnitTest")
        )
        assertEquals(
            "Syncing Git",
            LiveStatusLabelFormatter.formatShellCommand("git pull --ff-only origin main")
        )
        assertEquals(
            "Installing requests",
            LiveStatusLabelFormatter.formatShellCommand("pip3 install -q requests")
        )
        assertEquals(
            "Installing binutils",
            LiveStatusLabelFormatter.formatShellCommand("apt-get install -y --no-install-recommends binutils")
        )
        assertEquals(
            "Running",
            LiveStatusLabelFormatter.formatShellCommand("")
        )

        val multiline = """
            # prepare environment
            export GITHUB_TOKEN=ghp_12345678901234567890
            API_KEY=sk-abcdef1234567890 ./gradlew assembleRelease
        """.trimIndent()
        assertEquals("Building APK", LiveStatusLabelFormatter.formatShellCommand(multiline))

        val secretCurl = LiveStatusLabelFormatter.formatShellCommand(
            """curl -H "Authorization: Bearer eyJhbGciOiJIUzI1NiJ9.payload.sig" "https://api.example.com/v1/data?api_key=TOPSECRET""""
        )
        assertFalse(secretCurl.contains("Bearer", ignoreCase = true))
        assertFalse(secretCurl.contains("Authorization", ignoreCase = true))
        assertFalse(secretCurl.contains("TOPSECRET"))
        assertFalse(secretCurl.contains("?"))
        assertFalse(secretCurl.contains("eyJ"))
        assertTrue(secretCurl.startsWith("Running curl"))
    }

    @Test
    fun tracksParallelToolsIgnoresLateUpdatesAndPermissionOverrides() {
        val tracker = LiveStatusTracker()
        assertEquals("Thinking\u2026", tracker.beginTurn("/root/workspace/app"))
        // Repeated thought chunk emits null (only emits on change)
        assertNull(tracker.onThought())

        assertEquals(
            "Reading A.kt",
            tracker.onToolStart(RunningToolSnapshot("a", "read_file", "read", detail = "/root/workspace/app/A.kt"))
        )
        // Tool B starts while Tool A is still running -> B wins
        assertEquals(
            "Editing B.kt",
            tracker.onToolStart(RunningToolSnapshot("b", "edit_file", "edit", detail = "/root/workspace/app/B.kt"))
        )
        // Update for older still-running Tool A must NOT steal focus from newer Tool B
        assertNull(
            tracker.onToolStart(RunningToolSnapshot("a", "read_file", "read", detail = "/root/workspace/app/A.kt"))
        )
        // Pending approval overrides active tool label
        assertEquals("Waiting for approval", tracker.onPendingApproval(true))
        assertEquals("Editing B.kt", tracker.onPendingApproval(false))

        // Token while tool is running keeps showing active tool
        assertNull(tracker.onToken())

        // Finish B -> falls back to still-running A
        assertEquals("Reading A.kt", tracker.onToolEnd("b"))
        // Late update for finished B is ignored
        assertNull(tracker.onToolStart(RunningToolSnapshot("b", "edit_file", "edit", detail = "/root/workspace/app/B.kt")))
        // Finish A -> falls back to current phase (GENERATING)
        assertEquals("Generating\u2026", tracker.onToolEnd("a"))
        // Repeated token emits null
        assertNull(tracker.onToken())
        // Clear resets to empty
        assertEquals("", tracker.clear())
        assertNull(tracker.clear())
    }
}
