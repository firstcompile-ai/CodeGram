package com.codegram.android.ui.chat

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.os.Build
import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.togetherWith
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalLifecycleOwner
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import com.codegram.android.R
import com.codegram.android.data.ApkArtifactMeta
import com.codegram.android.data.ApkArtifactStateMachine
import com.codegram.android.data.ApkCardStatus
import com.codegram.android.data.GitHubCiAutomation
import com.codegram.android.ui.components.CodeGramSvgIcon
import com.codegram.android.ui.components.pressScaleAnimation
import com.codegram.android.ui.theme.CodeGramThemeTokens
import java.io.File

private val ApkGreen = Color(0xFF10B981)

/**
 * Refined in-chat APK Artifact Card with real-state lifecycle:
 * `Download` -> `Downloading XX%` -> `Install` -> `Open App` / `Update`.
 *
 * Auto-detects installed app status on load, `ON_RESUME`, and dynamic package broadcasts
 * (`ACTION_PACKAGE_ADDED`, `ACTION_PACKAGE_REPLACED`, `ACTION_PACKAGE_REMOVED`).
 */
@Composable
fun ApkArtifactCard(
    meta: ApkArtifactMeta,
    isDownloading: Boolean,
    downloadPercent: Int,
    errorMessage: String = "",
    onDownload: () -> Unit,
    onInstall: (ApkArtifactMeta) -> Unit,
    onOpenApp: (String) -> Unit,
    onOpenCiUrl: (String) -> Unit = {},
    modifier: Modifier = Modifier
) {
    val c = CodeGramThemeTokens.colors
    val ctx = LocalContext.current
    val lifecycleOwner = LocalLifecycleOwner.current

    val stagedExists = remember(meta.stagedPath) {
        meta.stagedPath.isNotBlank() && File(meta.stagedPath).let { it.isFile && it.length() > 0L }
    }
    var installedVersionCode by remember(meta.packageName) {
        mutableStateOf(ApkArtifactStateMachine.getInstalledVersionCode(ctx, meta.packageName))
    }

    // Re-check installed app version on ON_RESUME and package add/replace/remove broadcasts
    DisposableEffect(lifecycleOwner, meta.packageName) {
        val observer = LifecycleEventObserver { _, event ->
            if (event == Lifecycle.Event.ON_RESUME && meta.packageName.isNotBlank()) {
                installedVersionCode = ApkArtifactStateMachine.getInstalledVersionCode(ctx, meta.packageName)
            }
        }
        lifecycleOwner.lifecycle.addObserver(observer)

        val receiver = object : BroadcastReceiver() {
            override fun onReceive(context: Context?, intent: Intent?) {
                val changedPkg = intent?.data?.schemeSpecificPart
                if (meta.packageName.isNotBlank() && changedPkg == meta.packageName) {
                    installedVersionCode = ApkArtifactStateMachine.getInstalledVersionCode(ctx, meta.packageName)
                }
            }
        }
        val filter = IntentFilter().apply {
            addAction(Intent.ACTION_PACKAGE_ADDED)
            addAction(Intent.ACTION_PACKAGE_REPLACED)
            addAction(Intent.ACTION_PACKAGE_REMOVED)
            addDataScheme("package")
        }
        runCatching {
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
                ctx.registerReceiver(receiver, filter, Context.RECEIVER_EXPORTED)
            } else {
                ctx.registerReceiver(receiver, filter)
            }
        }

        onDispose {
            lifecycleOwner.lifecycle.removeObserver(observer)
            runCatching { ctx.unregisterReceiver(receiver) }
        }
    }

    val status = ApkArtifactStateMachine.resolveStatus(
        isDownloading = isDownloading,
        stagedFileExists = stagedExists,
        apkVersionCode = meta.apkVersionCode,
        installedVersionCode = installedVersionCode
    )

    val animatedProgress by animateFloatAsState(
        targetValue = (downloadPercent.coerceIn(0, 100) / 100f),
        animationSpec = tween(220),
        label = "apkDownloadPct"
    )

    val borderColor = when (status) {
        ApkCardStatus.OPEN_APP, ApkCardStatus.INSTALL -> ApkGreen.copy(alpha = 0.5f)
        ApkCardStatus.UPDATE, ApkCardStatus.DOWNLOADING -> c.accent.copy(alpha = 0.55f)
        ApkCardStatus.NOT_DOWNLOADED -> c.borderStrong.copy(alpha = 0.78f)
    }

    Surface(
        shape = RoundedCornerShape(14.dp),
        color = if (c.isDark) Color(0xFF0E1420) else c.card,
        border = BorderStroke(1.dp, borderColor),
        modifier = modifier.fillMaxWidth()
    ) {
        Column(
            modifier = Modifier.padding(horizontal = 13.dp, vertical = 12.dp),
            verticalArrangement = Arrangement.spacedBy(9.dp)
        ) {
            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(10.dp)
            ) {
                Box(
                    modifier = Modifier
                        .size(38.dp)
                        .clip(RoundedCornerShape(10.dp))
                        .background(
                            when (status) {
                                ApkCardStatus.OPEN_APP, ApkCardStatus.INSTALL -> ApkGreen.copy(alpha = if (c.isDark) 0.16f else 0.12f)
                                else -> c.accent.copy(alpha = if (c.isDark) 0.16f else 0.12f)
                            }
                        ),
                    contentAlignment = Alignment.Center
                ) {
                    CodeGramSvgIcon(
                        resId = if (status == ApkCardStatus.OPEN_APP) R.drawable.ic_check_circle else R.drawable.ic_download,
                        contentDescription = "APK Artifact",
                        size = 19.dp,
                        tint = if (status == ApkCardStatus.OPEN_APP || status == ApkCardStatus.INSTALL) ApkGreen else c.accent
                    )
                }

                Column(modifier = Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
                    Text(
                        text = meta.fileName,
                        color = c.textPrimary,
                        fontSize = 13.5.sp,
                        fontFamily = FontFamily.Monospace,
                        fontWeight = FontWeight.SemiBold,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis
                    )
                    val subtitleParts = buildList {
                        add("Run #${meta.runNumber}")
                        if (meta.sizeBytes > 0L) add(GitHubCiAutomation.formatFileSize(meta.sizeBytes))
                        add(meta.branch.ifBlank { "main" })
                    }
                    Text(
                        text = subtitleParts.joinToString(" · "),
                        color = c.textMuted,
                        fontSize = 11.5.sp,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis
                    )
                }
            }

            if (status == ApkCardStatus.DOWNLOADING) {
                Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
                    Box(
                        modifier = Modifier
                            .fillMaxWidth()
                            .height(5.dp)
                            .clip(RoundedCornerShape(999.dp))
                            .background(c.border.copy(alpha = 0.55f))
                    ) {
                        Box(
                            modifier = Modifier
                                .fillMaxWidth(animatedProgress.coerceIn(0.03f, 1f))
                                .height(5.dp)
                                .clip(RoundedCornerShape(999.dp))
                                .background(c.accent)
                        )
                    }
                    Text(
                        text = "Downloading ${downloadPercent.coerceIn(0, 100)}%\u2026",
                        color = c.accent,
                        fontSize = 11.5.sp,
                        fontFamily = FontFamily.Monospace
                    )
                }
            }

            if (errorMessage.isNotBlank() && status == ApkCardStatus.NOT_DOWNLOADED) {
                Text(
                    text = errorMessage,
                    color = c.danger,
                    fontSize = 11.5.sp,
                    maxLines = 2,
                    overflow = TextOverflow.Ellipsis
                )
            }

            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(8.dp),
                verticalAlignment = Alignment.CenterVertically
            ) {
                AnimatedContent(
                    targetState = status,
                    transitionSpec = { fadeIn(tween(160)) togetherWith fadeOut(tween(130)) },
                    modifier = Modifier.weight(1f),
                    label = "apkPrimaryAction"
                ) { st ->
                    val (label, bgColor, iconRes, enabled) = when (st) {
                        ApkCardStatus.NOT_DOWNLOADED -> Quad("Download", c.accent, R.drawable.ic_download, true)
                        ApkCardStatus.DOWNLOADING -> Quad("Downloading\u2026", c.ctaDisabled, R.drawable.ic_download, false)
                        ApkCardStatus.INSTALL -> Quad("Install", ApkGreen, R.drawable.ic_check_circle, true)
                        ApkCardStatus.UPDATE -> Quad("Update", c.accent, R.drawable.ic_download, true)
                        ApkCardStatus.OPEN_APP -> Quad("Open App", ApkGreen, R.drawable.ic_external_link, true)
                    }
                    Surface(
                        shape = RoundedCornerShape(10.dp),
                        color = bgColor,
                        modifier = Modifier
                            .fillMaxWidth()
                            .height(38.dp)
                            .pressScaleAnimation(enabled = enabled, pressedScale = 0.97f)
                            .clip(RoundedCornerShape(10.dp))
                            .clickable(enabled = enabled) {
                                when (st) {
                                    ApkCardStatus.NOT_DOWNLOADED -> onDownload()
                                    ApkCardStatus.INSTALL, ApkCardStatus.UPDATE -> onInstall(meta)
                                    ApkCardStatus.OPEN_APP -> onOpenApp(meta.packageName)
                                    ApkCardStatus.DOWNLOADING -> Unit
                                }
                            }
                    ) {
                        Row(
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.Center
                        ) {
                            CodeGramSvgIcon(iconRes, null, size = 15.dp, tint = Color.White)
                            Spacer(modifier = Modifier.width(6.dp))
                            Text(label, color = Color.White, fontSize = 13.sp, fontWeight = FontWeight.SemiBold)
                        }
                    }
                }

                if (status == ApkCardStatus.UPDATE && meta.packageName.isNotBlank()) {
                    Surface(
                        shape = RoundedCornerShape(10.dp),
                        color = c.chip,
                        border = BorderStroke(1.dp, c.border),
                        modifier = Modifier
                            .height(38.dp)
                            .pressScaleAnimation(pressedScale = 0.95f)
                            .clip(RoundedCornerShape(10.dp))
                            .clickable { onOpenApp(meta.packageName) }
                    ) {
                        Box(
                            modifier = Modifier.padding(horizontal = 12.dp),
                            contentAlignment = Alignment.Center
                        ) {
                            Text("Open", color = c.textPrimary, fontSize = 12.5.sp, fontWeight = FontWeight.Medium)
                        }
                    }
                }

                if (meta.htmlUrl.isNotBlank()) {
                    Surface(
                        shape = RoundedCornerShape(10.dp),
                        color = c.chip,
                        border = BorderStroke(1.dp, c.border),
                        modifier = Modifier
                            .height(38.dp)
                            .pressScaleAnimation(pressedScale = 0.95f)
                            .clip(RoundedCornerShape(10.dp))
                            .clickable { onOpenCiUrl(meta.htmlUrl) }
                    ) {
                        Box(
                            modifier = Modifier.padding(horizontal = 10.dp),
                            contentAlignment = Alignment.Center
                        ) {
                            Text("CI", color = c.textMuted, fontSize = 12.sp, fontWeight = FontWeight.SemiBold)
                        }
                    }
                }
            }

            if (meta.savedDisplayPath.isNotBlank() && stagedExists) {
                Text(
                    text = "Saved: ${meta.savedDisplayPath}",
                    color = c.textMuted.copy(alpha = 0.85f),
                    fontSize = 11.sp,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis
                )
            }
        }
    }
}

private data class Quad<A, B, C, D>(val first: A, val second: B, val third: C, val fourth: D)
