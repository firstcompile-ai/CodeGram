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
        ),
        AgentSpec(
            id = AgentId.CLAUDE,
            badge = "Claude Account / API Key",
            subtitle = "Official Anthropic CLI coding agent",
            installCommand = "npm install -g @anthropic-ai/claude-code",
            verifyCommand = "export PATH=\"/usr/local/bin:/root/.local/bin:\$PATH\" && claude --version",
            removeCommand = "npm uninstall -g @anthropic-ai/claude-code || true",
            loginCommand = "export PATH=\"/usr/local/bin:/root/.local/bin:\$PATH\" && claude",
            envKeyName = "ANTHROPIC_API_KEY",
            signInTitle = "Connect Claude Code",
            signInSubtitle = "Launch Claude OAuth in PTY or paste an Anthropic API key.",
            primaryActionLabel = "Sign in via PTY",
            codePlaceholder = "Authorization code or API key",
            dividerLabel = "or paste code / API key"
        ),
        AgentSpec(
            id = AgentId.OPENCODE,
            badge = "Multi-Provider",
            subtitle = "Gemini, OpenRouter, Claude, OpenAI, Groq",
            installCommand = "(curl -fsSL https://opencode.ai/v2/install | bash) || npm install -g @opencode/cli || npm install -g opencode-ai",
            verifyCommand = "export PATH=\"/root/.opencode/bin:/root/.local/bin:/usr/local/bin:\$PATH\" && opencode --version",
            removeCommand = "npm uninstall -g @opencode/cli opencode-ai || true; rm -rf /root/.opencode /usr/local/bin/opencode",
            loginCommand = "export PATH=\"/root/.opencode/bin:/root/.local/bin:/usr/local/bin:\$PATH\" && opencode auth",
            envKeyName = "OPENROUTER_API_KEY",
            signInTitle = "Connect OpenCode",
            signInSubtitle = "Authenticate a provider in PTY or paste your API key.",
            primaryActionLabel = "Sign in via PTY",
            codePlaceholder = "Provider API key or auth code",
            dividerLabel = "or paste API key / code"
        )
    )

    fun specFor(id: AgentId): AgentSpec = all.first { it.id == id }
}
