package com.codegram.android.agents

import com.codegram.android.data.AgentId
import com.codegram.android.data.AgentSpec

object AgentRegistry {
    val all: List<AgentSpec> = listOf(
        AgentSpec(
            id = AgentId.AGY,
            badge = "Free Google OAuth",
            subtitle = "Built-in coding agent with Google sign-in",
            installCommand = "curl -fsSL https://antigravity.google/cli/install.sh | bash && export PATH=\"/root/.local/bin:\$PATH\" && (command -v agy || ln -sf /root/.local/bin/agy /usr/local/bin/agy)",
            verifyCommand = "export PATH=\"/root/.local/bin:/usr/local/bin:\$PATH\" && agy --version",
            removeCommand = "rm -f /root/.local/bin/agy /usr/local/bin/agy && rm -rf /root/.antigravity /root/.agy",
            loginCommand = "export PATH=\"/root/.local/bin:/usr/local/bin:\$PATH\" && agy login",
            envKeyName = null,
            signInTitle = "Sign in to continue",
            signInSubtitle = "Connect your Google account directly through the on-device PTY session.",
            primaryActionLabel = "Continue with Google",
            codePlaceholder = "Authorization code",
            dividerLabel = "or paste authorization code"
        )
    )

    fun specFor(id: AgentId): AgentSpec = all.first { it.id == id }
}
