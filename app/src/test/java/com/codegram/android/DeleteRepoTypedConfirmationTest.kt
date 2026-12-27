package com.codegram.android

import com.codegram.android.data.DeleteRepoConfirmationValidator
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class DeleteRepoTypedConfirmationTest {

    @Test
    fun deleteButtonEnablesOnlyOnExactRepoNameOrFullSlugMatch() {
        val target = "firstcompile-ai/my-demo-app"
        assertEquals("my-demo-app", DeleteRepoConfirmationValidator.shortRepoName(target))

        // Disabled on blank, partial, wrong case, or mismatched name
        assertFalse(DeleteRepoConfirmationValidator.isConfirmed(target, ""))
        assertFalse(DeleteRepoConfirmationValidator.isConfirmed(target, "   "))
        assertFalse(DeleteRepoConfirmationValidator.isConfirmed(target, "my-demo"))
        assertFalse(DeleteRepoConfirmationValidator.isConfirmed(target, "MY-DEMO-APP"))
        assertFalse(DeleteRepoConfirmationValidator.isConfirmed(target, "other-owner/my-demo-app"))
        assertFalse(DeleteRepoConfirmationValidator.isConfirmed(target, "delete"))

        // Enabled ONLY on exact <repo-name> or owner/repo match
        assertTrue(DeleteRepoConfirmationValidator.isConfirmed(target, "my-demo-app"))
        assertTrue(DeleteRepoConfirmationValidator.isConfirmed(target, "  my-demo-app  "))
        assertTrue(DeleteRepoConfirmationValidator.isConfirmed(target, "firstcompile-ai/my-demo-app"))

        // Structured agy marker parsing
        val raw = "I need confirmation before deleting.\n[CODEGRAM_DELETE_REPO: firstcompile-ai/my-demo-app]"
        assertEquals(target, DeleteRepoConfirmationValidator.extractDeleteRequestSlug(raw))
        assertEquals("I need confirmation before deleting.", DeleteRepoConfirmationValidator.stripDeleteRequestTags(raw))
        assertNull(DeleteRepoConfirmationValidator.extractDeleteRequestSlug("Delete nothing here"))
    }
}
