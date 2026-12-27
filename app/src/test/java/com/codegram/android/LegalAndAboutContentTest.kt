package com.codegram.android

import com.codegram.android.ui.settings.AboutAndLegalContent
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class LegalAndAboutContentTest {

    @Test
    fun aboutMetadataAndGitHubUrlAreValid() {
        assertEquals("CodeGram", AboutAndLegalContent.APP_NAME)
        assertTrue(AboutAndLegalContent.DEVELOPER_CREDIT.contains("First Compile"))
        assertTrue(AboutAndLegalContent.DEVELOPER_CREDIT.contains("Md. Shahid"))
        assertEquals(
            "https://github.com/firstcompile-ai/CodeGram",
            AboutAndLegalContent.GITHUB_REPO_URL
        )
    }

    @Test
    fun legalPagesContainRealContentAndZeroPlaceholders() {
        assertTrue(AboutAndLegalContent.TERMS_SECTIONS.size >= 4)
        assertTrue(AboutAndLegalContent.PRIVACY_SECTIONS.size >= 4)
        assertTrue(AboutAndLegalContent.OPEN_SOURCE_LIBRARIES.size >= 6)

        val combinedText = buildString {
            appendLine(AboutAndLegalContent.APP_NAME)
            appendLine(AboutAndLegalContent.DEVELOPER_CREDIT)
            appendLine(AboutAndLegalContent.GITHUB_REPO_URL)
            AboutAndLegalContent.TERMS_SECTIONS.forEach {
                appendLine(it.title)
                appendLine(it.body)
            }
            AboutAndLegalContent.PRIVACY_SECTIONS.forEach {
                appendLine(it.title)
                appendLine(it.body)
            }
            appendLine(AboutAndLegalContent.MIT_LICENSE_TEXT)
            AboutAndLegalContent.OPEN_SOURCE_LIBRARIES.forEach {
                appendLine(it.name)
                appendLine(it.license)
                appendLine(it.author)
                appendLine(it.description)
            }
        }

        val lower = combinedText.lowercase()
        assertFalse(lower.contains("lorem ipsum"))
        assertFalse(lower.contains("todo"))
        assertFalse(lower.contains("placeholder"))
        assertFalse(lower.contains("tbd"))
        assertFalse(lower.contains("example.com"))
        assertFalse(lower.contains("claude code"))
        assertFalse(lower.contains("opencode"))

        // Verify required real disclosures are present
        assertTrue(combinedText.contains("no Firebase"))
        assertTrue(lower.contains("zero cloud backend"))
        assertTrue(lower.contains("mit license"))
        assertTrue(lower.contains("first compile"))
        assertTrue(lower.contains("md. shahid"))
        assertTrue(lower.contains("as is"))
        assertTrue(lower.contains("antigravity cli"))
    }
}
