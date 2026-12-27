package com.codegram.android.ui.settings

import androidx.annotation.DrawableRes
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.IconButton
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.codegram.android.BuildConfig
import com.codegram.android.R
import com.codegram.android.ui.components.CodeGramSvgIcon
import com.codegram.android.ui.components.SapphirePillButton
import com.codegram.android.ui.components.pressScaleAnimation
import com.codegram.android.ui.theme.AmbientGlowBackground
import com.codegram.android.ui.theme.CodeGramThemeTokens
import com.codegram.android.ui.theme.sapphireCardShimmer

data class LegalSection(
    val title: String,
    val body: String
)

data class OpenSourceLibrary(
    val name: String,
    val license: String,
    val author: String,
    val description: String
)

/**
 * Single source of truth for About CodeGram, Terms & Conditions, Privacy Policy,
 * and Open Source Licenses content (100% honest, zero placeholder strings).
 */
object AboutAndLegalContent {
    const val APP_NAME = "CodeGram"
    const val DEVELOPER_CREDIT = "Developed by First Compile · Md. Shahid"
    const val GITHUB_REPO_URL = "https://github.com/firstcompile-ai/CodeGram"
    const val EFFECTIVE_DATE = "December 2026"

    val TERMS_SECTIONS: List<LegalSection> = listOf(
        LegalSection(
            title = "1. Open-Source License (MIT)",
            body = "CodeGram is free, public, open-source software released under the MIT License by First Compile (Md. Shahid). You may use, copy, modify, merge, publish, distribute, sublicense, and sell copies of the software subject to the MIT copyright and permission notice."
        ),
        LegalSection(
            title = "2. Local On-Device Execution",
            body = "CodeGram provides an on-device ARM64 Linux PRoot workspace and terminal environment on your Android device. Commands, builds, edits, package installs, and scripts executed inside CodeGram run locally with your device permissions. You are solely responsible for all commands, files, and repositories you run or modify."
        ),
        LegalSection(
            title = "3. Third-Party Services & Credentials",
            body = "CodeGram connects directly from your device to GitHub (via optional OAuth Device Flow or personal access token) and to Google's Antigravity CLI (agy) when you sign in. Your use of GitHub and Antigravity CLI is governed solely by their respective terms of service and acceptable use policies. CodeGram does not operate a proxy server or hold your credentials."
        ),
        LegalSection(
            title = "4. App & CLI Updates",
            body = "CodeGram checks public releases on GitHub (firstcompile-ai/CodeGram) and the configured Antigravity CLI source directly from your device. Updates are optional unless explicitly flagged as required for security or compatibility."
        ),
        LegalSection(
            title = "5. Provided \"As-Is\" & No Warranty",
            body = "CodeGram is provided \"as is\", without warranty of any kind, express or implied, including but not limited to merchantability, fitness for a particular purpose, and non-infringement. In no event shall First Compile, Md. Shahid, or contributors be liable for any claim, data loss, build error, or damages arising from use of the software."
        )
    )

    val PRIVACY_SECTIONS: List<LegalSection> = listOf(
        LegalSection(
            title = "1. Zero Cloud Backend & Zero Tracking",
            body = "CodeGram runs with zero cloud backend infrastructure. There is no Firebase, no analytics SDK, no advertising identifier, no telemetry server, and no remote crash uploader built into the app."
        ),
        LegalSection(
            title = "2. Strictly Local On-Device Storage",
            body = "Your conversations, tool activity, drafts, attachments, workspace files, terminal sessions, and runtime state remain strictly on your device inside app-private SQLite databases and Android Keystore-backed encrypted preferences."
        ),
        LegalSection(
            title = "3. Direct Network Connections Only",
            body = "CodeGram only communicates over HTTPS directly with:\n- GitHub API (api.github.com) when checking for CodeGram APK releases or when you explicitly authenticate with GitHub.\n- Antigravity CLI (agy) endpoints when you explicitly install, update, or sign in to Antigravity CLI.\nNo data is ever routed through a CodeGram-operated server."
        ),
        LegalSection(
            title = "4. Sensitive Permissions",
            body = "Optional permissions (storage access, camera, microphone, notifications, install packages) are used strictly on-device for the specific feature you invoke, such as browsing your project folder, attaching photos, voice dictation, download progress notifications, or installing a downloaded CodeGram APK update."
        ),
        LegalSection(
            title = "5. Full User Control",
            body = "You can sign out of GitHub or Antigravity CLI, clear credentials, delete individual chats, remove the Linux runtime, export local data, or wipe all app data at any time through Android App Settings or by uninstalling CodeGram."
        )
    )

