package com.codegram.android

import com.codegram.android.data.GitHubAccountDisplayFormatter
import com.codegram.android.data.GitHubProfile
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Test

class GitHubAccountDisplayFormatterTest {

    @Test
    fun avoidsDuplicateTitleAndHandleWhenIdentical() {
        val sameCase = GitHubProfile(login = "flexblesoftware", name = "flexblesoftware")
        val d1 = GitHubAccountDisplayFormatter.format(sameCase)
        assertEquals("flexblesoftware", d1.title)
        assertEquals("GitHub", d1.subtitlePrefix)
        assertEquals("Connected", d1.statusWord)
        assertFalse(d1.subtitlePrefix.contains("@flexblesoftware"))

        val blankName = GitHubProfile(login = "flexblesoftware", name = "")
        val d2 = GitHubAccountDisplayFormatter.format(blankName)
        assertEquals("flexblesoftware", d2.title)
        assertEquals("GitHub", d2.subtitlePrefix)

        val ignoreCase = GitHubProfile(login = "FlexbleSoftware", name = "flexblesoftware")
        val d3 = GitHubAccountDisplayFormatter.format(ignoreCase)
        assertEquals("GitHub", d3.subtitlePrefix)
    }

    @Test
    fun showsAtLoginSubtitleWhenDisplayNameDiffers() {
        val distinct = GitHubProfile(login = "shahid-dev", name = "Md. Shahid")
        val d = GitHubAccountDisplayFormatter.format(distinct)
        assertEquals("Md. Shahid", d.title)
        assertEquals("@shahid-dev", d.subtitlePrefix)
        assertEquals("MS", d.initials)
        assertEquals("Connected", d.statusWord)
    }
}
