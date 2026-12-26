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
            installCommand = "npm install -g @anthropic-ai/claude-code && export PATH=\"/usr/local/bin:/root/.local/bin:\$PATH\" && (command -v claude || true)",
            verifyCommand = "export PATH=\"/usr/local/bin:/root/.local/bin:\$PATH\" && claude --version",
            removeCommand = "npm uninstall -g @anthropic-ai/claude-code || true",
            loginCommand = "export PATH=\"/usr/local/bin:/root/.local/bin:\$PATH\" && if claude auth --help >/dev/null 2>&1; then claude auth login; else claude setup-token; fi",
            envKeyName = "ANTHROPIC_API_KEY",
            signInTitle = "Connect Claude Code",
            signInSubtitle = "Sign in with your Claude account (`claude auth login` / `setup-token`) or paste an Anthropic API / OAuth key.",
            primaryActionLabel = "Continue with Claude",
            codePlaceholder = "Authorization code, sk-ant-oat01-..., or API key",
            dividerLabel = "or paste code / token / API key"
        ),
        AgentSpec(
            id = AgentId.OPENCODE,
            badge = "Multi-Provider",
            subtitle = "Gemini, OpenRouter, Claude, OpenAI, Groq",
            installCommand = "((curl -fsSL https://opencode.ai/v2/install | bash) || npm install -g @opencode/cli || npm install -g opencode-ai) && (test -x /root/.opencode/bin/opencode && ln -sf /root/.opencode/bin/opencode /usr/local/bin/opencode || true)",
            verifyCommand = "export PATH=\"/root/.opencode/bin:/root/.local/bin:/usr/local/bin:\$PATH\" && opencode --version",
            removeCommand = "npm uninstall -g @opencode/cli opencode-ai || true; rm -rf /root/.opencode /usr/local/bin/opencode",
            loginCommand = "export PATH=\"/root/.opencode/bin:/root/.local/bin:/usr/local/bin:\$PATH\" && (opencode auth login || opencode auth)",
            envKeyName = "OPENROUTER_API_KEY",
            signInTitle = "Connect OpenCode",
            signInSubtitle = "Authenticate a provider in PTY (`opencode auth login`) or paste your API key.",
            primaryActionLabel = "Sign in to OpenCode",
            codePlaceholder = "Provider API key or auth code",
            dividerLabel = "or paste API key / code"
        )
    )

    fun specFor(id: AgentId): AgentSpec = all.first { it.id == id }
}