    const val MIT_LICENSE_TEXT: String = """MIT License

Copyright (c) 2026 First Compile (Md. Shahid) / CodeGram Contributors

Permission is hereby granted, free of charge, to any person obtaining a copy of this software and associated documentation files (the "Software"), to deal in the Software without restriction, including without limitation the rights to use, copy, modify, merge, publish, distribute, sublicense, and/or sell copies of the Software, and to permit persons to whom the Software is furnished to do so, subject to the following conditions:

The above copyright notice and this permission notice shall be included in all copies or substantial portions of the Software.

THE SOFTWARE IS PROVIDED "AS IS", WITHOUT WARRANTY OF ANY KIND, EXPRESS OR IMPLIED, INCLUDING BUT NOT LIMITED TO THE WARRANTIES OF MERCHANTABILITY, FITNESS FOR A PARTICULAR PURPOSE AND NONINFRINGEMENT. IN NO EVENT SHALL THE AUTHORS OR COPYRIGHT HOLDERS BE LIABLE FOR ANY CLAIM, DAMAGES OR OTHER LIABILITY, WHETHER IN AN ACTION OF CONTRACT, TORT OR OTHERWISE, ARISING FROM, OUT OF OR IN CONNECTION WITH THE SOFTWARE OR THE USE OR OTHER DEALINGS IN THE SOFTWARE."""

    val OPEN_SOURCE_LIBRARIES: List<OpenSourceLibrary> = listOf(
        OpenSourceLibrary(
            name = "Kotlin & Kotlin Coroutines",
            license = "Apache License 2.0",
            author = "JetBrains s.r.o.",
            description = "Core language runtime and asynchronous structured concurrency."
        ),
        OpenSourceLibrary(
            name = "Jetpack Compose & Material 3",
            license = "Apache License 2.0",
            author = "The Android Open Source Project",
            description = "Declarative native Android UI toolkit, animations, and Material 3 components."
        ),
        OpenSourceLibrary(
            name = "AndroidX (Core, Activity, Lifecycle, Biometric, Browser)",
            license = "Apache License 2.0",
            author = "The Android Open Source Project",
            description = "Edge-to-edge UI support, ViewModel state, BiometricPrompt, and Custom Tabs."
        ),
        OpenSourceLibrary(
            name = "OkHttp",
            license = "Apache License 2.0",
            author = "Square, Inc.",
            description = "HTTP/HTTPS client for direct GitHub Releases checks, APK streaming, and GitHub REST calls."
        ),
        OpenSourceLibrary(
            name = "Termux Terminal Emulator",
            license = "Apache License 2.0",
            author = "Fredrik Fornwall & Termux Contributors",
            description = "VT100/xterm-256color/truecolor terminal emulation engine (v0.118.3)."
        ),
        OpenSourceLibrary(
            name = "PRoot",
            license = "GPL-2.0",
            author = "PRoot / Termux Contributors",
            description = "On-device user-space ARM64 Linux chroot/mount runtime executed locally."
        ),
        OpenSourceLibrary(
            name = "Apache Commons Compress",
            license = "Apache License 2.0",
            author = "The Apache Software Foundation",
            description = "Archive extraction for local Linux runtime setup."
        ),
        OpenSourceLibrary(
            name = "XZ for Java (Tukaani)",
            license = "Public Domain (0BSD)",
            author = "Lasse Collin / Tukaani Project",
            description = "Pure Java XZ decompression support for ARM64 toolchain archives."
        )
    )
}

@Composable
private fun LegalTopBar(title: String, onBack: () -> Unit) {
    val c = CodeGramThemeTokens.colors
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .background(c.canvasTop.copy(alpha = 0.85f))
            .padding(horizontal = 6.dp, vertical = 8.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        IconButton(onClick = onBack) {
            CodeGramSvgIcon(R.drawable.ic_back, "Back", size = 22.dp, tint = c.textPrimary)
        }
        Spacer(modifier = Modifier.width(6.dp))
        Text(title, color = c.textPrimary, fontSize = 20.sp, fontWeight = FontWeight.Bold)
    }
    Box(modifier = Modifier.fillMaxWidth().height(1.dp).background(c.border.copy(alpha = 0.65f)))
}

/**
 * Dedicated minimal About CodeGram screen.
 */
@Composable
fun AboutCodeGramScreen(
    isCheckingUpdates: Boolean,
    appUpdateStatusText: String,
    agyUpdateStatusText: String,
    onOpenGitHubRepo: () -> Unit,
    onCheckForUpdates: () -> Unit,
    onBack: () -> Unit
) {
    val c = CodeGramThemeTokens.colors

    AmbientGlowBackground {
        Column(
            modifier = Modifier
                .fillMaxSize()
                .statusBarsPadding()
                .navigationBarsPadding()
        ) {
            LegalTopBar(title = "About CodeGram", onBack = onBack)

            Column(
                modifier = Modifier
                    .weight(1f)
                    .verticalScroll(rememberScrollState())
                    .padding(horizontal = 20.dp, vertical = 28.dp),
                horizontalAlignment = Alignment.CenterHorizontally,
                verticalArrangement = Arrangement.spacedBy(20.dp)
            ) {
                Spacer(modifier = Modifier.height(8.dp))
                Box(
                    modifier = Modifier
                        .size(92.dp)
                        .background(c.accent.copy(alpha = if (c.isDark) 0.12f else 0.08f), RoundedCornerShape(26.dp)),
                    contentAlignment = Alignment.Center
                ) {
                    Image(
                        painter = painterResource(R.drawable.ic_codegram_mark),
                        contentDescription = "CodeGram",
                        modifier = Modifier.size(64.dp)
                    )
                }

                Column(
                    horizontalAlignment = Alignment.CenterHorizontally,
                    verticalArrangement = Arrangement.spacedBy(6.dp)
                ) {
                    Text(
                        text = AboutAndLegalContent.APP_NAME,
                        color = c.textPrimary,
                        fontSize = 26.sp,
                        fontWeight = FontWeight.Bold
                    )
                    Surface(
                        shape = RoundedCornerShape(16.dp),
                        color = c.chip,
                        border = BorderStroke(1.dp, c.borderStrong.copy(alpha = 0.65f))
                    ) {
                        Text(
                            text = "Version ${BuildConfig.VERSION_NAME} (${BuildConfig.VERSION_CODE})",
                            color = c.textMuted,
                            fontSize = 12.5.sp,
                            fontFamily = FontFamily.Monospace,
                            modifier = Modifier.padding(horizontal = 12.dp, vertical = 5.dp)
                        )
                    }
                    Spacer(modifier = Modifier.height(4.dp))
                    Text(
                        text = AboutAndLegalContent.DEVELOPER_CREDIT,
                        color = c.textMuted,
                        fontSize = 13.5.sp,
                        textAlign = TextAlign.Center
                    )
                }

                // Minimal clickable GitHub Repository card
                Surface(
                    modifier = Modifier
                        .fillMaxWidth()
                        .sapphireCardShimmer(cornerRadius = 16.dp)
                        .pressScaleAnimation(pressedScale = 0.985f)
                        .clickable(onClick = onOpenGitHubRepo),
                    shape = RoundedCornerShape(16.dp),
                    color = c.card,
                    border = BorderStroke(1.dp, c.borderStrong.copy(alpha = 0.78f))
                ) {
                    Row(
                        modifier = Modifier.padding(horizontal = 16.dp, vertical = 14.dp),
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Box(
                            modifier = Modifier
                                .size(38.dp)
                                .background(c.accent.copy(alpha = if (c.isDark) 0.14f else 0.10f), RoundedCornerShape(12.dp)),
                            contentAlignment = Alignment.Center
                        ) {
                            CodeGramSvgIcon(R.drawable.ic_github, null, size = 20.dp, tint = c.textPrimary)
                        }
                        Spacer(modifier = Modifier.width(12.dp))
                        Column(modifier = Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
                            Text("GitHub Repository", color = c.textPrimary, fontSize = 15.sp, fontWeight = FontWeight.Medium)
                            Text(
                                text = "firstcompile-ai/CodeGram",
                                color = c.accent,
                                fontSize = 12.5.sp,
                                fontFamily = FontFamily.Monospace
                            )
                        }
                        CodeGramSvgIcon(R.drawable.ic_external_link, null, size = 18.dp, tint = c.textMuted)
                    }
                }

                // Live Update Status Card
                Surface(
                    modifier = Modifier.fillMaxWidth(),
                    shape = RoundedCornerShape(16.dp),
                    color = c.card,
                    border = BorderStroke(1.dp, c.border.copy(alpha = 0.85f))
                ) {
                    Column(
                        modifier = Modifier.padding(16.dp),
                        verticalArrangement = Arrangement.spacedBy(10.dp)
                    ) {
                        AboutStatusLine(
                            iconRes = R.drawable.ic_download,
                            label = "CodeGram App",
                            value = appUpdateStatusText
                        )
                        Box(modifier = Modifier.fillMaxWidth().height(1.dp).background(c.border.copy(alpha = 0.6f)))
                        AboutStatusLine(
                            iconRes = R.drawable.ic_terminal,
                            label = "Antigravity CLI (agy)",
                            value = agyUpdateStatusText
                        )
                    }
                }

                // Compact Check for Updates button
                if (isCheckingUpdates) {
                    Surface(
                        shape = RoundedCornerShape(28.dp),
                        color = c.ctaDisabled,
                        border = BorderStroke(1.dp, c.borderStrong),
                        modifier = Modifier.fillMaxWidth().height(48.dp)
                    ) {
                        Row(
                            horizontalArrangement = Arrangement.Center,
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            CircularProgressIndicator(modifier = Modifier.size(16.dp), color = c.accent, strokeWidth = 2.dp)
                            Spacer(modifier = Modifier.width(10.dp))
                            Text("Checking for Updates...", color = c.textPrimary, fontSize = 14.5.sp, fontWeight = FontWeight.SemiBold)
                        }
                    }
                } else {
                    SapphirePillButton(
                        text = "Check for Updates",
                        onClick = onCheckForUpdates,
                        height = 48.dp
                    )
                }

                Text(
                    text = "MIT Open Source · 100% On-Device · Zero Cloud Backend",
                    color = c.textMuted.copy(alpha = 0.8f),
                    fontSize = 12.sp,
                    textAlign = TextAlign.Center
                )
            }
        }
    }
}

@Composable
private fun AboutStatusLine(
    @DrawableRes iconRes: Int,
    label: String,
    value: String
) {
    val c = CodeGramThemeTokens.colors
    Row(
        modifier = Modifier.fillMaxWidth(),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.SpaceBetween
    ) {
        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            CodeGramSvgIcon(iconRes, null, size = 16.dp, tint = c.accent)
            Text(label, color = c.textPrimary, fontSize = 13.5.sp, fontWeight = FontWeight.Medium)
        }
        Spacer(modifier = Modifier.width(8.dp))
        Text(value, color = c.textMuted, fontSize = 12.sp, textAlign = TextAlign.End)
    }
}

@Composable
fun TermsConditionsScreen(onBack: () -> Unit) {
    LegalDocumentScreen(
        title = "Terms & Conditions",
        subtitle = "Effective ${AboutAndLegalContent.EFFECTIVE_DATE} · Applies to CodeGram (${AboutAndLegalContent.GITHUB_REPO_URL})",
        sections = AboutAndLegalContent.TERMS_SECTIONS,
        onBack = onBack
    )
}

@Composable
fun PrivacyPolicyScreen(onBack: () -> Unit) {
    LegalDocumentScreen(
        title = "Privacy Policy",
        subtitle = "Effective ${AboutAndLegalContent.EFFECTIVE_DATE} · Zero Firebase, Zero Cloud Backend, Zero Tracking",
        sections = AboutAndLegalContent.PRIVACY_SECTIONS,
        onBack = onBack
    )
}

@Composable
private fun LegalDocumentScreen(
    title: String,
    subtitle: String,
    sections: List<LegalSection>,
    onBack: () -> Unit
) {
    val c = CodeGramThemeTokens.colors

    AmbientGlowBackground {
        Column(
            modifier = Modifier
                .fillMaxSize()
                .statusBarsPadding()
                .navigationBarsPadding()
        ) {
            LegalTopBar(title = title, onBack = onBack)

            Column(
                modifier = Modifier
                    .weight(1f)
                    .verticalScroll(rememberScrollState())
                    .padding(horizontal = 18.dp, vertical = 18.dp),
                verticalArrangement = Arrangement.spacedBy(12.dp)
            ) {
                Text(subtitle, color = c.textMuted, fontSize = 12.5.sp, lineHeight = 18.sp)

                sections.forEach { section ->
                    Surface(
                        modifier = Modifier.fillMaxWidth(),
                        shape = RoundedCornerShape(14.dp),
                        color = c.card,
                        border = BorderStroke(1.dp, c.border.copy(alpha = 0.85f))
                    ) {
                        Column(
                            modifier = Modifier.padding(16.dp),
                            verticalArrangement = Arrangement.spacedBy(6.dp)
                        ) {
                            Text(
                                text = section.title,
                                color = c.accent,
                                fontSize = 14.5.sp,
                                fontWeight = FontWeight.SemiBold
                            )
                            Text(
                                text = section.body,
                                color = c.textPrimary.copy(alpha = 0.92f),
                                fontSize = 13.5.sp,
                                lineHeight = 20.sp
                            )
                        }
                    }
                }
            }
        }
    }
}

@Composable
fun OpenSourceLicensesScreen(onBack: () -> Unit) {
    val c = CodeGramThemeTokens.colors

    AmbientGlowBackground {
        Column(
            modifier = Modifier
                .fillMaxSize()
                .statusBarsPadding()
                .navigationBarsPadding()
        ) {
            LegalTopBar(title = "Open Source Licenses", onBack = onBack)

            Column(
                modifier = Modifier
                    .weight(1f)
                    .verticalScroll(rememberScrollState())
                    .padding(horizontal = 18.dp, vertical = 18.dp),
                verticalArrangement = Arrangement.spacedBy(14.dp)
            ) {
                // Full MIT License text for CodeGram
                Text(
                    text = "CODEGRAM LICENSE (MIT)",
                    color = c.textMuted,
                    fontSize = 12.sp,
                    fontWeight = FontWeight.Medium,
                    letterSpacing = 0.7.sp,
                    modifier = Modifier.padding(horizontal = 4.dp)
                )
                Surface(
                    modifier = Modifier.fillMaxWidth(),
                    shape = RoundedCornerShape(14.dp),
                    color = c.card,
                    border = BorderStroke(1.dp, c.borderStrong.copy(alpha = 0.75f))
                ) {
                    Text(
                        text = AboutAndLegalContent.MIT_LICENSE_TEXT,
                        color = c.textPrimary.copy(alpha = 0.90f),
                        fontSize = 12.sp,
                        lineHeight = 18.sp,
                        fontFamily = FontFamily.Monospace,
                        modifier = Modifier.padding(16.dp)
                    )
                }

                Spacer(modifier = Modifier.height(4.dp))
                Text(
                    text = "CORE OPEN-SOURCE LIBRARIES",
                    color = c.textMuted,
                    fontSize = 12.sp,
                    fontWeight = FontWeight.Medium,
                    letterSpacing = 0.7.sp,
                    modifier = Modifier.padding(horizontal = 4.dp)
                )

                AboutAndLegalContent.OPEN_SOURCE_LIBRARIES.forEach { lib ->
                    Surface(
                        modifier = Modifier.fillMaxWidth(),
                        shape = RoundedCornerShape(14.dp),
                        color = c.card,
                        border = BorderStroke(1.dp, c.border.copy(alpha = 0.85f))
                    ) {
                        Column(
                            modifier = Modifier.padding(15.dp),
                            verticalArrangement = Arrangement.spacedBy(4.dp)
                        ) {
                            Row(
                                modifier = Modifier.fillMaxWidth(),
                                horizontalArrangement = Arrangement.SpaceBetween,
                                verticalAlignment = Alignment.CenterVertically
                            ) {
                                Text(
                                    text = lib.name,
                                    color = c.textPrimary,
                                    fontSize = 14.5.sp,
                                    fontWeight = FontWeight.SemiBold,
                                    modifier = Modifier.weight(1f)
                                )
                                Spacer(modifier = Modifier.width(8.dp))
                                Surface(
                                    shape = RoundedCornerShape(10.dp),
                                    color = c.chip
                                ) {
                                    Text(
                                        text = lib.license,
                                        color = c.accent,
                                        fontSize = 11.sp,
                                        fontWeight = FontWeight.Medium,
                                        modifier = Modifier.padding(horizontal = 8.dp, vertical = 3.dp)
                                    )
                                }
                            }
                            Text(lib.author, color = c.textMuted, fontSize = 12.sp)
                            Text(lib.description, color = c.textPrimary.copy(alpha = 0.84f), fontSize = 12.5.sp, lineHeight = 18.sp)
                        }
                    }
                }
            }
        }
    }
}
