package com.codegram.android.ui.chat

import androidx.activity.compose.BackHandler
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.Crossfade
import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.CubicBezierEasing
import androidx.compose.animation.core.LinearEasing
import androidx.compose.animation.core.RepeatMode
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.expandVertically
import androidx.compose.animation.scaleIn
import androidx.compose.animation.scaleOut
import androidx.compose.animation.shrinkVertically
import androidx.compose.animation.slideInVertically
import androidx.compose.animation.slideOutVertically
import androidx.compose.animation.togetherWith
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.ime
import androidx.compose.foundation.layout.navigationBars
import androidx.compose.foundation.layout.statusBars
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.snapshotFlow
import androidx.compose.ui.platform.LocalDensity
import coil.compose.AsyncImage
import coil.request.ImageRequest
import androidx.compose.material3.SnackbarDuration
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Brush
import androidx.core.content.ContextCompat
import com.codegram.android.data.ApkArtifactMeta
import com.codegram.android.data.ApkArtifactStateMachine
import com.codegram.android.data.CanvasArtifact
import com.codegram.android.data.CanvasArtifactLogic
import com.codegram.android.data.ChatCopyButtonPolicy
import com.codegram.android.data.ChatModeClutterFilter
import com.codegram.android.data.ComposerPlusPopoverLogic
import com.codegram.android.data.ComposerPlusPopoverState
import com.codegram.android.data.DeliverableCardState
import com.codegram.android.data.DeliverableCardTransitionLogic
import com.codegram.android.data.DeliverableFile
import com.codegram.android.data.LinkSanitizer
import com.codegram.android.data.RealThoughtHoldTracker
import com.codegram.android.data.DeliverableManager
import com.codegram.android.data.GeneratedImageExtractor
import com.codegram.android.data.GitHubCiAutomation
import com.codegram.android.data.HomeHeroCopyProvider
import com.codegram.android.data.InputBarPlanCardLogic
import com.codegram.android.data.InterviewParser
import com.codegram.android.data.PasteDetectionLogic
import com.codegram.android.data.PastedPromptBlock
import com.codegram.android.data.SessionMode
import com.codegram.android.data.SessionModeLogic
import kotlinx.coroutines.launch
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.gestures.detectTransformGestures
import androidx.compose.foundation.gestures.scrollBy
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.IntrinsicSize
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.ui.text.TextRange
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.TextFieldValue
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.platform.LocalContext
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalClipboardManager
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.text.withStyle
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.codegram.android.R
import com.codegram.android.data.AgentId
import com.codegram.android.data.ApprovalPolicy
import com.codegram.android.data.ChatAttachment
import com.codegram.android.data.ChatMessage
import com.codegram.android.data.ContextEstimator
import com.codegram.android.data.EffortLevel
import com.codegram.android.data.FileDiff
import com.codegram.android.data.GreetingFormatter
import com.codegram.android.data.ModelOption
import com.codegram.android.data.MultiPhotoSelectionLogic
import com.codegram.android.data.ProjectPillFormatter
import com.codegram.android.data.SmartScrollLogic
import com.codegram.android.data.ChecklistBarPolicy
import com.codegram.android.data.StepStatus
import com.codegram.android.data.TaskChecklistItem
import com.codegram.android.data.ThoughtDisplayLogic
import com.codegram.android.data.ThoughtDisplayMode
import com.codegram.android.data.ToolStep
import com.codegram.android.data.TurnReplayDedupLogic
import com.codegram.android.data.TurnActivityFormatter
import com.codegram.android.data.UnifiedDiffParser
import com.codegram.android.ui.components.CodeGramFloatingToast
import com.codegram.android.ui.components.CodeGramSvgIcon
import com.codegram.android.ui.components.formatDurationSec
import com.codegram.android.ui.components.pressScaleAnimation
import com.codegram.android.ui.theme.AmbientGlowBackground
import com.codegram.android.ui.theme.CodeGramSprings
import com.codegram.android.ui.theme.CodeGramThemeTokens
import com.codegram.android.ui.theme.LocalCodeGramReduceMotion
import com.codegram.android.ui.theme.bouncyPressScale
import com.codegram.android.ui.theme.sapphireCardShimmer
import com.codegram.android.ui.theme.sapphireTextShimmer
import kotlinx.coroutines.launch
import java.util.Calendar
import kotlinx.coroutines.flow.StateFlow
import com.codegram.android.pty.PromptQueueState
import com.codegram.android.pty.QueuedPrompt

/**
 * Flagship clean mobile Chat screen:
 *   - NO fake "CG" profile icon anywhere.
 *   - NO permission/shield icon in the composer input bar.
 *   - Floating project pill directly above the 2-row rounded OLED composer.
 */
@OptIn(ExperimentalFoundationApi::class)
@Composable
fun ChatScreen(
    activeAgentId: AgentId,
    activeConversationId: String? = null,
    activeConversationTitle: String?,
    initialScrollIndex: Int? = null,
    initialScrollOffset: Int = 0,
    onScrollPositionChanged: (Int, Int) -> Unit = { _, _ -> },
    sessionMode: SessionMode = SessionMode.CHAT,
    onSelectSessionMode: (SessionMode) -> Unit = {},
    messages: List<ChatMessage>,
    isLoadingMessages: Boolean = false,
    attachments: List<ChatAttachment>,
    isGenerating: Boolean,
    isStopping: Boolean = false,
    isListeningVoice: Boolean,
    liveVoiceState: com.codegram.android.runtime.LiveVoiceState = com.codegram.android.runtime.LiveVoiceState(),
    onCancelVoice: () -> Unit = {},
    onStopVoice: () -> Unit = {},
    onSendVoice: () -> Unit = {},
    onVoiceScreenDispose: () -> Unit = {},
    activeConversationPinned: Boolean = false,
    activeConversationArchived: Boolean = false,
    statusToast: String?,
    workspacePath: String,
    githubRepoSlug: String,
    activeBranch: String = "Default",
    repoLocked: Boolean = false,
    profileDisplayName: String?,
    draftText: String,
    pastedBlocks: List<PastedPromptBlock> = emptyList(),
    draftHydrationVersion: Int = 0,
    queueStateFlow: StateFlow<PromptQueueState>? = null,
    promotingPromptFlow: StateFlow<QueuedPrompt?>? = null,
    isSendNextBlocked: Boolean = false,
    onEditQueuedPrompt: (String) -> Unit = {},
    onRemoveQueuedPrompt: (String) -> Unit = {},
    onSendNextQueuedPrompt: () -> Unit = {},
    onAddPastedBlock: (PastedPromptBlock) -> Unit = {},
    onRemovePastedBlock: (String) -> Unit = {},
    selectedModelLabel: String,
    selectedModelId: String,
    selectedEffort: EffortLevel,
    availableModels: List<ModelOption>,
    rawModels: List<ModelOption> = emptyList(),
    isRefreshingModels: Boolean,
    modelDiscoveryError: String? = null,
    workspaceFiles: List<String>,
    enabledSkills: List<com.codegram.android.data.SkillItem> = emptyList(),
    onDraftChange: (String) -> Unit,
    onOpenDrawer: () -> Unit,
    onNewChat: () -> Unit,
    onOpenTerminal: () -> Unit,
    onOpenFilesSection: () -> Unit = {},
    onOpenGitSection: () -> Unit = {},
    onOpenPreviewSection: () -> Unit = {},
    isCurrentProjectGitRepo: Boolean = false,
    isPreviewReady: Boolean = false,
    runningTerminalJobs: Int = 0,
    onOpenFolderPicker: () -> Unit,
    onOpenBranchPicker: () -> Unit = {},
    onOpenFilePreview: (String) -> Unit,
    onMessageLongPress: (ChatMessage) -> Unit,
    onRegenerateMessage: (ChatMessage) -> Unit = {},
    onDeleteImageAttachment: (String, String) -> Unit = { _, _ -> },
    onConversationMenuAction: (String) -> Unit,
    onOpenTurnActivity: (List<ToolStep>) -> Unit = {},
    onOpenReviewChanges: () -> Unit = {},
    onOpenDeliverable: (DeliverableFile) -> Unit = {},
    onOpenCanvasArtifact: (CanvasArtifact) -> Unit = {},
    onDownloadDeliverable: (DeliverableFile) -> Unit = {},
    onOpenHtmlPreview: (String) -> Unit = {},
    resolveHostFile: (String) -> java.io.File? = { null },
    apkArtifacts: Map<String, ApkArtifactMeta> = emptyMap(),
    apkDownloadProgress: Map<String, Int> = emptyMap(),
    apkDownloadErrors: Map<String, String> = emptyMap(),
    onDownloadApkArtifact: (ApkArtifactMeta) -> Unit = {},
    onInstallApkArtifact: (ApkArtifactMeta) -> Unit = {},
    onOpenInstalledApp: (String) -> Unit = {},
    liveBrowserState: com.codegram.android.runtime.LiveBrowserController.LiveUiState =
        com.codegram.android.runtime.LiveBrowserController.LiveUiState(),
    liveBrowserController: com.codegram.android.runtime.LiveBrowserController? = null,
    onOpenCiUrl: (String) -> Unit = {},
    activeCiStatus: String = "",
    isBackgroundBuildActive: Boolean = false,
    buildCompletedSteps: Int = 0,
    buildTotalSteps: Int = 0,
    onOpenBuildStatus: () -> Unit = {},
    livePlanItems: List<TaskChecklistItem> = emptyList(),
    subagents: List<com.codegram.android.data.SubagentTaskInfo> = emptyList(),
    taskExecutionTrees: Map<String, com.codegram.android.data.TaskExecutionTreeState> = emptyMap(),
    liveStatusFlow: kotlinx.coroutines.flow.StateFlow<String>? = null,
    activeTurnStartedAtFlow: kotlinx.coroutines.flow.StateFlow<Long>? = null,
    onOpenTaskFileInEditor: (String) -> Unit = onOpenFilePreview,
    hasPendingInterviewConfirmation: Boolean = false,
    onConfirmPendingInterview: () -> Unit = {},
    onOpenInterviewFallback: (String, String) -> Unit = { _, _ -> },
    onRetryInterviewFallback: (String) -> Unit = {},
    onSkipInterviewFallback: (String) -> Unit = {},
    onOpenFilesSheet: () -> Unit = {},
    onOpenSubagentsSheet: () -> Unit = {},
    onReconnectStream: () -> Unit = {},
    onAttachImage: () -> Unit,
    onCaptureCamera: () -> Unit,
    onAttachFile: () -> Unit,
    browserEnabled: Boolean = false,
    onToggleBrowser: () -> Unit = {},
    liveBrowserState: com.codegram.android.runtime.LiveBrowserController.LiveUiState =
        com.codegram.android.runtime.LiveBrowserController.LiveUiState(),
    liveBrowserController: com.codegram.android.runtime.LiveBrowserController? = null,
    onLoadWorkspaceFiles: () -> Unit,
    onRunGitStatus: () -> Unit,
    onSelectModel: (String) -> Unit,
    onSelectEffort: (EffortLevel) -> Unit,
    onRefreshModels: () -> Unit,
    onToggleVoiceInput: () -> Unit,
    onRemoveAttachment: (String) -> Unit,
    onSendPrompt: (String) -> Unit,
    onStop: () -> Unit,
    onUndo: (ChatMessage) -> Unit,
    onDismissToast: () -> Unit,
    onSelectAgent: (AgentId) -> Unit = {},
    liveContextPercent: Int = 0,
    approvalPolicy: ApprovalPolicy = ApprovalPolicy.AUTO_EDIT,
    onToggleApprovalPolicy: () -> Unit = {},
    onSelectApprovalPolicy: (ApprovalPolicy) -> Unit = { _ -> onToggleApprovalPolicy() },
    workspaceSwitcherSlot: @Composable () -> Unit = {},
    contextualWorkspaceSlot: @Composable () -> Unit = {},
    builtApkSlot: @Composable () -> Unit = {},
    hasPendingApproval: Boolean = false,
    pendingApprovalSlot: @Composable () -> Unit = {}
) {
    val c = CodeGramThemeTokens.colors
    val haptics = LocalHapticFeedback.current
    val isActiveConversation = messages.isNotEmpty() || !activeConversationTitle.isNullOrBlank()
    val latestOnVoiceScreenDispose by rememberUpdatedState(onVoiceScreenDispose)
    DisposableEffect(Unit) {
        onDispose {
            latestOnVoiceScreenDispose()
        }
    }
    val uniqueMessages = remember(messages) { messages.distinctBy { it.id } }
    val queueState = queueStateFlow?.collectAsState()?.value ?: PromptQueueState()
    val promotingItem = promotingPromptFlow?.collectAsState()?.value
    val isRunningOrHandoff = isGenerating || promotingItem != null
    val stopTapGuard = remember { ComposerActionButtonLogic.StopTapGuard() }
    val scrollSessionKey = activeConversationId ?: uniqueMessages.firstOrNull()?.conversationId
    val turnContentLatch = remember(scrollSessionKey) { TurnContentLatch() }
    val promotedMessageIds = remember(scrollSessionKey) { mutableSetOf<String>() }
    if (promotingItem != null) {
        promotedMessageIds.add(promotingItem.id)
    }
    queueState.items.forEach { promotedMessageIds.add(it.id) }
    val isPromotingUninserted = promotingItem != null && uniqueMessages.none { it.id == promotingItem.id }
    val lastMsgForTurn = uniqueMessages.lastOrNull()
    val activeAssistantMsg = if (isPromotingUninserted) null else lastMsgForTurn?.takeIf { it.role == "assistant" }
    val activeUserForTurn = if (isPromotingUninserted) {
        null
    } else if (activeAssistantMsg != null) {
        uniqueMessages.lastOrNull { it.role == "user" }
    } else {
        lastMsgForTurn?.takeIf { it.role == "user" }
    }
    val activeTurnId = when {
        isPromotingUninserted -> promotingItem!!.id
        activeUserForTurn != null -> activeUserForTurn.id
        activeAssistantMsg != null -> activeAssistantMsg.id
        else -> null
    }
    val activeTaskTree = if (sessionMode == SessionMode.TASK && activeAssistantMsg != null) {
        taskExecutionTrees[activeAssistantMsg.id]
    } else null
    val isTaskTerminal = activeTaskTree != null &&
        activeTaskTree.status != com.codegram.android.data.TaskRunStatus.RUNNING
    val isActiveTurnRunning = isPromotingUninserted || (isGenerating && !isTaskTerminal)
    val activeUserPromptForTurn = remember(uniqueMessages, activeAssistantMsg?.id) {
        if (activeAssistantMsg != null) GeneratedImageExtractor.findPromptForRegenerate(uniqueMessages, activeAssistantMsg) else ""
    }
    val activeDisplayContent = remember(activeAssistantMsg?.id, activeAssistantMsg?.content, isActiveTurnRunning, sessionMode) {
        val msg = activeAssistantMsg ?: return@remember ""
        val strippedMemory = com.codegram.android.data.MemoryMarkerLogic.stripMemoryMarkers(msg.content, isStreaming = isActiveTurnRunning)
        val strippedTitle = com.codegram.android.data.ChatTitleMarkerLogic.stripTitleMarkers(strippedMemory, isStreaming = isActiveTurnRunning)
        val strippedImages = GeneratedImageExtractor.stripImageLinks(strippedTitle)
        val sanitized = com.codegram.android.data.InterviewBlockSanitizer.sanitizeForDisplay(strippedImages)
        LinkSanitizer.stripBrokenFileLinks(
            ChatModeClutterFilter.stripChatModePathsAndNoise(sanitized, sessionMode)
        )
    }
    val activeLiveImageState = remember(
        activeAssistantMsg?.id,
        activeAssistantMsg?.toolSteps,
        activeAssistantMsg?.attachments,
        activeAssistantMsg?.currentThoughtHeading,
        activeAssistantMsg?.content,
        activeUserPromptForTurn,
        isActiveTurnRunning
    ) {
        activeAssistantMsg?.let { GeneratedImageExtractor.resolveLiveImageState(it, isActiveTurnRunning, activeUserPromptForTurn) }
    }
    val activeHasInProgressInterview = remember(activeAssistantMsg?.id, activeAssistantMsg?.content, isActiveTurnRunning) {
        activeAssistantMsg != null && isActiveTurnRunning &&
            com.codegram.android.data.InterviewBlockSanitizer.containsInProgressInterviewBlock(activeAssistantMsg.content)
    }
    val activeHasUnparsedInterview = remember(activeAssistantMsg?.id, activeAssistantMsg?.content, isActiveTurnRunning) {
        activeAssistantMsg != null && !isActiveTurnRunning &&
            com.codegram.android.data.InterviewBlockSanitizer.containsUnparsedInterviewBlock(activeAssistantMsg.content)
    }
    val activeHasGeneratedImages = remember(activeAssistantMsg?.id, activeAssistantMsg?.attachments, activeAssistantMsg?.createdAt) {
        val msg = activeAssistantMsg ?: return@remember false
        GeneratedImageExtractor.deduplicateImageAttachments(msg.attachments).any { att ->
            if (!att.isImage || att.hostPath.isBlank()) return@any false
            val srcFile = att.guestPath.takeIf { it.isNotBlank() }?.let { resolveHostFile(it) }
            val checkFile = if (srcFile != null && srcFile.isFile) srcFile else java.io.File(att.hostPath)
            checkFile.isFile && TurnReplayDedupLogic.isFileFromCurrentTurn(checkFile.lastModified(), msg.createdAt)
        }
    }
    val activeCardState = remember(
        sessionMode,
        isActiveTurnRunning,
        activeUserPromptForTurn,
        activeAssistantMsg?.toolSteps,
        activeAssistantMsg?.deliverables
    ) {
        val msg = activeAssistantMsg ?: return@remember DeliverableCardState.Hidden
        DeliverableCardTransitionLogic.resolveCardState(
            sessionMode = sessionMode,
            isStreaming = isActiveTurnRunning,
            userPrompt = activeUserPromptForTurn,
            toolSteps = msg.toolSteps,
            readyArtifact = msg.deliverables.firstOrNull()
        )
    }
    val activeHasTaskTreeContent = sessionMode == SessionMode.TASK &&
        ActiveTurnContentPolicy.hasTaskTreeContent(activeTaskTree)
    val activeHasDiffCard = activeAssistantMsg != null &&
        sessionMode == SessionMode.TASK &&
        ChatModeClutterFilter.shouldShowDiffCard(sessionMode, activeAssistantMsg.diffs.size)
    val activeHasLegacyToolCard = activeAssistantMsg != null &&
        !(sessionMode == SessionMode.TASK && activeTaskTree != null && (isActiveTurnRunning || activeTaskTree.hasAnyRealData)) &&
        ChatModeClutterFilter.shouldShowCollapsedActivityHeader(
            sessionMode = sessionMode,
            hasActivitySteps = ChatDisplayGuards.shouldShowActivityCard(activeAssistantMsg.toolSteps),
            isStreaming = isActiveTurnRunning || isBackgroundBuildActive
        )
    val activeHasVisibleAssistantBody = !isPromotingUninserted && activeAssistantMsg != null && (
        activeDisplayContent.isNotBlank() ||
            activeCardState !is DeliverableCardState.Hidden ||
            activeAssistantMsg.deliverables.isNotEmpty() ||
            activeHasGeneratedImages ||
            activeLiveImageState?.showErrorOrCancelled == true ||
            activeHasUnparsedInterview ||
            activeHasTaskTreeContent ||
            activeHasDiffCard ||
            activeHasLegacyToolCard ||
            activeAssistantMsg.buildMilestones.isNotEmpty()
    )
    val activeRawHasContent = if (isPromotingUninserted) {
        false
    } else {
        ActiveTurnContentPolicy.evaluateRaw(
            displayContent = activeDisplayContent,
            hasDeliverableCard = activeCardState !is DeliverableCardState.Hidden || activeAssistantMsg?.deliverables?.isNotEmpty() == true,
            hasGeneratedImage = activeHasGeneratedImages,
            hasImageErrorOrCancelled = activeLiveImageState?.showErrorOrCancelled == true,
            hasImagePlaceholder = activeLiveImageState?.showPlaceholder == true,
            hasInProgressInterview = activeHasInProgressInterview,
            hasUnparsedInterview = activeHasUnparsedInterview,
            hasPendingApproval = hasPendingApproval,
            hasRealToolSteps = activeHasLegacyToolCard,
            hasTaskExecutionContent = activeHasTaskTreeContent,
            hasDiffCard = activeHasDiffCard,
            hasBuildMilestones = activeAssistantMsg?.buildMilestones?.isNotEmpty() == true
        )
    }
    val hasActiveTurnContent = remember(activeTurnId, activeRawHasContent, turnContentLatch) {
        turnContentLatch.resolveAndLatch(activeTurnId, activeRawHasContent)
    }
    val timelineItems = remember(
        uniqueMessages,
        queueState.items,
        promotingItem,
        activeTurnId,
        isActiveTurnRunning,
        hasActiveTurnContent,
        hasPendingApproval,
        activeHasVisibleAssistantBody
    ) {
        PromptQueueTimelineMerger.merge(
            messages = uniqueMessages,
            queueItems = queueState.items,
            promotingItem = promotingItem,
            activeTurnId = activeTurnId,
            isActiveTurnRunning = isActiveTurnRunning,
            hasActiveTurnContent = hasActiveTurnContent,
            hasPendingApproval = hasPendingApproval,
            hasVisibleActiveAssistantBody = activeHasVisibleAssistantBody
        )
    }
    val trailingQueuedCount = remember(timelineItems) {
        PromptQueueTimelineMerger.trailingQueuedCount(timelineItems)
    }
    val activeStatusRowItem = remember(timelineItems) {
        timelineItems.firstOrNull { it is ChatTimelineItem.StatusRowItem } as? ChatTimelineItem.StatusRowItem
    }
    val activeStatusIdx = remember(timelineItems) {
        timelineItems.indexOfFirst { it is ChatTimelineItem.StatusRowItem }
    }
    // Initialize LazyListState directly at the bottom item on frame 1 so opening any long thread
    // has ZERO slow animation and ZERO top-to-bottom flash.
    val listState = remember(scrollSessionKey) {
        val initialBottom = if (uniqueMessages.isNotEmpty()) {
            SmartScrollLogic.bottomItemIndex(uniqueMessages.size)
        } else 0
        LazyListState(firstVisibleItemIndex = initialBottom)
    }
    var hasDoneInitialJump by remember(scrollSessionKey) { mutableStateOf(false) }
    LaunchedEffect(listState, scrollSessionKey) {
        snapshotFlow { listState.firstVisibleItemIndex to listState.firstVisibleItemScrollOffset }
            .collect { (idx, off) ->
                if (!scrollSessionKey.isNullOrBlank() && uniqueMessages.isNotEmpty() && hasDoneInitialJump) {
                    onScrollPositionChanged(idx, off)
                }
            }
    }
    var autoFollowEnabled by remember(scrollSessionKey) { mutableStateOf(true) }
    var isProgrammaticScroll by remember(scrollSessionKey) { mutableStateOf(false) }
    var lastUserMessageIdSeen by remember(scrollSessionKey) { mutableStateOf<String?>(null) }

    var plusPopoverState by remember { mutableStateOf(ComposerPlusPopoverState()) }
    BackHandler(enabled = plusPopoverState.isOpen) {
        plusPopoverState = ComposerPlusPopoverLogic.onBackPressed(
            plusPopoverState,
            System.currentTimeMillis()
        )
    }
    var showMentionsSheet by remember { mutableStateOf(false) }
    var showActionsSheet by remember { mutableStateOf(false) }
    var showModelSheet by remember { mutableStateOf(false) }
    var showPermissionsMenu by remember { mutableStateOf(false) }
    var showProjectPillPopup by remember { mutableStateOf(false) }
    var previewImageAttachment by remember { mutableStateOf<ChatAttachment?>(null) }
    var previewPastedBlock by remember { mutableStateOf<PastedPromptBlock?>(null) }
    var activeSkillChips by remember { mutableStateOf<List<com.codegram.android.data.SkillItem>>(emptyList()) }
    var composerFieldValue by remember(draftHydrationVersion) {
        mutableStateOf(TextFieldValue(text = draftText, selection = TextRange(draftText.length)))
    }

    fun submitComposerPayload() {
        val hasPayload = composerFieldValue.text.isNotBlank() ||
            pastedBlocks.isNotEmpty() ||
            attachments.isNotEmpty() ||
            activeSkillChips.isNotEmpty()
        if (!hasPayload) return
        val chipPrefix = activeSkillChips
            .filter { chip ->
                !Regex("(?:^|\\s)/${Regex.escape(chip.id)}(?![A-Za-z0-9_-])").containsMatchIn(composerFieldValue.text)
            }
            .joinToString(" ") { "/${it.id}" }
        val finalPrompt = if (chipPrefix.isNotEmpty()) {
            "$chipPrefix ${composerFieldValue.text}".trim()
        } else {
            composerFieldValue.text
        }
        activeSkillChips = emptyList()
        // Keep the local field intact until ViewModel accepts the send/enqueue and bumps
        // draftHydrationVersion; early validation failures then preserve the user's draft.
        onSendPrompt(finalPrompt)
    }
    var overflowExpanded by remember { mutableStateOf(false) }
    val animatedMessageIds = remember { mutableSetOf<String>() }
    val reduceMotion = LocalCodeGramReduceMotion.current
    val scrollScope = androidx.compose.runtime.rememberCoroutineScope()
    val snackbarHostState = remember { SnackbarHostState() }
    val chatContext = LocalContext.current
    var pendingSaveAttachment by remember { mutableStateOf<ChatAttachment?>(null) }

    fun performSaveWithFeedback(att: ChatAttachment) {
        scrollScope.launch {
            val result = withContext(Dispatchers.IO) { saveImageToGallery(chatContext, att) }
            snackbarHostState.showSnackbar(
                message = result.message,
                duration = SnackbarDuration.Short
            )
        }
    }

    val storagePermLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.RequestPermission()
    ) { granted ->
        val pending = pendingSaveAttachment
        pendingSaveAttachment = null
        if (granted && pending != null) {
            performSaveWithFeedback(pending)
        } else {
            scrollScope.launch {
                snackbarHostState.showSnackbar(
                    message = "Storage permission is required to save images",
                    duration = SnackbarDuration.Short
                )
            }
        }
    }

    val requestSaveImage: (ChatAttachment) -> Unit = { att ->
        if (android.os.Build.VERSION.SDK_INT < android.os.Build.VERSION_CODES.Q &&
            ContextCompat.checkSelfPermission(
                chatContext,
                android.Manifest.permission.WRITE_EXTERNAL_STORAGE
            ) != android.content.pm.PackageManager.PERMISSION_GRANTED
        ) {
            pendingSaveAttachment = att
            storagePermLauncher.launch(android.Manifest.permission.WRITE_EXTERNAL_STORAGE)
        } else {
            performSaveWithFeedback(att)
        }
    }

    val estimatedCtx = remember(messages) { ContextEstimator.estimatePercent(messages) }
    val contextPercent = maxOf(estimatedCtx, liveContextPercent).coerceIn(0, 100)
    val contextWarning = ContextEstimator.shouldShowCompactWarning(contextPercent)
    val totalChangedFilesCount = remember(messages) { messages.flatMap { it.diffs }.map { it.file }.distinct().size }
    val projectLabel = remember(workspacePath, githubRepoSlug, activeBranch) {
        ProjectPillFormatter.formatLabel(workspacePath, githubRepoSlug, branch = activeBranch)
    }
    val hasProject = remember(workspacePath, githubRepoSlug) {
        ProjectPillFormatter.isProjectSelected(workspacePath, githubRepoSlug)
    }
    var lastChatHeroIdx by remember { mutableStateOf<Int?>(null) }
    var lastTaskHeroIdx by remember { mutableStateOf<Int?>(null) }
    val chatHeroEntry = remember(activeConversationTitle == null, sessionMode == SessionMode.CHAT) {
        val next = HomeHeroCopyProvider.pickNext(SessionMode.CHAT, lastChatHeroIdx)
        lastChatHeroIdx = next.first
        next.second
    }
    val taskHeroEntry = remember(activeConversationTitle == null, sessionMode == SessionMode.TASK) {
        val next = HomeHeroCopyProvider.pickNext(SessionMode.TASK, lastTaskHeroIdx)
        lastTaskHeroIdx = next.first
        next.second
    }
    val greeting = remember(profileDisplayName) {
        val hour = Calendar.getInstance().get(Calendar.HOUR_OF_DAY)
        GreetingFormatter.format(hour, profileDisplayName)
    }

    // 1. Restore saved scroll position when resuming an active/prior thread, otherwise jump to active target.
    LaunchedEffect(scrollSessionKey, uniqueMessages.isNotEmpty()) {
        if (uniqueMessages.isNotEmpty() && !hasDoneInitialJump) {
            val activeTargetIdx = PromptQueueTimelineMerger.activeScrollTargetIndex(timelineItems)
            val maxRestoreIdx = SmartScrollLogic.bottomItemIndex(timelineItems.size.coerceAtLeast(uniqueMessages.size))
            val savedIdx = initialScrollIndex?.takeIf { it > 0 }?.coerceIn(0, maxRestoreIdx)
            if (savedIdx != null) {
                runCatching { listState.scrollToItem(savedIdx, initialScrollOffset.coerceAtLeast(0)) }
                autoFollowEnabled = savedIdx >= (activeTargetIdx - 1).coerceAtLeast(0)
            } else {
                if (timelineItems.size == uniqueMessages.size) {
                    listState.scrollToItem(index = SmartScrollLogic.bottomItemIndex(uniqueMessages.size))
                } else {
                    listState.scrollToItem(index = activeTargetIdx)
                }
                autoFollowEnabled = true
            }
            hasDoneInitialJump = true
            lastUserMessageIdSeen = uniqueMessages.lastOrNull { it.role == "user" }?.id
        }
    }

    // 2. Pause live auto-follow cleanly when the user manually scrolls up; resume when back near bottom.
    //    When queued bubbles sit below the active response, near-bottom anchors to the active response/status row.
    LaunchedEffect(listState, scrollSessionKey, trailingQueuedCount) {
        snapshotFlow {
            Triple(
                listState.isScrollInProgress,
                listState.canScrollForward,
                listState.layoutInfo.visibleItemsInfo.lastOrNull()?.index ?: 0
            ) to listState.layoutInfo.totalItemsCount
        }.collect { (scrollState, totalLayoutItems) ->
            val (scrolling, canScrollFwd, lastVisibleIdx) = scrollState
            val effectiveTotalItems = (totalLayoutItems - trailingQueuedCount).coerceAtLeast(1)
            val effectiveCanScrollFwd = if (trailingQueuedCount > 0) lastVisibleIdx < effectiveTotalItems - 1 else canScrollFwd
            val nearBottom = SmartScrollLogic.isNearBottom(
                lastVisibleIndex = lastVisibleIdx,
                totalLayoutItems = effectiveTotalItems,
                canScrollForward = effectiveCanScrollFwd
            )
            if (nearBottom) {
                autoFollowEnabled = true
            } else if (scrolling && !isProgrammaticScroll) {
                autoFollowEnabled = false
            }
        }
    }

    // 3. Follow live streaming tokens, new messages, approval cards, and Task execution steps only when near bottom;
    //    follows the list end while hasContent == false (status row at bottom), and active content/status row once content starts.
    val lastMsg = uniqueMessages.lastOrNull()
    val lastTree = if (sessionMode == SessionMode.TASK && lastMsg != null) taskExecutionTrees[lastMsg.id] else null
    var liveRevealedCharCount by remember(scrollSessionKey) { mutableIntStateOf(0) }
    var lastAutoScrollAtMs by remember(scrollSessionKey) { mutableLongStateOf(0L) }
    var stopRequestedMsgId by remember(scrollSessionKey) { mutableStateOf<String?>(null) }
    LaunchedEffect(isGenerating, activeAssistantMsg?.id) {
        if (isGenerating && activeAssistantMsg != null && stopRequestedMsgId != null && stopRequestedMsgId != activeAssistantMsg.id) {
            stopRequestedMsgId = null
        }
    }
    val liveTailKey = listOf(
        uniqueMessages.size,
        (lastMsg?.content?.length ?: 0) + (lastMsg?.thoughtsText?.length ?: 0) + (lastMsg?.toolSteps?.size ?: 0),
        liveRevealedCharCount,
        (lastTree?.entries?.size ?: 0) + (lastTree?.planSteps?.size ?: 0) + (lastTree?.thought?.text?.length ?: 0) + (lastTree?.interimUpdates?.size ?: 0),
        if (hasPendingApproval) 1 else 0,
        if (hasActiveTurnContent) 1 else 0,
        activeStatusIdx,
        timelineItems.size
    )
    LaunchedEffect(liveTailKey, scrollSessionKey) {
        if (uniqueMessages.isEmpty()) return@LaunchedEffect
        val activeTargetIdx = PromptQueueTimelineMerger.activeScrollTargetIndex(timelineItems)
        if (lastMsg != null && lastMsg.role == "user" && lastMsg.id != lastUserMessageIdSeen) {
            val wasQueuedPromotion = lastMsg.id in promotedMessageIds
            lastUserMessageIdSeen = lastMsg.id
            if (!wasQueuedPromotion || autoFollowEnabled) {
                autoFollowEnabled = true
                isProgrammaticScroll = true
                try {
                    listState.animateScrollToItem(index = activeTargetIdx)
                } finally {
                    isProgrammaticScroll = false
                }
            }
            return@LaunchedEffect
        }
        if (hasDoneInitialJump && autoFollowEnabled && !listState.isScrollInProgress) {
            val nowMs = System.currentTimeMillis()
            val waitMs = 250L - (nowMs - lastAutoScrollAtMs)
            if (waitMs > 0L) {
                kotlinx.coroutines.delay(waitMs)
            }
            if (!autoFollowEnabled || listState.isScrollInProgress) return@LaunchedEffect
            lastAutoScrollAtMs = System.currentTimeMillis()
            isProgrammaticScroll = true
            try {
                listState.animateScrollToItem(index = activeTargetIdx)
            } finally {
                isProgrammaticScroll = false
            }
        }
    }

    // 4. Smoothly re-anchor to the active response when the soft keyboard opens while user is near the bottom.
    val imeBottomPx = WindowInsets.ime.getBottom(LocalDensity.current)
    var prevImeBottomPx by remember(scrollSessionKey) { mutableStateOf(imeBottomPx) }
    LaunchedEffect(imeBottomPx) {
        if (imeBottomPx > prevImeBottomPx && imeBottomPx > 0 && autoFollowEnabled && uniqueMessages.isNotEmpty()) {
            val activeTargetIdx = PromptQueueTimelineMerger.activeScrollTargetIndex(timelineItems)
            isProgrammaticScroll = true
            try {
                listState.animateScrollToItem(index = activeTargetIdx)
            } finally {
                isProgrammaticScroll = false
            }
        }
        prevImeBottomPx = imeBottomPx
    }

    AmbientGlowBackground {
        Box(modifier = Modifier.fillMaxSize()) {
            Column(
                modifier = Modifier
                    .fillMaxSize()
                    .statusBarsPadding()
                    .navigationBarsPadding()
                    .imePadding()
            ) {
                // Clean Top App Bar (ZERO fake "CG" badge, interactive Provider Switcher)
                if (!isActiveConversation) {
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(horizontal = 8.dp, vertical = 8.dp),
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        IconButton(onClick = onOpenDrawer) {
                            CodeGramSvgIcon(R.drawable.ic_menu, "Open menu", size = 24.dp, tint = c.textPrimary)
                        }
                        Spacer(modifier = Modifier.width(4.dp))
                        Row(
                            modifier = Modifier.weight(1f),
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            Text(
                                text = "CodeGram",
                                color = c.textPrimary,
                                fontSize = 18.sp,
                                fontWeight = FontWeight.SemiBold,
                                maxLines = 1
                            )
                        }
                        // Context-aware Pencil icon: strictly HIDDEN on Home (activeChatId == null)
                    }
                } else {
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(horizontal = 6.dp, vertical = 6.dp),
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        // Back arrow navigates straight to Home / New Chat (never opens Drawer).
                        IconButton(onClick = onNewChat) {
                            CodeGramSvgIcon(R.drawable.ic_back, "Back to Home", size = 22.dp, tint = c.textPrimary)
                        }
                        Column(modifier = Modifier.weight(1f)) {
                            Text(
                                text = activeConversationTitle ?: "Conversation",
                                color = c.textPrimary,
                                fontSize = 16.sp,
                                fontWeight = FontWeight.SemiBold,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis
                            )
                            // Strict Chat vs Task isolation: ZERO repo subtitle under normal Chat titles!
                            if (sessionMode == SessionMode.TASK) {
                                val subtitle = if (githubRepoSlug.isNotBlank()) githubRepoSlug else activeAgentId.displayName
                                Text(
                                    text = subtitle,
                                    color = c.textMuted,
                                    fontSize = 12.sp,
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis
                                )
                            }
                        }
                        IconButton(
                            onClick = {
                                haptics.performHapticFeedback(HapticFeedbackType.LongPress)
                                onNewChat()
                            }
                        ) {
                            CodeGramSvgIcon(R.drawable.ic_new_chat, "New chat", size = 20.dp, tint = c.textPrimary)
                        }
                        Box {
                            IconButton(onClick = { overflowExpanded = true }) {
                                CodeGramSvgIcon(R.drawable.ic_more_vert, "Conversation menu", size = 22.dp, tint = c.textPrimary)
                            }
                            val menuActions = remember(sessionMode) {
                                com.codegram.android.data.OverflowMenuPolicy.actionsFor(sessionMode)
                            }
                            val chatClipboard = LocalClipboardManager.current
                            val canCopyFullChat = uniqueMessages.isNotEmpty()
                            androidx.compose.material3.DropdownMenu(
                                expanded = overflowExpanded,
                                onDismissRequest = { overflowExpanded = false },
                                offset = androidx.compose.ui.unit.DpOffset(0.dp, 6.dp),
                                shape = RoundedCornerShape(16.dp),
                                containerColor = if (c.isDark) Color(0xFF0D1322) else Color.White,
                                border = BorderStroke(1.dp, if (c.isDark) Color(0xFF23304F) else c.border)
                            ) {
                                if (canCopyFullChat) {
                                    androidx.compose.material3.DropdownMenuItem(
                                        text = { Text("Copy full chat", color = c.textPrimary, fontSize = 14.sp, fontWeight = FontWeight.Medium) },
                                        leadingIcon = { CodeGramSvgIcon(R.drawable.ic_copy, null, size = 17.dp, tint = c.textPrimary) },
                                        onClick = {
                                            overflowExpanded = false
                                            val md = com.codegram.android.data.ChatBranchHelper.formatFullChatMarkdown(uniqueMessages)
                                            if (md.isNotBlank()) {
                                                chatClipboard.setText(AnnotatedString(md))
                                                haptics.performHapticFeedback(HapticFeedbackType.TextHandleMove)
                                                scrollScope.launch {
                                                    snackbarHostState.showSnackbar("Full chat copied", duration = SnackbarDuration.Short)
                                                }
                                            }
                                        }
                                    )
                                }
                                menuActions.forEach { actionId ->
                                    when (actionId) {
                                        com.codegram.android.data.OverflowMenuActionId.REVIEW_CHANGES -> {
                                            androidx.compose.material3.DropdownMenuItem(
                                                text = { Text("Review Changes", color = c.textPrimary, fontSize = 14.sp, fontWeight = FontWeight.Medium) },
                                                leadingIcon = { CodeGramSvgIcon(R.drawable.ic_code, null, size = 17.dp, tint = c.textPrimary) },
                                                onClick = { overflowExpanded = false; onOpenReviewChanges() }
                                            )
                                        }
                                        com.codegram.android.data.OverflowMenuActionId.FILES -> {
                                            androidx.compose.material3.DropdownMenuItem(
                                                text = { Text("Files ($totalChangedFilesCount)", color = c.textPrimary, fontSize = 14.sp, fontWeight = FontWeight.Medium) },
                                                leadingIcon = { CodeGramSvgIcon(R.drawable.ic_file_code, null, size = 17.dp, tint = c.textPrimary) },
                                                onClick = { overflowExpanded = false; onOpenFilesSheet() }
                                            )
                                        }
                                        com.codegram.android.data.OverflowMenuActionId.SUBAGENTS -> {
                                            androidx.compose.material3.DropdownMenuItem(
                                                text = {
                                                    Text(
                                                        if (subagents.isNotEmpty()) "Subagents (${subagents.size})" else "Subagents",
                                                        color = c.textPrimary,
                                                        fontSize = 14.sp,
                                                        fontWeight = FontWeight.Medium
                                                    )
                                                },
                                                leadingIcon = { CodeGramSvgIcon(R.drawable.ic_layers, null, size = 17.dp, tint = c.textPrimary) },
                                                onClick = { overflowExpanded = false; onOpenSubagentsSheet() }
                                            )
                                        }
                                        com.codegram.android.data.OverflowMenuActionId.RECONNECT_STREAM -> {
                                            androidx.compose.material3.DropdownMenuItem(
                                                text = { Text("Reconnect Stream", color = c.textPrimary, fontSize = 14.sp, fontWeight = FontWeight.Medium) },
                                                leadingIcon = { CodeGramSvgIcon(R.drawable.ic_refresh, null, size = 17.dp, tint = c.textPrimary) },
                                                onClick = { overflowExpanded = false; onReconnectStream() }
                                            )
                                            Box(
                                                modifier = Modifier
                                                    .fillMaxWidth()
                                                    .padding(horizontal = 12.dp, vertical = 4.dp)
                                                    .height(1.dp)
                                                    .background(c.border.copy(alpha = 0.7f))
                                            )
                                        }
                                        com.codegram.android.data.OverflowMenuActionId.RENAME -> {
                                            androidx.compose.material3.DropdownMenuItem(
                                                text = { Text("Rename", color = c.textPrimary, fontSize = 14.sp, fontWeight = FontWeight.Medium) },
                                                leadingIcon = { CodeGramSvgIcon(R.drawable.ic_new_chat, null, size = 17.dp, tint = c.textPrimary) },
                                                onClick = { overflowExpanded = false; onConversationMenuAction("rename") }
                                            )
                                        }
                                        com.codegram.android.data.OverflowMenuActionId.PIN -> {
                                            androidx.compose.material3.DropdownMenuItem(
                                                text = { Text(if (activeConversationPinned) "Unpin" else "Pin", color = c.textPrimary, fontSize = 14.sp, fontWeight = FontWeight.Medium) },
                                                leadingIcon = { CodeGramSvgIcon(R.drawable.ic_pin, null, size = 17.dp, tint = c.textPrimary) },
                                                onClick = { overflowExpanded = false; onConversationMenuAction("pin") }
                                            )
                                        }
                                        com.codegram.android.data.OverflowMenuActionId.ARCHIVE -> {
                                            androidx.compose.material3.DropdownMenuItem(
                                                text = { Text(if (activeConversationArchived) "Unarchive" else "Archive", color = c.textPrimary, fontSize = 14.sp, fontWeight = FontWeight.Medium) },
                                                leadingIcon = { CodeGramSvgIcon(R.drawable.ic_archive, null, size = 17.dp, tint = c.textPrimary) },
                                                onClick = { overflowExpanded = false; onConversationMenuAction("archive") }
                                            )
                                        }
                                        com.codegram.android.data.OverflowMenuActionId.DELETE -> {
                                            androidx.compose.material3.DropdownMenuItem(
                                                text = { Text("Delete", color = c.danger, fontSize = 14.sp, fontWeight = FontWeight.Medium) },
                                                leadingIcon = { CodeGramSvgIcon(R.drawable.ic_trash, null, size = 17.dp, tint = c.danger) },
                                                onClick = { overflowExpanded = false; onConversationMenuAction("delete") }
                                            )
                                        }
                                    }
                                }
                            }
                        }
                    }
                }

                // Optional compact Workspace Switcher slot (mounted cleanly by MainActivity)
                workspaceSwitcherSlot()

                // Body: Gemini-style Left-Aligned Rotating Hero (zero suggestion CardViews) or Active Conversation
                if (isLoadingMessages && messages.isEmpty()) {
                    Box(modifier = Modifier.weight(1f).fillMaxWidth())
                } else if (messages.isEmpty()) {
                    Column(
                        modifier = Modifier
                            .weight(1f)
                            .fillMaxWidth()
                            .padding(horizontal = 24.dp),
                        horizontalAlignment = Alignment.Start,
                        verticalArrangement = Arrangement.Center
                    ) {
                        Image(
                            painter = painterResource(id = R.drawable.ic_codegram_mark),
                            contentDescription = "CodeGram emblem",
                            modifier = Modifier.size(30.dp)
                        )
                        Spacer(modifier = Modifier.height(18.dp))
                        AnimatedContent(
                            targetState = sessionMode,
                            transitionSpec = {
                                (fadeIn(tween(220)) + slideInVertically(tween(220)) { it / 6 }) togetherWith
                                    (fadeOut(tween(150)) + slideOutVertically(tween(150)) { -it / 8 })
                            },
                            label = "homeHeroCrossfade"
                        ) { mode ->
                            val hero = if (mode == SessionMode.CHAT) chatHeroEntry else taskHeroEntry
                            Column(
                                modifier = Modifier.fillMaxWidth(),
                                horizontalAlignment = Alignment.Start
                            ) {
                                Text(
                                    text = hero.headline,
                                    color = if (c.isDark) Color.White else Color(0xFF0F172A),
                                    fontSize = 30.sp,
                                    lineHeight = 36.sp,
                                    fontWeight = FontWeight.SemiBold,
                                    letterSpacing = (-0.6).sp,
                                    textAlign = TextAlign.Start
                                )
                                Spacer(modifier = Modifier.height(10.dp))
                                Text(
                                    text = hero.subtitle,
                                    color = c.textMuted,
                                    fontSize = 14.5.sp,
                                    lineHeight = 21.sp,
                                    maxLines = 2,
                                    textAlign = TextAlign.Start
                                )
                            }
                        }
                        Spacer(modifier = Modifier.height(28.dp))
                    }
                } else {
                    val apkCardOwners = remember(messages, apkArtifacts) {
                        TurnReplayDedupLogic.resolveFirstMessageIdByApkCard(messages, apkArtifacts)
                    }
                    val ciChipOwners = remember(messages) {
                        TurnReplayDedupLogic.resolveFirstMessageIdByCiChip(messages)
                    }
                    Box(modifier = Modifier.weight(1f).fillMaxWidth()) {
                        LazyColumn(
                            state = listState,
                            modifier = Modifier
                                .fillMaxSize()
                                .padding(horizontal = 16.dp),
                            contentPadding = PaddingValues(bottom = 20.dp),
                            verticalArrangement = Arrangement.spacedBy(16.dp)
                        ) {
                            item { Spacer(modifier = Modifier.height(4.dp)) }
                            // Single stable key per prompt across queued -> promoted -> real message.
                            // Motion uses animateItem(tween(200)) for insert/move only (zero streaming size animation).
                            items(timelineItems, key = { it.stableKey }) { entry ->
                                val itemMotionModifier = if (reduceMotion) {
                                    Modifier
                                } else {
                                    Modifier.animateItem(
                                        fadeInSpec = tween(200),
                                        placementSpec = tween(200),
                                        fadeOutSpec = tween(200)
                                    )
                                }
                                when (entry) {
                                    is ChatTimelineItem.ApprovalCardItem -> {
                                        Box(
                                            modifier = itemMotionModifier.fillMaxWidth()
                                        ) {
                                            pendingApprovalSlot()
                                        }
                                    }
                                    is ChatTimelineItem.StatusRowItem -> {
                                        Box(
                                            modifier = itemMotionModifier.fillMaxWidth()
                                        ) {
                                            if (sessionMode == SessionMode.TASK) {
                                                val fallbackStartedAt = activeTurnStartedAtFlow?.collectAsState()?.value ?: 0L
                                                val rememberedStartMs = remember(entry.turnId) { System.currentTimeMillis() }
                                                val hudState = activeTaskTree ?: com.codegram.android.data.TaskExecutionTreeState(
                                                    chatId = activeConversationId.orEmpty(),
                                                    messageId = entry.turnId,
                                                    status = com.codegram.android.data.TaskRunStatus.RUNNING,
                                                    startedAtMs = if (fallbackStartedAt > 0L) fallbackStartedAt else rememberedStartMs
                                                )
                                                com.codegram.android.ui.components.TaskExecutionTreeHud(
                                                    state = hudState,
                                                    onStop = onStop,
                                                    onOpenFile = onOpenTaskFileInEditor,
                                                    onNotify = { note ->
                                                        scrollScope.launch { snackbarHostState.showSnackbar(note) }
                                                    },
                                                    liveStatusFlow = liveStatusFlow,
                                                    showStatusHeader = true,
                                                    showThoughtRow = true,
                                                    showBodyContent = false
                                                )
                                            } else {
                                                var heldRealThought by remember(entry.turnId) { mutableStateOf("") }
                                                val activeRealThought = RealThoughtHoldTracker.resolveDisplayedThought(
                                                    isStreaming = isActiveTurnRunning,
                                                    hasFinalAnswerContent = activeDisplayContent.isNotBlank(),
                                                    hasDeliverableCard = activeCardState !is DeliverableCardState.Hidden,
                                                    rawThoughtText = activeAssistantMsg?.thoughtsText.orEmpty(),
                                                    heldThoughtText = heldRealThought
                                                )
                                                if (activeRealThought.isNotBlank()) {
                                                    heldRealThought = activeRealThought
                                                }
                                                val overrideStatusLabel = when {
                                                    hasPendingApproval -> ""
                                                    activeHasInProgressInterview -> com.codegram.android.data.InterviewBlockSanitizer.PREPARING_QUESTIONS_LABEL
                                                    activeLiveImageState?.showPlaceholder == true -> activeLiveImageState.statusText
                                                    else -> ""
                                                }
                                                val rememberedStartMs = remember(entry.turnId) { System.currentTimeMillis() }
                                                val statusStartedAt = activeAssistantMsg?.createdAt?.takeIf { it > 0L } ?: rememberedStartMs
                                                MatrixNeonGlintThoughtRow(
                                                    realThoughtText = activeRealThought,
                                                    liveStatusText = overrideStatusLabel,
                                                    startedAtMs = statusStartedAt,
                                                    liveStatusFlow = if (overrideStatusLabel.isNotBlank()) null else liveStatusFlow,
                                                    startedAtMsFlow = activeTurnStartedAtFlow,
                                                    modifier = Modifier.padding(top = 2.dp)
                                                )
                                            }
                                        }
                                    }
                                    is ChatTimelineItem.QueuedItem -> {
                                        val queued = entry.item
                                        animatedMessageIds.add(queued.id)
                                        var menuExpanded by remember(queued.id) { mutableStateOf(false) }
                                        LaunchedEffect(entry.isPromoting) {
                                            if (entry.isPromoting) menuExpanded = false
                                        }
                                        val showSendNextInMenu = entry.isHead &&
                                            queueState.isPaused &&
                                            !isRunningOrHandoff &&
                                            !isStopping &&
                                            !isSendNextBlocked &&
                                            !entry.isPromoting
                                        Box(
                                            modifier = itemMotionModifier
                                                .fillMaxWidth()
                                                .semantics {
                                                    contentDescription = if (entry.isPromoting) {
                                                        "Queued prompt, sending next"
                                                    } else {
                                                        "Queued prompt"
                                                    }
                                                },
                                            contentAlignment = Alignment.CenterEnd
                                        ) {
                                            Box(
                                                modifier = Modifier.combinedClickable(
                                                    onClick = { if (!entry.isPromoting) menuExpanded = true },
                                                    onLongClick = { if (!entry.isPromoting) menuExpanded = true }
                                                )
                                            ) {
                                                UserBubble(
                                                    text = queued.text,
                                                    attachments = queued.attachments,
                                                    pastedBlocks = queued.pastedBlocks,
                                                    onOpenImage = { att -> previewImageAttachment = att },
                                                    onOpenFile = onOpenFilePreview,
                                                    onOpenPastedBlock = { block -> previewPastedBlock = block },
                                                    onLongPress = { if (!entry.isPromoting) menuExpanded = true },
                                                    allowTextSelection = false,
                                                    onTextClick = { if (!entry.isPromoting) menuExpanded = true }
                                                )
                                            }
                                            DropdownMenu(
                                                expanded = menuExpanded,
                                                onDismissRequest = { menuExpanded = false },
                                                modifier = Modifier.background(c.card)
                                            ) {
                                                DropdownMenuItem(
                                                    text = { Text("Edit", color = c.textPrimary) },
                                                    enabled = !entry.isPromoting,
                                                    onClick = {
                                                        menuExpanded = false
                                                        onEditQueuedPrompt(queued.id)
                                                    }
                                                )
                                                if (showSendNextInMenu) {
                                                    DropdownMenuItem(
                                                        text = { Text("Send next", color = c.accent, fontWeight = FontWeight.SemiBold) },
                                                        onClick = {
                                                            menuExpanded = false
                                                            onSendNextQueuedPrompt()
                                                        }
                                                    )
                                                }
                                                DropdownMenuItem(
                                                    text = { Text("Remove", color = c.danger) },
                                                    enabled = !entry.isPromoting,
                                                    onClick = {
                                                        menuExpanded = false
                                                        onRemoveQueuedPrompt(queued.id)
                                                    }
                                                )
                                            }
                                        }
                                    }
                                    is ChatTimelineItem.MessageItem -> {
                                        val msg = entry.message
                                        val isSplitActiveAssistant = activeStatusRowItem != null &&
                                            msg.role == "assistant" &&
                                            msg.id == activeAssistantMsg?.id
                                        val shouldAnimate = remember(msg.id) {
                                            msg.role == "user" && !reduceMotion && animatedMessageIds.add(msg.id) && messages.size <= 40 && msg.id == messages.lastOrNull()?.id
                                        }
                                        val entryProgress = remember(msg.id) {
                                            androidx.compose.animation.core.Animatable(if (shouldAnimate) 0f else 1f)
                                        }
                                        LaunchedEffect(msg.id) {
                                            if (shouldAnimate) {
                                                entryProgress.animateTo(1f, animationSpec = CodeGramSprings.BouncyEntrance)
                                            }
                                        }
                                        Box(
                                            modifier = itemMotionModifier.graphicsLayer {
                                                val p = entryProgress.value
                                                alpha = p.coerceIn(0f, 1f)
                                                translationY = (1f - p) * 24.dp.toPx()
                                                val s = 0.96f + 0.04f * p
                                                scaleX = s
                                                scaleY = s
                                            }
                                        ) {
                                            if (msg.role == "user") {
                                                if (msg.content.trimStart().startsWith(InterviewParser.LOCKED_CARD_MARKER)) {
                                                    val isLatestLockedCard = hasPendingInterviewConfirmation &&
                                                        msg.id == messages.lastOrNull {
                                                            it.role == "user" && it.content.trimStart().startsWith(InterviewParser.LOCKED_CARD_MARKER)
                                                        }?.id
                                                    LockedRequirementsCard(
                                                        rawContent = msg.content,
                                                        actionLabel = if (isLatestLockedCard) "Generate Master Prompt" else null,
                                                        onAction = if (isLatestLockedCard) onConfirmPendingInterview else null
                                                    )
                                                } else {
                                                    UserBubble(
                                                        text = msg.content,
                                                        attachments = msg.attachments,
                                                        pastedBlocks = msg.pastedBlocks,
                                                        onOpenImage = { att -> previewImageAttachment = att },
                                                        onOpenFile = onOpenFilePreview,
                                                        onOpenPastedBlock = { block -> previewPastedBlock = block },
                                                        onLongPress = { onMessageLongPress(msg) }
                                                    )
                                                }
                                            } else {
                                                val userPrompt = remember(messages, msg.id) {
                                                    GeneratedImageExtractor.findPromptForRegenerate(messages, msg)
                                                }
                                                AssistantTurnBlock(
                                                    message = msg,
                                                    userPrompt = userPrompt,
                                                    sessionMode = sessionMode,
                                                    isStreaming = isGenerating && msg.id == messages.lastOrNull()?.id,
                                                    isStopRequestedForMessage = stopRequestedMsgId == msg.id || stopRequestedMsgId == "__pending__" && msg.id == messages.lastOrNull()?.id,
                                                    onRevealedLengthChanged = if (msg.id == messages.lastOrNull()?.id) {
                                                        { len -> liveRevealedCharCount = len }
                                                    } else null,
                                                    showInlineStatusRow = !isSplitActiveAssistant,
                                                    splitTaskHudHeader = isSplitActiveAssistant && sessionMode == SessionMode.TASK,
                                                    onUndo = { onUndo(msg) },
                                                    onOpenFile = onOpenFilePreview,
                                                    onOpenImage = { att -> previewImageAttachment = att },
                                                    onSaveImage = requestSaveImage,
                                                    onRegenerate = { onRegenerateMessage(msg) },
                                                    onDeleteImage = { att -> onDeleteImageAttachment(msg.id, att.id) },
                                                    onNotify = { note ->
                                                        scrollScope.launch { snackbarHostState.showSnackbar(note) }
                                                    },
                                                    onOpenTurnActivity = onOpenTurnActivity,
                                                    onOpenReviewChanges = onOpenReviewChanges,
                                                    onOpenDeliverable = onOpenDeliverable,
                                                    onOpenCanvasArtifact = onOpenCanvasArtifact,
                                                    onDownloadDeliverable = onDownloadDeliverable,
                                                    onOpenHtmlPreview = onOpenHtmlPreview,
                                                    resolveHostFile = resolveHostFile,
                                                    apkArtifacts = apkArtifacts,
                                                    apkDownloadProgress = apkDownloadProgress,
                                                    apkDownloadErrors = apkDownloadErrors,
                                                    onDownloadApkArtifact = onDownloadApkArtifact,
                                                    onInstallApkArtifact = onInstallApkArtifact,
                                                    onOpenInstalledApp = onOpenInstalledApp,
                                                    onOpenCiUrl = onOpenCiUrl,
                                                    activeCiStatus = if (msg.id == messages.lastOrNull()?.id) activeCiStatus else "",
                                                    isBackgroundBuildActive = isBackgroundBuildActive && msg.id == messages.lastOrNull()?.id,
                                                    buildCompletedSteps = buildCompletedSteps,
                                                    buildTotalSteps = buildTotalSteps,
                                                    onOpenBuildStatus = onOpenBuildStatus,
                                                    liveBrowserState = liveBrowserState,
                                                    liveBrowserController = liveBrowserController,
                                                    taskExecutionTree = if (sessionMode == SessionMode.TASK) taskExecutionTrees[msg.id] else null,
                                                    liveStatusFlow = if (msg.id == messages.lastOrNull()?.id && isGenerating) liveStatusFlow else null,
                                                    turnStartedAtFlow = if (msg.id == messages.lastOrNull()?.id && isGenerating) activeTurnStartedAtFlow else null,
                                                    onStopTask = onStop,
                                                    onOpenTaskFile = onOpenTaskFileInEditor,
                                                    allowApkCard = msg.id in apkCardOwners,
                                                    allowCiChip = msg.id in ciChipOwners,
                                                    onOpenInterviewFallback = { rawContent -> onOpenInterviewFallback(rawContent, userPrompt) },
                                                    onRetryInterviewFallback = { onRetryInterviewFallback(userPrompt) },
                                                    onSkipInterviewFallback = { onSkipInterviewFallback(userPrompt) },
                                                    onLongPress = { onMessageLongPress(msg) }
                                                )
                                            }
                                        }
                                    }
                                }
                            }
                            item { Spacer(modifier = Modifier.height(16.dp)) }
                        }

                        // Floating circular scroll-to-bottom button right above the composer when scrolled up
                        val showJumpToBottom by remember(uniqueMessages.size) {
                            derivedStateOf {
                                SmartScrollLogic.shouldShowJumpToBottom(
                                    userScrolledUp = !autoFollowEnabled,
                                    canScrollForward = listState.canScrollForward,
                                    messageCount = uniqueMessages.size
                                )
                            }
                        }
                        androidx.compose.animation.AnimatedVisibility(
                            visible = showJumpToBottom,
                            modifier = Modifier
                                .align(Alignment.BottomEnd)
                                .padding(end = 16.dp, bottom = 12.dp),
                            enter = fadeIn(tween(160)),
                            exit = fadeOut(tween(140))
                        ) {
                            Surface(
                                shape = CircleShape,
                                color = if (c.isDark) Color(0xFF0E162B) else Color.White,
                                border = BorderStroke(
                                    1.dp,
                                    if (c.isDark) Color(0xFF2B4A8B) else c.borderStrong
                                ),
                                shadowElevation = if (c.isDark) 6.dp else 4.dp,
                                modifier = Modifier
                                    .size(40.dp)
                                    .pressScaleAnimation(pressedScale = 0.90f)
                                    .clip(CircleShape)
                                    .clickable {
                                        autoFollowEnabled = true
                                        val lastIndex = (listState.layoutInfo.totalItemsCount - 1)
                                            .coerceAtLeast(SmartScrollLogic.bottomItemIndex(uniqueMessages.size))
                                        scrollScope.launch {
                                            isProgrammaticScroll = true
                                            try {
                                                listState.animateScrollToItem(index = lastIndex)
                                                if (listState.canScrollForward) {
                                                    val fallbackPx = (listState.layoutInfo.viewportSize.height * 2)
                                                        .coerceAtLeast(1000)
                                                    listState.scrollBy(fallbackPx.toFloat())
                                                }
                                            } finally {
                                                isProgrammaticScroll = false
                                            }
                                        }
                                    }
                            ) {
                                Box(contentAlignment = Alignment.Center) {
                                    CodeGramSvgIcon(
                                        resId = R.drawable.ic_arrow_down,
                                        contentDescription = "Scroll to bottom",
                                        size = 18.dp,
                                        tint = if (c.isDark) Color(0xFFE2E8F0) else c.textPrimary
                                    )
                                }
                            }
                        }
                    }
                }

                // Safe Stop status badge while cancelling child SIGINT
                if (isStopping) {
                    Text(
                        text = "Stopping...",
                        color = Color(0xFFF59E0B),
                        fontSize = 12.sp,
                        fontWeight = FontWeight.Medium,
                        modifier = Modifier.padding(horizontal = 18.dp, vertical = 2.dp)
                    )
                }

                // Upgraded `/` Skill Picker (fuzzy search + recently used first + removable Active Skill chip)
                val slashSkillMatch = remember(composerFieldValue.text, enabledSkills) {
                    com.codegram.android.data.SkillsLogic.matchSlashQuery(composerFieldValue.text, enabledSkills)
                }
                if (slashSkillMatch != null && slashSkillMatch.second.isNotEmpty()) {
                    Surface(
                        shape = RoundedCornerShape(14.dp),
                        color = c.card,
                        border = BorderStroke(1.dp, c.accent.copy(alpha = 0.45f)),
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(horizontal = 16.dp, vertical = 4.dp)
                            .heightIn(max = 200.dp)
                    ) {
                        Column(modifier = Modifier.verticalScroll(rememberScrollState())) {
                            slashSkillMatch.second.take(10).forEachIndexed { idx, skill ->
                                Row(
                                    modifier = Modifier
                                        .fillMaxWidth()
                                        .clickable {
                                            if (activeSkillChips.none { it.id == skill.id }) {
                                                activeSkillChips = activeSkillChips + skill
                                            }
                                            val stripped = com.codegram.android.data.SkillsLogic.stripTrailingSlashToken(composerFieldValue.text)
                                            composerFieldValue = TextFieldValue(text = stripped, selection = TextRange(stripped.length))
                                            onDraftChange(stripped)
                                        }
                                        .padding(horizontal = 12.dp, vertical = 9.dp),
                                    verticalAlignment = Alignment.CenterVertically
                                ) {
                                    Text(
                                        text = "/${skill.id}",
                                        color = c.accent,
                                        fontSize = 12.5.sp,
                                        fontWeight = FontWeight.SemiBold,
                                        fontFamily = FontFamily.Monospace,
                                        maxLines = 1,
                                        softWrap = false
                                    )
                                    if (skill.pinned) {
                                        Spacer(modifier = Modifier.width(4.dp))
                                        CodeGramSvgIcon(R.drawable.ic_pin, "Pinned", size = 12.dp, tint = c.accent)
                                    }
                                    if (skill.hasScripts) {
                                        Spacer(modifier = Modifier.width(4.dp))
                                        CodeGramSvgIcon(R.drawable.ic_code, "Contains scripts", size = 12.dp, tint = Color(0xFFF59E0B))
                                    }
                                    Spacer(modifier = Modifier.width(8.dp))
                                    Text(
                                        text = skill.description,
                                        color = c.textMuted,
                                        fontSize = 12.sp,
                                        maxLines = 1,
                                        overflow = TextOverflow.Ellipsis,
                                        modifier = Modifier.weight(1f)
                                    )
                                }
                                if (idx < slashSkillMatch.second.take(10).lastIndex) {
                                    Box(modifier = Modifier.fillMaxWidth().height(1.dp).background(c.border.copy(alpha = 0.55f)))
                                }
                            }
                        }
                    }
                }

                // Removable Browser Agent + Active Skill chips attached for this turn
                if (browserEnabled || activeSkillChips.isNotEmpty()) {
                    LazyRow(
                        modifier = Modifier.fillMaxWidth(),
                        contentPadding = PaddingValues(horizontal = 16.dp, vertical = 4.dp),
                        horizontalArrangement = Arrangement.spacedBy(6.dp),
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        if (browserEnabled) {
                            item(key = "browser_chip") {
                                val chipAccent = if (c.isDark) Color(0xFF60A5FA) else c.accent
                                Surface(
                                    shape = RoundedCornerShape(14.dp),
                                    color = chipAccent.copy(alpha = if (c.isDark) 0.20f else 0.12f),
                                    border = BorderStroke(1.dp, chipAccent.copy(alpha = 0.6f))
                                ) {
                                    Row(
                                        modifier = Modifier.padding(start = 9.dp, end = 6.dp, top = 4.dp, bottom = 4.dp),
                                        verticalAlignment = Alignment.CenterVertically,
                                        horizontalArrangement = Arrangement.spacedBy(5.dp)
                                    ) {
                                        CodeGramSvgIcon(
                                            resId = R.drawable.ic_globe,
                                            contentDescription = "Browser Agent ON",
                                            size = 13.dp,
                                            tint = chipAccent
                                        )
                                        Text(
                                            text = "Browser",
                                            color = chipAccent,
                                            fontSize = 11.5.sp,
                                            fontWeight = FontWeight.SemiBold,
                                            maxLines = 1
                                        )
                                        CodeGramSvgIcon(
                                            resId = R.drawable.ic_close,
                                            contentDescription = "Turn off Browser Agent",
                                            size = 13.dp,
                                            tint = chipAccent,
                                            modifier = Modifier.clickable(onClick = onToggleBrowser)
                                        )
                                    }
                                }
                            }
                        }
                        items(activeSkillChips, key = { "skill_chip_${it.id}" }) { skill ->
                            Surface(
                                shape = RoundedCornerShape(14.dp),
                                color = c.accent.copy(alpha = if (c.isDark) 0.18f else 0.12f),
                                border = BorderStroke(1.dp, c.accent.copy(alpha = 0.55f))
                            ) {
                                Row(
                                    modifier = Modifier.padding(start = 10.dp, end = 6.dp, top = 4.dp, bottom = 4.dp),
                                    verticalAlignment = Alignment.CenterVertically,
                                    horizontalArrangement = Arrangement.spacedBy(4.dp)
                                ) {
                                    Text(
                                        text = "/${skill.id}",
                                        color = c.accent,
                                        fontSize = 11.5.sp,
                                        fontFamily = FontFamily.Monospace,
                                        fontWeight = FontWeight.SemiBold,
                                        maxLines = 1
                                    )
                                    CodeGramSvgIcon(
                                        resId = R.drawable.ic_close,
                                        contentDescription = "Remove skill",
                                        size = 13.dp,
                                        tint = c.accent,
                                        modifier = Modifier.clickable {
                                            activeSkillChips = activeSkillChips.filterNot { it.id == skill.id }
                                        }
                                    )
                                }
                            }
                        }
                    }
                }

                // Unified Horizontal Scrollable Attachment & Pasted-Prompt Card Strip (directly above input bar)
                if (pastedBlocks.isNotEmpty() || attachments.isNotEmpty()) {
                    val attachedImageCount = MultiPhotoSelectionLogic.imageCount(attachments)
                    Column(modifier = Modifier.fillMaxWidth()) {
                        if (attachedImageCount > 0) {
                            val atLimit = attachedImageCount >= MultiPhotoSelectionLogic.MAX_IMAGES_PER_MESSAGE
                            Surface(
                                shape = RoundedCornerShape(10.dp),
                                color = if (atLimit) Color(0xFFF59E0B).copy(alpha = 0.16f) else c.chip,
                                border = BorderStroke(
                                    1.dp,
                                    if (atLimit) Color(0xFFF59E0B).copy(alpha = 0.55f) else c.border
                                ),
                                modifier = Modifier.padding(start = 16.dp, top = 4.dp)
                            ) {
                                Text(
                                    text = "$attachedImageCount/${MultiPhotoSelectionLogic.MAX_IMAGES_PER_MESSAGE} photos",
                                    color = if (atLimit) Color(0xFFF59E0B) else c.textMuted,
                                    fontSize = 11.sp,
                                    fontWeight = FontWeight.Medium,
                                    modifier = Modifier.padding(horizontal = 8.dp, vertical = 2.dp)
                                )
                            }
                        }
                        LazyRow(
                            modifier = Modifier.fillMaxWidth(),
                            contentPadding = PaddingValues(horizontal = 16.dp, vertical = 6.dp),
                            horizontalArrangement = Arrangement.spacedBy(8.dp),
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            items(pastedBlocks, key = { "paste_${it.id}" }) { block ->
                                PastedPromptComposerCard(
                                    block = block,
                                    onPreview = { previewPastedBlock = block },
                                    onRemove = { onRemovePastedBlock(block.id) }
                                )
                            }
                            items(attachments, key = { "att_${it.id}" }) { att ->
                                if (att.isImage) {
                                    val thumbBmp by produceState<androidx.compose.ui.graphics.ImageBitmap?>(null, att.hostPath) {
                                        value = withContext(Dispatchers.IO) {
                                            runCatching {
                                                if (att.hostPath.isBlank()) return@runCatching null
                                                val bounds = android.graphics.BitmapFactory.Options().apply { inJustDecodeBounds = true }
                                                android.graphics.BitmapFactory.decodeFile(att.hostPath, bounds)
                                                val sample = MultiPhotoSelectionLogic.computeSampleSize(bounds.outWidth, bounds.outHeight, 256)
                                                val opts = android.graphics.BitmapFactory.Options().apply { inSampleSize = sample }
                                                android.graphics.BitmapFactory.decodeFile(att.hostPath, opts)?.asImageBitmap()
                                            }.getOrNull()
                                        }
                                    }
                                    Box(modifier = Modifier.size(72.dp)) {
                                        Surface(
                                            shape = RoundedCornerShape(14.dp),
                                            color = c.card,
                                            border = BorderStroke(1.dp, c.accent.copy(alpha = 0.5f)),
                                            modifier = Modifier
                                                .fillMaxSize()
                                                .sapphireCardShimmer(cornerRadius = 14.dp)
                                                .clickable { previewImageAttachment = att }
                                        ) {
                                            if (thumbBmp != null) {
                                                Image(
                                                    bitmap = thumbBmp!!,
                                                    contentDescription = att.displayName,
                                                    contentScale = ContentScale.Crop,
                                                    modifier = Modifier.fillMaxSize()
                                                )
                                            } else {
                                                Box(contentAlignment = Alignment.Center) {
                                                    CodeGramSvgIcon(R.drawable.ic_photo, null, size = 22.dp, tint = c.accent)
                                                }
                                            }
                                        }
                                        Box(
                                            modifier = Modifier
                                                .align(Alignment.TopEnd)
                                                .padding(3.dp)
                                                .size(22.dp)
                                                .clip(CircleShape)
                                                .background(Color.Black.copy(alpha = 0.78f))
                                                .clickable { onRemoveAttachment(att.id) },
                                            contentAlignment = Alignment.Center
                                        ) {
                                            CodeGramSvgIcon(R.drawable.ic_close, "Remove photo", size = 12.dp, tint = Color.White)
                                        }
                                    }
                                } else {
                                    Surface(
                                        shape = RoundedCornerShape(14.dp),
                                        color = c.card,
                                        border = BorderStroke(1.dp, c.borderStrong),
                                        modifier = Modifier
                                            .sapphireCardShimmer(cornerRadius = 14.dp)
                                            .clickable { onOpenFilePreview(att.guestPath) }
                                    ) {
                                        Row(
                                            modifier = Modifier.padding(start = 10.dp, end = 6.dp, top = 8.dp, bottom = 8.dp),
                                            verticalAlignment = Alignment.CenterVertically
                                        ) {
                                            CodeGramSvgIcon(R.drawable.ic_file_code, null, size = 18.dp, tint = c.accent)
                                            Spacer(modifier = Modifier.width(8.dp))
                                            Column {
                                                Text(
                                                    text = att.displayName,
                                                    color = c.textPrimary,
                                                    fontSize = 12.sp,
                                                    fontWeight = FontWeight.Medium,
                                                    maxLines = 1,
                                                    overflow = TextOverflow.Ellipsis,
                                                    modifier = Modifier.widthIn(max = 130.dp)
                                                )
                                                val sizeTxt = att.formattedSize()
                                                if (sizeTxt.isNotBlank()) {
                                                    Text(text = sizeTxt, color = c.textMuted, fontSize = 10.sp)
                                                }
                                            }
                                            Spacer(modifier = Modifier.width(6.dp))
                                            CodeGramSvgIcon(
                                                resId = R.drawable.ic_close,
                                                contentDescription = "Remove attachment",
                                                size = 15.dp,
                                                tint = c.textMuted,
                                                modifier = Modifier
                                                    .clickable { onRemoveAttachment(att.id) }
                                                    .padding(2.dp)
                                            )
                                        }
                                    }
                                }
                            }
                        }
                    }
                }

                // Task-only chrome: strictly hidden in Chat mode, smoothly revealed in Task mode
                AnimatedVisibility(
                    visible = SessionModeLogic.shouldShowTaskChrome(sessionMode),
                    enter = fadeIn(tween(180)) + expandVertically(),
                    exit = fadeOut(tween(140)) + shrinkVertically()
                ) {
                    Column(modifier = Modifier.fillMaxWidth()) {
                        // Contextual indicators (Terminal running count, Build Status, Files changed, Git repo)
                        contextualWorkspaceSlot()

                        // Detected on-device built APK 1-tap installer card
                        builtApkSlot()
                    }
                }

                // Approval card now renders inline inside the LazyColumn directly beneath the prompt that caused it.

                // Centered Chat | Task segmented sliding pill above composer on empty Home screen
                AnimatedVisibility(
                    visible = !isActiveConversation,
                    enter = fadeIn(tween(180)) + expandVertically(),
                    exit = fadeOut(tween(140)) + shrinkVertically()
                ) {
                    Box(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(top = 4.dp, bottom = 6.dp),
                        contentAlignment = Alignment.Center
                    ) {
                        ChatTaskSlidingPill(
                            activeMode = sessionMode,
                            onSelectMode = onSelectSessionMode
                        )
                    }
                }

                // Floating Project Pill directly above composer (Task mode ONLY)
                AnimatedVisibility(
                    visible = SessionModeLogic.shouldShowTaskChrome(sessionMode),
                    enter = fadeIn(tween(180)) + expandVertically(),
                    exit = fadeOut(tween(140)) + shrinkVertically()
                ) {
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(horizontal = 16.dp, vertical = 6.dp),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Surface(
                            shape = RoundedCornerShape(20.dp),
                            color = if (c.isDark) Color(0xFF141720) else c.chip,
                            border = BorderStroke(1.dp, if (c.isDark) Color(0xFF262B38) else c.border),
                            modifier = Modifier
                                .weight(1f, fill = false)
                                .pressScaleAnimation(pressedScale = 0.96f)
                                .clickable {
                                    if (repoLocked) {
                                        scrollScope.launch {
                                            snackbarHostState.showSnackbar(com.codegram.android.data.TaskRepoLockPolicy.LOCKED_CHIP_MESSAGE)
                                        }
                                    } else if (hasProject) {
                                        showProjectPillPopup = true
                                    } else {
                                        onOpenFolderPicker()
                                    }
                                }
                        ) {
                            Row(
                                modifier = Modifier.padding(horizontal = 12.dp, vertical = 6.dp),
                                verticalAlignment = Alignment.CenterVertically
                            ) {
                                CodeGramSvgIcon(
                                    resId = when {
                                        hasProject && githubRepoSlug.isNotBlank() -> R.drawable.ic_github
                                        hasProject -> R.drawable.ic_folder
                                        else -> R.drawable.ic_add_box
                                    },
                                    contentDescription = null,
                                    size = 15.dp,
                                    tint = if (hasProject) c.accent else c.textMuted
                                )
                                Spacer(modifier = Modifier.width(7.dp))
                                Text(
                                    text = projectLabel,
                                    color = if (hasProject) c.textPrimary else c.textMuted,
                                    fontSize = 12.5.sp,
                                    fontWeight = FontWeight.Medium,
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis
                                )
                                Spacer(modifier = Modifier.width(5.dp))
                                CodeGramSvgIcon(
                                    resId = if (repoLocked) R.drawable.ic_lock else R.drawable.ic_chevron_down,
                                    contentDescription = if (repoLocked) "Locked" else null,
                                    size = if (repoLocked) 13.dp else 14.dp,
                                    tint = if (repoLocked) c.accent.copy(alpha = 0.85f) else c.textMuted
                                )
                            }
                        }
                    }
                }

                // Compact live subagents pill shown strictly when delegated agy subagents exist for this chat
                if (subagents.isNotEmpty()) {
                    SubagentsLivePill(
                        subagents = subagents,
                        onClick = onOpenSubagentsSheet,
                        modifier = Modifier.padding(horizontal = 16.dp, vertical = 4.dp)
                    )
                }

                // Compact paused pill shown ONLY when paused with queued items
                PausedPromptQueuePill(
                    queueStateFlow = queueStateFlow,
                    isRunningOrHandoff = isRunningOrHandoff || isStopping,
                    isBlockedByGate = isSendNextBlocked,
                    onSendNextQueuedPrompt = onSendNextQueuedPrompt
                )

                // Unified input-bar plan checklist state (fused to top of composer surface; expands upward as overlay).
                val planSummary = remember(sessionMode, isGenerating, livePlanItems) {
                    if (ChecklistBarPolicy.shouldShow(sessionMode, isGenerating, livePlanItems)) {
                        InputBarPlanCardLogic.summarize(livePlanItems)
                    } else {
                        null
                    }
                }
                var planExpanded by remember(scrollSessionKey) { mutableStateOf(false) }
                LaunchedEffect(planSummary == null, liveVoiceState.isListening) {
                    if (planSummary == null || liveVoiceState.isListening) {
                        planExpanded = false
                    }
                    if (liveVoiceState.isListening && plusPopoverState.isOpen) {
                        plusPopoverState = ComposerPlusPopoverLogic.dismiss(
                            plusPopoverState,
                            System.currentTimeMillis()
                        )
                    }
                }
                var composerSurfaceHeightPx by remember { mutableIntStateOf(0) }
                val planOverlayGapPx = with(LocalDensity.current) { 18.dp.roundToPx() }
                val plusPopoverGapPx = with(LocalDensity.current) { 20.dp.roundToPx() }

                // 2-Row Rounded OLED Composer Card (swaps seamlessly into 2C Prism Halo Voice Composer when listening)
                if (liveVoiceState.isListening) {
                    com.codegram.android.ui.components.PrismHaloVoiceComposer(
                        voiceState = liveVoiceState,
                        onCancel = onCancelVoice,
                        onStop = onStopVoice,
                        onSend = onSendVoice
                    )
                } else {
                Box(modifier = Modifier.fillMaxWidth()) {
                    if (planSummary != null) {
                        InputBarPlanOverlayPopup(
                            summary = planSummary,
                            expanded = planExpanded,
                            offsetAbovePx = composerSurfaceHeightPx + planOverlayGapPx,
                            isRunning = isGenerating,
                            onDismiss = { planExpanded = false }
                        )
                    }
                    // Style 5 Dual-Tab Compact Popover anchored above the composer `+` button
                    ComposerPlusPopup(
                        isOpen = plusPopoverState.isOpen,
                        activeTab = plusPopoverState.activeTab,
                        onSelectTab = { tab ->
                            plusPopoverState = ComposerPlusPopoverLogic.selectTab(plusPopoverState, tab)
                        },
                        offsetAbovePx = composerSurfaceHeightPx + plusPopoverGapPx,
                        browserEnabled = browserEnabled,
                        onPhotos = onAttachImage,
                        onCamera = onCaptureCamera,
                        onFiles = onAttachFile,
                        onBrowser = onToggleBrowser,
                        onMentions = {
                            onLoadWorkspaceFiles()
                            showMentionsSheet = true
                        },
                        onActions = { showActionsSheet = true },
                        onDismiss = {
                            plusPopoverState = ComposerPlusPopoverLogic.dismiss(
                                plusPopoverState,
                                System.currentTimeMillis()
                            )
                        }
                    )
                Surface(
                    shape = RoundedCornerShape(24.dp),
                    color = if (c.isDark) Color(0xFF090E1C) else c.composer,
                    border = BorderStroke(1.dp, if (c.isDark) Color(0xFF1B2D63) else c.border),
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(horizontal = 12.dp)
                        .padding(bottom = 12.dp)
                        .onSizeChanged { composerSurfaceHeightPx = it.height }
                ) {
                    Column(modifier = Modifier.fillMaxWidth()) {
                        if (planSummary != null) {
                            InputBarPlanCardHeader(
                                summary = planSummary,
                                expanded = planExpanded,
                                isRunning = isGenerating,
                                onToggleExpand = {
                                    val next = !planExpanded
                                    planExpanded = next
                                    if (next && plusPopoverState.isOpen) {
                                        plusPopoverState = ComposerPlusPopoverLogic.dismiss(
                                            plusPopoverState,
                                            System.currentTimeMillis()
                                        )
                                    }
                                }
                            )
                            Box(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .height(1.dp)
                                    .background(if (c.isDark) Color(0xFF1B2D63).copy(alpha = 0.7f) else c.border)
                            )
                        }
                    Column(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(start = 16.dp, end = 10.dp, top = 12.dp, bottom = 10.dp)
                    ) {
                        // Top Row: auto-expanding multiline input (up to 6 lines) with draft auto-save
                        Box(
                            modifier = Modifier
                                .fillMaxWidth()
                                .padding(end = 6.dp, bottom = 10.dp)
                        ) {
                            if (composerFieldValue.text.isEmpty()) {
                                Text(
                                    text = when {
                                        isActiveConversation -> "Steer or ask"
                                        sessionMode == SessionMode.CHAT -> "Ask CodeGram"
                                        else -> "Describe a task..."
                                    },
                                    color = c.textMuted,
                                    fontSize = 15.sp
                                )
                            }
                            BasicTextField(
                                value = composerFieldValue,
                                onValueChange = { next ->
                                    val detected = PasteDetectionLogic.detectBulkPaste(composerFieldValue.text, next.text)
                                    if (detected != null) {
                                        composerFieldValue = TextFieldValue(
                                            text = detected.remainingText,
                                            selection = TextRange(detected.newCursorPosition)
                                        )
                                        onAddPastedBlock(detected.extractedBlock)
                                        onDraftChange(detected.remainingText)
                                    } else {
                                        composerFieldValue = next
                                        onDraftChange(next.text)
                                    }
                                },
                                maxLines = 6,
                                keyboardOptions = KeyboardOptions(imeAction = ImeAction.Send),
                                keyboardActions = KeyboardActions(onSend = {
                                    haptics.performHapticFeedback(HapticFeedbackType.TextHandleMove)
                                    if (isRunningOrHandoff) {
                                        stopTapGuard.recordEnqueueSend(System.currentTimeMillis())
                                    }
                                    submitComposerPayload()
                                }),
                                textStyle = TextStyle(
                                    color = c.textPrimary,
                                    fontSize = 15.sp,
                                    lineHeight = 21.sp
                                ),
                                cursorBrush = SolidColor(c.accent),
                                modifier = Modifier.fillMaxWidth()
                            )
                        }

                        // Bottom Row: [+] [Model · Effort · %]   ...   [Mic] [Send/Stop]
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            val plusEasing = remember { CubicBezierEasing(0.22f, 1f, 0.36f, 1f) }
                            val plusRotation by animateFloatAsState(
                                targetValue = ComposerPlusPopoverLogic.plusButtonRotationDegrees(plusPopoverState.isOpen),
                                animationSpec = tween(
                                    durationMillis = if (reduceMotion) 0 else ComposerPlusPopoverLogic.OPEN_DURATION_MS,
                                    easing = plusEasing
                                ),
                                label = "composer_plus_rotation"
                            )
                            val plusBg by animateColorAsState(
                                targetValue = if (plusPopoverState.isOpen) c.accent else c.chip,
                                animationSpec = tween(durationMillis = if (reduceMotion) 0 else 180),
                                label = "composer_plus_bg"
                            )
                            val plusTint by animateColorAsState(
                                targetValue = if (plusPopoverState.isOpen) Color.White else c.textPrimary,
                                animationSpec = tween(durationMillis = if (reduceMotion) 0 else 180),
                                label = "composer_plus_tint"
                            )
                            Box(
                                modifier = Modifier
                                    .size(34.dp)
                                    .pressScaleAnimation(pressedScale = 0.90f)
                                    .clip(CircleShape)
                                    .background(plusBg)
                                    .clickable {
                                        val next = ComposerPlusPopoverLogic.toggle(
                                            plusPopoverState,
                                            System.currentTimeMillis()
                                        )
                                        plusPopoverState = next
                                        if (next.isOpen) planExpanded = false
                                    },
                                contentAlignment = Alignment.Center
                            ) {
                                CodeGramSvgIcon(
                                    R.drawable.ic_plus,
                                    if (plusPopoverState.isOpen) "Close menu" else "Add attachment or action",
                                    size = 19.dp,
                                    tint = plusTint,
                                    modifier = Modifier.graphicsLayer { rotationZ = plusRotation }
                                )
                            }

                            Spacer(modifier = Modifier.width(8.dp))

                            // Tappable Model + Effort + Context % pill
                            Box(
                                modifier = Modifier
                                    .weight(1f)
                                    .padding(end = 8.dp),
                                contentAlignment = Alignment.CenterStart
                            ) {
                                Surface(
                                    shape = RoundedCornerShape(18.dp),
                                    color = if (contextWarning) Color(0xFFF59E0B).copy(alpha = 0.14f) else c.chip,
                                    border = BorderStroke(1.dp, if (contextWarning) Color(0xFFF59E0B).copy(alpha = 0.65f) else c.border),
                                    modifier = Modifier
                                        .pressScaleAnimation(pressedScale = 0.95f)
                                        .clickable { showModelSheet = true }
                                ) {
                                    Row(
                                        modifier = Modifier.padding(horizontal = 10.dp, vertical = 6.dp),
                                        verticalAlignment = Alignment.CenterVertically
                                    ) {
                                        CodeGramSvgIcon(
                                            R.drawable.ic_sparkle,
                                            null,
                                            size = 13.dp,
                                            tint = if (contextWarning) Color(0xFFF59E0B) else c.accent
                                        )
                                        Spacer(modifier = Modifier.width(5.dp))
                                        Text(
                                            text = "$selectedModelLabel · ${selectedEffort.label} · $contextPercent%",
                                            color = if (contextWarning) Color(0xFFF59E0B) else c.textPrimary,
                                            fontSize = 11.5.sp,
                                            fontWeight = FontWeight.Medium,
                                            maxLines = 1,
                                            overflow = TextOverflow.Ellipsis
                                        )
                                    }
                                }
                            }

                            // Sleek 3-tier Permissions Shield SVG icon directly left of Mic
                            val shieldTint = when (approvalPolicy) {
                                ApprovalPolicy.ASK -> Color(0xFF94A3B8) // Cool silver/slate
                                ApprovalPolicy.AUTO_EDIT -> c.accent // Midnight Sapphire
                                ApprovalPolicy.AUTO -> Color(0xFFF59E0B) // Warm amber/gold
                            }
                            val shieldIcon = when (approvalPolicy) {
                                ApprovalPolicy.AUTO -> R.drawable.ic_permission_shield_turbo
                                else -> R.drawable.ic_permission_shield
                            }
                            Box {
                                Box(
                                    modifier = Modifier
                                        .size(36.dp)
                                        .pressScaleAnimation(pressedScale = 0.90f)
                                        .clip(CircleShape)
                                        .clickable {
                                            haptics.performHapticFeedback(HapticFeedbackType.LongPress)
                                            showPermissionsMenu = true
                                        },
                                    contentAlignment = Alignment.Center
                                ) {
                                    CodeGramSvgIcon(
                                        resId = shieldIcon,
                                        contentDescription = "Permissions: ${approvalPolicy.label}",
                                        size = 20.dp,
                                        tint = shieldTint
                                    )
                                }
                                DropdownMenu(
                                    expanded = showPermissionsMenu,
                                    onDismissRequest = { showPermissionsMenu = false },
                                    containerColor = if (c.isDark) Color(0xFF141925) else c.card
                                ) {
                                    ApprovalPolicy.entries.forEach { mode ->
                                        val selected = mode == approvalPolicy
                                        val modeTint = when (mode) {
                                            ApprovalPolicy.ASK -> Color(0xFF94A3B8)
                                            ApprovalPolicy.AUTO_EDIT -> c.accent
                                            ApprovalPolicy.AUTO -> Color(0xFFF59E0B)
                                        }
                                        val modeIcon = if (mode == ApprovalPolicy.AUTO) {
                                            R.drawable.ic_permission_shield_turbo
                                        } else {
                                            R.drawable.ic_permission_shield
                                        }
                                        DropdownMenuItem(
                                            text = {
                                                Row(
                                                    verticalAlignment = Alignment.CenterVertically,
                                                    horizontalArrangement = Arrangement.spacedBy(8.dp)
                                                ) {
                                                    CodeGramSvgIcon(
                                                        resId = modeIcon,
                                                        contentDescription = null,
                                                        size = 16.dp,
                                                        tint = if (selected) modeTint else c.textMuted
                                                    )
                                                    Text(
                                                        text = mode.label,
                                                        color = if (selected) modeTint else c.textPrimary,
                                                        fontSize = 13.5.sp,
                                                        fontWeight = if (selected) FontWeight.SemiBold else FontWeight.Normal,
                                                        modifier = Modifier.weight(1f)
                                                    )
                                                    if (selected) {
                                                        CodeGramSvgIcon(R.drawable.ic_check, null, size = 14.dp, tint = modeTint)
                                                    }
                                                }
                                            },
                                            onClick = {
                                                showPermissionsMenu = false
                                                haptics.performHapticFeedback(HapticFeedbackType.LongPress)
                                                onSelectApprovalPolicy(mode)
                                            }
                                        )
                                    }
                                }
                            }

                            // Mic button (Android SpeechRecognizer / Groq Whisper / Gemini Transcribe)
                            val pulseAlpha = if (isListeningVoice) {
                                val inf = rememberInfiniteTransition(label = "micPulse")
                                val a by inf.animateFloat(0.45f, 1f, infiniteRepeatable(tween(450), RepeatMode.Reverse), label = "micA")
                                a
                            } else 1f
                            Box(
                                modifier = Modifier
                                    .size(34.dp)
                                    .pressScaleAnimation(pressedScale = 0.90f)
                                    .alpha(pulseAlpha)
                                    .clip(CircleShape)
                                    .background(if (isListeningVoice) c.danger.copy(alpha = 0.25f) else Color.Transparent)
                                    .clickable(onClick = onToggleVoiceInput),
                                contentAlignment = Alignment.Center
                            ) {
                                CodeGramSvgIcon(
                                    resId = R.drawable.ic_mic,
                                    contentDescription = "Voice input",
                                    size = 19.dp,
                                    tint = if (isListeningVoice) c.danger else c.textMuted
                                )
                            }

                            Spacer(modifier = Modifier.width(6.dp))

                            // Single action button:
                            // Running + empty -> Stop; running + payload -> Send (enqueues); idle -> Send.
                            // Ignores Stop taps for 500ms after Send morphs back to Stop.
                            val canSend = composerFieldValue.text.isNotBlank() || pastedBlocks.isNotEmpty() || attachments.isNotEmpty()
                            val actionMode = ComposerActionButtonLogic.resolveMode(isRunningOrHandoff, canSend)
                            var prevActionMode by remember { mutableStateOf(actionMode) }
                            LaunchedEffect(actionMode) {
                                if (prevActionMode == ComposerActionMode.SEND_QUEUE && actionMode == ComposerActionMode.STOP) {
                                    stopTapGuard.recordEnqueueSend(System.currentTimeMillis())
                                }
                                prevActionMode = actionMode
                            }
                            AnimatedContent(
                                targetState = actionMode,
                                transitionSpec = {
                                    (fadeIn(tween(150)) + scaleIn(tween(150), initialScale = 0.86f)) togetherWith
                                        (fadeOut(tween(120)) + scaleOut(tween(120), targetScale = 0.86f))
                                },
                                label = "composerActionMorph"
                            ) { mode ->
                                when (mode) {
                                    ComposerActionMode.STOP -> {
                                        Box(
                                            modifier = Modifier
                                                .size(48.dp)
                                                .pressScaleAnimation(pressedScale = 0.90f)
                                                .clip(CircleShape)
                                                .clickable {
                                                    if (stopTapGuard.allowStopTap(System.currentTimeMillis())) {
                                                        haptics.performHapticFeedback(HapticFeedbackType.TextHandleMove)
                                                        stopRequestedMsgId = activeAssistantMsg?.id ?: "__pending__"
                                                        onStop()
                                                    }
                                                },
                                            contentAlignment = Alignment.Center
                                        ) {
                                            Box(
                                                modifier = Modifier
                                                    .size(36.dp)
                                                    .clip(CircleShape)
                                                    .background(c.danger),
                                                contentAlignment = Alignment.Center
                                            ) {
                                                CodeGramSvgIcon(
                                                    resId = R.drawable.ic_stop_square,
                                                    contentDescription = "Stop",
                                                    size = 18.dp,
                                                    tint = Color.White
                                                )
                                            }
                                        }
                                    }
                                    ComposerActionMode.SEND_QUEUE -> {
                                        Box(
                                            modifier = Modifier
                                                .size(48.dp)
                                                .pressScaleAnimation(pressedScale = 0.90f)
                                                .clip(CircleShape)
                                                .clickable {
                                                    haptics.performHapticFeedback(HapticFeedbackType.TextHandleMove)
                                                    stopTapGuard.recordEnqueueSend(System.currentTimeMillis())
                                                    submitComposerPayload()
                                                },
                                            contentAlignment = Alignment.Center
                                        ) {
                                            Box(
                                                modifier = Modifier
                                                    .size(36.dp)
                                                    .clip(CircleShape)
                                                    .background(c.ctaFill),
                                                contentAlignment = Alignment.Center
                                            ) {
                                                CodeGramSvgIcon(
                                                    resId = R.drawable.ic_send_up,
                                                    contentDescription = "Send",
                                                    size = 18.dp,
                                                    tint = Color.White
                                                )
                                            }
                                        }
                                    }
                                    ComposerActionMode.SEND_IDLE -> {
                                        Box(
                                            modifier = Modifier
                                                .size(48.dp)
                                                .pressScaleAnimation(enabled = canSend, pressedScale = 0.90f)
                                                .clip(CircleShape)
                                                .clickable(enabled = canSend) {
                                                    haptics.performHapticFeedback(HapticFeedbackType.TextHandleMove)
                                                    submitComposerPayload()
                                                },
                                            contentAlignment = Alignment.Center
                                        ) {
                                            Box(
                                                modifier = Modifier
                                                    .size(36.dp)
                                                    .clip(CircleShape)
                                                    .background(if (canSend) c.ctaFill else c.chip),
                                                contentAlignment = Alignment.Center
                                            ) {
                                                CodeGramSvgIcon(
                                                    resId = R.drawable.ic_send_up,
                                                    contentDescription = "Send",
                                                    size = 18.dp,
                                                    tint = if (canSend) Color.White else c.textMuted
                                                )
                                            }
                                        }
                                    }
                                }
                            }
                        }
                    }
                    }
                }
                }
                }
            }

            // Unified OLED Floating Pill Toast overlay
            CodeGramFloatingToast(message = statusToast, onDismiss = onDismissToast)

            // Material 3 Snackbar host for Save-to-Gallery and action feedback
            SnackbarHost(
                hostState = snackbarHostState,
                modifier = Modifier
                    .align(Alignment.BottomCenter)
                    .navigationBarsPadding()
                    .padding(horizontal = 16.dp, vertical = 14.dp)
            )
        }

        previewPastedBlock?.let { block ->
        PastedPromptPreviewSheet(
            block = block,
            onDismiss = { previewPastedBlock = null }
        )
    }

    previewImageAttachment?.let { att ->
            val ctx = LocalContext.current
            var zoom by remember(att.id) { mutableFloatStateOf(1f) }
            var panX by remember(att.id) { mutableFloatStateOf(0f) }
            var panY by remember(att.id) { mutableFloatStateOf(0f) }
            val fullBmp by produceState<androidx.compose.ui.graphics.ImageBitmap?>(null, att.hostPath) {
                value = withContext(Dispatchers.IO) {
                    runCatching {
                        if (att.hostPath.isBlank()) return@runCatching null
                        android.graphics.BitmapFactory.decodeFile(att.hostPath)?.asImageBitmap()
                    }.getOrNull()
                }
            }
            androidx.compose.ui.window.Dialog(
                onDismissRequest = { previewImageAttachment = null },
                properties = androidx.compose.ui.window.DialogProperties(
                    usePlatformDefaultWidth = false,
                    decorFitsSystemWindows = false
                )
            ) {
                val density = LocalDensity.current
                val reportedNavBottomPx = WindowInsets.navigationBars.getBottom(density)
                val reportedNavBottomDp = with(density) { reportedNavBottomPx.toDp().value.toInt() }
                val safeBottomClearance = GeneratedImageExtractor
                    .computeViewerBottomClearanceDp(reportedNavBottomDp)
                    .dp

                Column(
                    modifier = Modifier
                        .fillMaxSize()
                        .background(Color.Black)
                ) {
                    // Top bar: WindowInsets.statusBars + 12.dp, top-left circular Close (X) SVG button
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .windowInsetsPadding(WindowInsets.statusBars)
                            .padding(start = 14.dp, end = 14.dp, top = 12.dp, bottom = 8.dp),
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Box(
                            modifier = Modifier
                                .size(38.dp)
                                .clip(CircleShape)
                                .background(Color.White.copy(alpha = 0.16f))
                                .border(1.dp, Color.White.copy(alpha = 0.22f), CircleShape)
                                .clickable { previewImageAttachment = null },
                            contentAlignment = Alignment.Center
                        ) {
                            CodeGramSvgIcon(R.drawable.ic_close, "Close preview", size = 18.dp, tint = Color.White)
                        }
                        Spacer(modifier = Modifier.width(12.dp))
                        Column(modifier = Modifier.weight(1f)) {
                            Text(att.displayName, color = Color.White, fontSize = 14.sp, fontWeight = FontWeight.SemiBold, maxLines = 1, overflow = TextOverflow.Ellipsis)
                            val sz = att.formattedSize()
                            if (sz.isNotBlank()) Text(sz, color = Color.White.copy(alpha = 0.7f), fontSize = 11.5.sp)
                        }
                    }

                    // Center pinch-to-zoom image canvas (weight(1f) so never overlapped by bars)
                    Box(
                        modifier = Modifier
                            .fillMaxWidth()
                            .weight(1f),
                        contentAlignment = Alignment.Center
                    ) {
                        if (fullBmp != null) {
                            Image(
                                bitmap = fullBmp!!,
                                contentDescription = att.displayName,
                                contentScale = ContentScale.Fit,
                                modifier = Modifier
                                    .fillMaxSize()
                                    .pointerInput(att.id) {
                                        detectTapGestures(
                                            onDoubleTap = {
                                                if (zoom > 1.2f) {
                                                    zoom = 1f; panX = 0f; panY = 0f
                                                } else {
                                                    zoom = 2.5f
                                                }
                                            }
                                        )
                                    }
                                    .pointerInput(att.id) {
                                        detectTransformGestures { _, pan, gestureZoom, _ ->
                                            val nextZoom = (zoom * gestureZoom).coerceIn(1f, 5f)
                                            zoom = nextZoom
                                            if (nextZoom > 1f) {
                                                panX += pan.x
                                                panY += pan.y
                                            } else {
                                                panX = 0f; panY = 0f
                                            }
                                        }
                                    }
                                    .graphicsLayer {
                                        scaleX = zoom
                                        scaleY = zoom
                                        translationX = panX
                                        translationY = panY
                                    }
                            )
                        } else {
                            Column(
                                modifier = Modifier.padding(horizontal = 24.dp),
                                horizontalAlignment = Alignment.CenterHorizontally,
                                verticalArrangement = Arrangement.spacedBy(10.dp)
                            ) {
                                CodeGramSvgIcon(
                                    R.drawable.ic_warning,
                                    "Missing image",
                                    size = 32.dp,
                                    tint = Color.White.copy(alpha = 0.72f)
                                )
                                Text(
                                    "Image file not found",
                                    color = Color.White.copy(alpha = 0.85f),
                                    fontSize = 15.sp,
                                    fontWeight = FontWeight.Medium
                                )
                                Text(
                                    "The image may have been moved or deleted.",
                                    color = Color.White.copy(alpha = 0.55f),
                                    fontSize = 12.5.sp,
                                    textAlign = TextAlign.Center
                                )
                            }
                        }
                    }

                    // Bottom action bar: ONLY Share, Copy, Save with safe nav-bar + 28dp (min 40dp) clearance
                    Column(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(start = 20.dp, end = 20.dp, top = 10.dp, bottom = safeBottomClearance),
                        horizontalAlignment = Alignment.CenterHorizontally,
                        verticalArrangement = Arrangement.spacedBy(10.dp)
                    ) {
                        SnackbarHost(hostState = snackbarHostState)
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.spacedBy(10.dp, Alignment.CenterHorizontally),
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            ViewerPillButton(
                                iconRes = R.drawable.ic_share,
                                label = "Share",
                                onClick = {
                                    shareImageFile(ctx, att) { errMsg ->
                                        scrollScope.launch { snackbarHostState.showSnackbar(errMsg) }
                                    }
                                }
                            )
                            ViewerPillButton(
                                iconRes = R.drawable.ic_copy,
                                label = "Copy",
                                onClick = {
                                    val copied = copyImageToClipboard(ctx, att)
                                    scrollScope.launch {
                                        snackbarHostState.showSnackbar(if (copied) "Image copied" else "Image file not found")
                                    }
                                }
                            )
                            ViewerPillButton(
                                iconRes = R.drawable.ic_download,
                                label = "Save",
                                onClick = { requestSaveImage(att) }
                            )
                        }
                    }
                }
            }
        }

        if (showMentionsSheet) {
            MentionsPickerSheet(
                files = workspaceFiles,
                onSelectMention = { token ->
                    val updated = composerFieldValue.text + token
                    composerFieldValue = TextFieldValue(updated, TextRange(updated.length))
                    onDraftChange(updated)
                },
                onDismiss = { showMentionsSheet = false }
            )
        }

        if (showActionsSheet) {
            QuickActionsSheet(
                onOpenTerminal = onOpenTerminal,
                onRunGitStatus = onRunGitStatus,
                onCompactContext = onNewChat,
                onOpenFiles = onOpenFilesSection,
                onOpenGit = onOpenGitSection,
                onOpenPreview = onOpenPreviewSection,
                isGitRepo = isCurrentProjectGitRepo,
                isPreviewReady = isPreviewReady,
                runningTerminalJobs = runningTerminalJobs,
                onDismiss = { showActionsSheet = false }
            )
        }

        if (showModelSheet) {
            SelectModelBottomSheet(
                agentDisplayName = activeAgentId.displayName,
                models = availableModels,
                rawModels = rawModels,
                selectedModelId = selectedModelId,
                selectedEffort = selectedEffort,
                isRefreshingModels = isRefreshingModels,
                modelDiscoveryError = modelDiscoveryError,
                contextPercent = contextPercent,
                onCompactContext = onNewChat,
                onSelectModel = onSelectModel,
                onSelectEffort = onSelectEffort,
                onRefreshModels = onRefreshModels,
                onDismiss = { showModelSheet = false }
            )
        }

        if (showProjectPillPopup) {
            ProjectPillPopup(
                projectLabel = projectLabel,
                onChangeBranch = onOpenBranchPicker,
                onChangeProject = onOpenFolderPicker,
                onDismiss = { showProjectPillPopup = false }
            )
        }
    }
}

/**
 * Gemini-style animated image generation placeholder card.
 * Shows only a soft animated gradient shimmer, subtle sparkle animation, and "Creating image…"
 * — NEVER leaks file paths or internal tool names.
 */
@Composable
private fun ViewerPillButton(
    iconRes: Int,
    label: String,
    onClick: () -> Unit
) {
    Surface(
        shape = RoundedCornerShape(999.dp),
        color = Color.White.copy(alpha = 0.16f),
        border = BorderStroke(1.dp, Color.White.copy(alpha = 0.24f)),
        modifier = Modifier
            .pressScaleAnimation(pressedScale = 0.94f)
            .clip(RoundedCornerShape(999.dp))
            .clickable(onClick = onClick)
    ) {
        Row(
            modifier = Modifier.padding(horizontal = 18.dp, vertical = 10.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(7.dp)
        ) {
            CodeGramSvgIcon(resId = iconRes, contentDescription = label, size = 17.dp, tint = Color.White)
            Text(text = label, color = Color.White, fontSize = 13.5.sp, fontWeight = FontWeight.Medium)
        }
    }
}

private fun shareImageFile(
    ctx: android.content.Context,
    att: ChatAttachment,
    onError: (String) -> Unit
) {
    runCatching {
        val file = java.io.File(att.hostPath)
        if (!file.isFile || file.length() <= 0L) {
            onError("Image file not found")
            return
        }
        val uri = androidx.core.content.FileProvider.getUriForFile(ctx, "${ctx.packageName}.fileprovider", file)
        val share = android.content.Intent(android.content.Intent.ACTION_SEND).apply {
            type = att.mimeType.ifBlank { "image/*" }
            putExtra(android.content.Intent.EXTRA_STREAM, uri)
            addFlags(android.content.Intent.FLAG_GRANT_READ_URI_PERMISSION)
        }
        ctx.startActivity(android.content.Intent.createChooser(share, "Share image"))
    }.onFailure {
        onError("Unable to share image")
    }
}

private fun copyImageToClipboard(
    ctx: android.content.Context,
    att: ChatAttachment
): Boolean = runCatching {
    val file = java.io.File(att.hostPath)
    if (!file.isFile || file.length() <= 0L) return false
    val uri = androidx.core.content.FileProvider.getUriForFile(ctx, "${ctx.packageName}.fileprovider", file)
    val cm = ctx.getSystemService(android.content.Context.CLIPBOARD_SERVICE) as android.content.ClipboardManager
    cm.setPrimaryClip(android.content.ClipData.newUri(ctx.contentResolver, att.displayName.ifBlank { "Image" }, uri))
    true
}.getOrDefault(false)

/**
 * Gemini-style live status line ABOVE the placeholder card driven strictly by real CLI events.
 */
private data class GallerySaveResult(val ok: Boolean, val message: String)

@Composable
private fun GeneratedImageBubbleCard(
    attachment: ChatAttachment,
    onOpenZoom: () -> Unit,
    onSaveToGallery: () -> Unit,
    onShare: () -> Unit,
    onRegenerate: () -> Unit = {},
    onCopyImage: () -> Unit = {},
    onDeleteImage: () -> Unit = {},
    onNotify: (String) -> Unit = {}
) {
    val c = CodeGramThemeTokens.colors
    val ctx = LocalContext.current
    var moreMenuOpen by remember { mutableStateOf(false) }
    val fileMeta by produceState<Triple<Boolean, Boolean, Float>>(
        initialValue = Triple(false, false, 1f),
        key1 = attachment.hostPath
    ) {
        value = withContext(Dispatchers.IO) {
            val f = java.io.File(attachment.hostPath)
            if (!f.isFile || f.length() <= 0L) {
                Triple(true, false, 1f)
            } else {
                val opts = android.graphics.BitmapFactory.Options().apply { inJustDecodeBounds = true }
                android.graphics.BitmapFactory.decodeFile(f.absolutePath, opts)
                val ratio = if (opts.outWidth > 0 && opts.outHeight > 0) {
                    (opts.outWidth.toFloat() / opts.outHeight.toFloat()).coerceIn(0.65f, 1.9f)
                } else {
                    1f
                }
                Triple(true, true, ratio)
            }
        }
    }
    val metaLoaded = fileMeta.first
    val fileExists = fileMeta.second
    val imgRatio = fileMeta.third
    val coilRequest = remember(attachment.hostPath) {
        ImageRequest.Builder(ctx)
            .data(java.io.File(attachment.hostPath))
            .crossfade(220)
            .dispatcher(Dispatchers.IO)
            .build()
    }

    Crossfade(
        targetState = Pair(metaLoaded, fileExists),
        animationSpec = tween(durationMillis = 260),
        label = "genImgCrossfade"
    ) { (loaded, exists) ->
        if (!loaded) {
            Spacer(modifier = Modifier.height(0.dp))
        } else if (!exists) {
            Surface(
                shape = RoundedCornerShape(20.dp),
                color = if (c.isDark) Color(0xFF141824) else c.cardAlt,
                border = BorderStroke(1.dp, c.borderStrong.copy(alpha = 0.7f)),
                modifier = Modifier.fillMaxWidth()
            ) {
                Row(
                    modifier = Modifier.padding(horizontal = 16.dp, vertical = 18.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(12.dp)
                ) {
                    CodeGramSvgIcon(R.drawable.ic_warning, "Missing image", size = 20.dp, tint = Color(0xFFF59E0B))
                    Column(modifier = Modifier.weight(1f)) {
                        Text("Image unavailable", color = c.textPrimary, fontSize = 14.sp, fontWeight = FontWeight.Medium)
                        Text("File could not be loaded from app storage.", color = c.textMuted, fontSize = 12.sp)
                    }
                }
            }
        } else {
            Column(
                modifier = Modifier.fillMaxWidth(),
                verticalArrangement = Arrangement.spacedBy(6.dp)
            ) {
                Surface(
                    shape = RoundedCornerShape(20.dp),
                    color = if (c.isDark) Color(0xFF0E1320) else c.card,
                    border = BorderStroke(1.dp, c.borderStrong.copy(alpha = 0.55f)),
                    tonalElevation = 2.dp,
                    modifier = Modifier.fillMaxWidth()
                ) {
                    Box(modifier = Modifier.fillMaxWidth()) {
                        AsyncImage(
                            model = coilRequest,
                            contentDescription = attachment.displayName,
                            contentScale = ContentScale.Crop,
                            modifier = Modifier
                                .fillMaxWidth()
                                .aspectRatio(imgRatio)
                                .clip(RoundedCornerShape(20.dp))
                                .clickable(onClick = onOpenZoom)
                        )
                        // Subtle top-right circular Download SVG overlay
                        Box(
                            modifier = Modifier
                                .align(Alignment.TopEnd)
                                .padding(10.dp)
                                .size(36.dp)
                                .clip(CircleShape)
                                .background(Color.Black.copy(alpha = 0.55f))
                                .border(1.dp, Color.White.copy(alpha = 0.2f), CircleShape)
                                .clickable(onClick = onSaveToGallery),
                            contentAlignment = Alignment.Center
                        ) {
                            CodeGramSvgIcon(R.drawable.ic_download, "Download image", size = 17.dp, tint = Color.White)
                        }
                    }
                }

                // Clean SVG Action Row directly below the generated image
                Row(
                    modifier = Modifier.padding(start = 2.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(4.dp)
                ) {
                    IconButton(onClick = onRegenerate, modifier = Modifier.size(36.dp)) {
                        CodeGramSvgIcon(R.drawable.ic_refresh, "Regenerate image", size = 18.dp, tint = c.textMuted)
                    }
                    IconButton(onClick = onSaveToGallery, modifier = Modifier.size(36.dp)) {
                        CodeGramSvgIcon(R.drawable.ic_download, "Save image", size = 18.dp, tint = c.textMuted)
                    }
                    IconButton(onClick = onShare, modifier = Modifier.size(36.dp)) {
                        CodeGramSvgIcon(R.drawable.ic_share, "Share image", size = 17.dp, tint = c.textMuted)
                    }
                    Box {
                        IconButton(onClick = { moreMenuOpen = true }, modifier = Modifier.size(36.dp)) {
                            CodeGramSvgIcon(R.drawable.ic_more_vert, "More options", size = 18.dp, tint = c.textMuted)
                        }
                        DropdownMenu(
                            expanded = moreMenuOpen,
                            onDismissRequest = { moreMenuOpen = false },
                            containerColor = if (c.isDark) Color(0xFF181C26) else c.card
                        ) {
                            DropdownMenuItem(
                                text = { Text("Copy image", color = c.textPrimary, fontSize = 14.sp) },
                                onClick = {
                                    moreMenuOpen = false
                                    onCopyImage()
                                }
                            )
                            DropdownMenuItem(
                                text = { Text("View file path", color = c.textPrimary, fontSize = 14.sp) },
                                onClick = {
                                    moreMenuOpen = false
                                    onNotify(attachment.guestPath.ifBlank { attachment.hostPath })
                                }
                            )
                            DropdownMenuItem(
                                text = { Text("Delete", color = c.danger, fontSize = 14.sp) },
                                onClick = {
                                    moreMenuOpen = false
                                    onDeleteImage()
                                }
                            )
                        }
                    }
                }
            }
        }
    }
}

@Suppress("DEPRECATION")
private fun saveImageToGallery(context: android.content.Context, attachment: ChatAttachment): GallerySaveResult {
    return runCatching {
        val srcFile = java.io.File(attachment.hostPath)
        if (!srcFile.isFile || srcFile.length() <= 0L) {
            return GallerySaveResult(false, "Image file not found")
        }
        val ext = srcFile.extension.lowercase().let {
            if (it in setOf("jpg", "jpeg", "png", "webp")) it else "png"
        }
        val mime = attachment.mimeType.ifBlank {
            when (ext) {
                "jpg", "jpeg" -> "image/jpeg"
                "webp" -> "image/webp"
                else -> "image/png"
            }
        }
        val rawName = attachment.displayName.ifBlank { srcFile.name }
            .replace(Regex("[^A-Za-z0-9._-]"), "_")
        val fileName = if (rawName.contains('.')) rawName else "$rawName.$ext"

        if (android.os.Build.VERSION.SDK_INT >= android.os.Build.VERSION_CODES.Q) {
            val resolver = context.contentResolver
            val values = android.content.ContentValues().apply {
                put(android.provider.MediaStore.Images.Media.DISPLAY_NAME, fileName)
                put(android.provider.MediaStore.Images.Media.MIME_TYPE, mime)
                put(android.provider.MediaStore.Images.Media.RELATIVE_PATH, "Pictures/CodeGram")
                put(android.provider.MediaStore.Images.Media.IS_PENDING, 1)
            }
            val uri = resolver.insert(android.provider.MediaStore.Images.Media.EXTERNAL_CONTENT_URI, values)
                ?: return GallerySaveResult(false, "Could not create gallery entry")
            val copied = runCatching {
                resolver.openOutputStream(uri)?.use { out ->
                    srcFile.inputStream().use { inp -> inp.copyTo(out) }
                } ?: error("Output stream unavailable")
                true
            }.getOrDefault(false)
            if (!copied) {
                runCatching { resolver.delete(uri, null, null) }
                return GallerySaveResult(false, "Failed to save image")
            }
            values.clear()
            values.put(android.provider.MediaStore.Images.Media.IS_PENDING, 0)
            resolver.update(uri, values, null, null)
            GallerySaveResult(true, "Saved to Pictures/CodeGram")
        } else {
            // Android 8 & 9 legacy external storage path
            val picturesRoot = android.os.Environment.getExternalStoragePublicDirectory(
                android.os.Environment.DIRECTORY_PICTURES
            )
            val destDir = java.io.File(picturesRoot, "CodeGram")
            if (!destDir.exists() && !destDir.mkdirs()) {
                return GallerySaveResult(false, "Could not create Pictures/CodeGram folder")
            }
            val destFile = java.io.File(destDir, fileName)
            srcFile.inputStream().use { inp ->
                destFile.outputStream().use { out -> inp.copyTo(out) }
            }
            android.media.MediaScannerConnection.scanFile(
                context,
                arrayOf(destFile.absolutePath),
                arrayOf(mime),
                null
            )
            GallerySaveResult(true, "Saved to Pictures/CodeGram")
        }
    }.getOrElse { err ->
        GallerySaveResult(false, err.message?.take(60)?.ifBlank { "Failed to save image" } ?: "Failed to save image")
    }
}

object UserBubbleTokens {
    const val CORNER_TOP_START_DP = 20
    const val CORNER_TOP_END_DP = 20
    const val CORNER_BOTTOM_END_DP = 6
    const val CORNER_BOTTOM_START_DP = 20
    const val PADDING_HORIZONTAL_DP = 15
    const val PADDING_VERTICAL_DP = 10
    const val BORDER_WIDTH_DP = 1
    const val MAX_WIDTH_FRACTION = 0.82f
    const val ROW_HORIZONTAL_PADDING_DP = 32
    const val LIGHT_FILL_HEX = 0xFFE7EEF8L
    const val LIGHT_BORDER_HEX = 0x141D4ED8L
    const val DARK_FILL_HEX = 0xFF13255EL
    const val DARK_BORDER_HEX = 0x2493C5FDL

    fun maxWidthDp(rowWidthDp: Int): Float =
        rowWidthDp.coerceAtLeast(120) * MAX_WIDTH_FRACTION
}

@OptIn(ExperimentalFoundationApi::class)
@Composable
private fun UserBubble(
    text: String,
    attachments: List<ChatAttachment> = emptyList(),
    pastedBlocks: List<PastedPromptBlock> = emptyList(),
    onOpenImage: (ChatAttachment) -> Unit = {},
    onOpenFile: (String) -> Unit = {},
    onOpenPastedBlock: (PastedPromptBlock) -> Unit = {},
    onLongPress: () -> Unit,
    allowTextSelection: Boolean = true,
    onTextClick: (() -> Unit)? = null
) {
    val c = CodeGramThemeTokens.colors
    val imageAtts = attachments.filter { it.isImage }
    val fileAtts = attachments.filterNot { it.isImage }

    Column(
        modifier = Modifier.fillMaxWidth(),
        horizontalAlignment = Alignment.End,
        verticalArrangement = Arrangement.spacedBy(6.dp)
    ) {
        if (imageAtts.size == 1) {
            val att = imageAtts.first()
            val bmp by produceState<androidx.compose.ui.graphics.ImageBitmap?>(null, att.hostPath) {
                value = withContext(Dispatchers.IO) {
                    runCatching {
                        if (att.hostPath.isBlank()) return@runCatching null
                        val opts = android.graphics.BitmapFactory.Options().apply { inSampleSize = 2 }
                        android.graphics.BitmapFactory.decodeFile(att.hostPath, opts)?.asImageBitmap()
                    }.getOrNull()
                }
            }
            Surface(
                shape = RoundedCornerShape(16.dp),
                color = c.card,
                border = BorderStroke(1.dp, c.borderStrong),
                modifier = Modifier
                    .widthIn(max = 220.dp)
                    .combinedClickable(onClick = { onOpenImage(att) }, onLongClick = onLongPress)
            ) {
                if (bmp != null) {
                    Image(
                        bitmap = bmp!!,
                        contentDescription = att.displayName,
                        contentScale = ContentScale.Crop,
                        modifier = Modifier.size(width = 220.dp, height = 180.dp)
                    )
                } else {
                    Row(modifier = Modifier.padding(12.dp), verticalAlignment = Alignment.CenterVertically) {
                        CodeGramSvgIcon(R.drawable.ic_photo, null, size = 18.dp, tint = c.accent)
                        Spacer(modifier = Modifier.width(8.dp))
                        Text(att.displayName, color = c.textPrimary, fontSize = 12.5.sp, maxLines = 1, overflow = TextOverflow.Ellipsis)
                    }
                }
            }
        } else if (imageAtts.size >= 2) {
            val cols = MultiPhotoSelectionLogic.userBubbleGridColumns(imageAtts.size)
            val tileSize = if (cols >= 3) 78.dp else 106.dp
            val thumbTargetPx = if (cols >= 3) 260 else 360
            Column(verticalArrangement = Arrangement.spacedBy(6.dp), horizontalAlignment = Alignment.End) {
                imageAtts.chunked(cols).forEach { rowItems ->
                    Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                        rowItems.forEach { att ->
                            val bmp by produceState<androidx.compose.ui.graphics.ImageBitmap?>(null, att.hostPath) {
                                value = withContext(Dispatchers.IO) {
                                    runCatching {
                                        if (att.hostPath.isBlank()) return@runCatching null
                                        val bounds = android.graphics.BitmapFactory.Options().apply { inJustDecodeBounds = true }
                                        android.graphics.BitmapFactory.decodeFile(att.hostPath, bounds)
                                        val sample = MultiPhotoSelectionLogic.computeSampleSize(bounds.outWidth, bounds.outHeight, thumbTargetPx)
                                        val opts = android.graphics.BitmapFactory.Options().apply { inSampleSize = sample }
                                        android.graphics.BitmapFactory.decodeFile(att.hostPath, opts)?.asImageBitmap()
                                    }.getOrNull()
                                }
                            }
                            Surface(
                                shape = RoundedCornerShape(14.dp),
                                color = c.card,
                                border = BorderStroke(1.dp, c.borderStrong),
                                modifier = Modifier
                                    .size(tileSize)
                                    .combinedClickable(onClick = { onOpenImage(att) }, onLongClick = onLongPress)
                            ) {
                                if (bmp != null) {
                                    Image(bitmap = bmp!!, contentDescription = att.displayName, contentScale = ContentScale.Crop, modifier = Modifier.fillMaxSize())
                                } else {
                                    Box(contentAlignment = Alignment.Center) {
                                        CodeGramSvgIcon(R.drawable.ic_photo, null, size = 22.dp, tint = c.accent)
                                    }
                                }
                            }
                        }
                    }
                }
            }
        }

        fileAtts.forEach { att ->
            Surface(
                shape = RoundedCornerShape(14.dp),
                color = if (c.isDark) Color(0xFF1A2136) else c.userBubble,
                border = BorderStroke(1.dp, if (c.isDark) Color(0xFF2A3554) else c.border),
                modifier = Modifier.clickable { onOpenFile(att.guestPath) }
            ) {
                Row(
                    modifier = Modifier.padding(horizontal = 12.dp, vertical = 8.dp),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    CodeGramSvgIcon(R.drawable.ic_file_code, null, size = 16.dp, tint = c.accent)
                    Spacer(modifier = Modifier.width(8.dp))
                    Text(att.displayName, color = c.textPrimary, fontSize = 13.sp, maxLines = 1, overflow = TextOverflow.Ellipsis)
                    val sz = att.formattedSize()
                    if (sz.isNotBlank()) {
                        Spacer(modifier = Modifier.width(6.dp))
                        Text(sz, color = c.textMuted, fontSize = 11.sp)
                    }
                }
            }
        }

        pastedBlocks.forEach { block ->
            PastedPromptSentCard(
                block = block,
                onPreview = { onOpenPastedBlock(block) }
            )
        }

        if (text.isNotBlank()) {
            val rowWidthDp = (LocalConfiguration.current.screenWidthDp - UserBubbleTokens.ROW_HORIZONTAL_PADDING_DP)
                .coerceAtLeast(120)
            val maxBubbleWidth = UserBubbleTokens.maxWidthDp(rowWidthDp).dp
            val bubbleShape = RoundedCornerShape(
                topStart = UserBubbleTokens.CORNER_TOP_START_DP.dp,
                topEnd = UserBubbleTokens.CORNER_TOP_END_DP.dp,
                bottomEnd = UserBubbleTokens.CORNER_BOTTOM_END_DP.dp,
                bottomStart = UserBubbleTokens.CORNER_BOTTOM_START_DP.dp
            )
            val bubbleFill = Color(if (c.isDark) UserBubbleTokens.DARK_FILL_HEX else UserBubbleTokens.LIGHT_FILL_HEX)
            val bubbleBorder = Color(if (c.isDark) UserBubbleTokens.DARK_BORDER_HEX else UserBubbleTokens.LIGHT_BORDER_HEX)
            val bubbleHaptics = LocalHapticFeedback.current
            val surfaceModifier = Modifier
                .widthIn(max = maxBubbleWidth)
                .then(
                    if (!allowTextSelection) {
                        Modifier.combinedClickable(
                            onClick = { onTextClick?.invoke() },
                            onLongClick = onLongPress
                        )
                    } else {
                        // Persisted user text stays free of onLongClick hijack so native drag handles work.
                        Modifier
                    }
                )
            Surface(
                shape = bubbleShape,
                color = bubbleFill,
                border = BorderStroke(UserBubbleTokens.BORDER_WIDTH_DP.dp, bubbleBorder),
                modifier = surfaceModifier
            ) {
                if (allowTextSelection) {
                    SelectionContainer {
                        Text(
                            text = text,
                            color = MaterialTheme.colorScheme.onSurface,
                            fontSize = 15.5.sp,
                            lineHeight = 22.5.sp,
                            textAlign = TextAlign.Start,
                            modifier = Modifier.padding(
                                horizontal = UserBubbleTokens.PADDING_HORIZONTAL_DP.dp,
                                vertical = UserBubbleTokens.PADDING_VERTICAL_DP.dp
                            )
                        )
                    }
                } else {
                    Text(
                        text = text,
                        color = MaterialTheme.colorScheme.onSurface,
                        fontSize = 15.5.sp,
                        lineHeight = 22.5.sp,
                        textAlign = TextAlign.Start,
                        modifier = Modifier.padding(
                            horizontal = UserBubbleTokens.PADDING_HORIZONTAL_DP.dp,
                            vertical = UserBubbleTokens.PADDING_VERTICAL_DP.dp
                        )
                    )
                }
            }
        }
    }
}

/**
 * Minimal, compact inline thinking indicator (replaces the large "Thought for Xs · N tools" card).
 * - While streaming: small animated sparkle + subtle 3-dot pulse + "Thinking…" in muted color.
 * - When done: collapses to a compact one-line muted label; tapping opens Turn Activity if details exist.
 */
@Composable
private fun UnifiedReasoningActivityCard(
    message: ChatMessage,
    isStreaming: Boolean,
    hasFailure: Boolean,
    onOpenTurnActivity: (List<ToolStep>) -> Unit
) {
    val c = CodeGramThemeTokens.colors
    val realTools = remember(message.toolSteps) {
        TurnActivityFormatter.realToolSteps(message.toolSteps)
    }
    val hasDetails = remember(message.thoughtsText, realTools) {
        TurnActivityFormatter.effectiveThoughts(message).isNotBlank() || realTools.isNotEmpty()
    }
    val collapsedLabel = remember(
        message.thoughtsText,
        message.currentThoughtHeading,
        message.toolSteps,
        message.thinkingDurationMs
    ) {
        TurnActivityFormatter.unifiedCollapsedTitle(message)
    }

    val activeRunningStep = remember(realTools) {
        realTools.lastOrNull { it.status == StepStatus.RUNNING }
    }
    val streamingHeaderLabel = remember(activeRunningStep) {
        when {
            activeRunningStep == null -> "Thinking\u2026"
            activeRunningStep.label.contains("build", true) ||
                activeRunningStep.label.contains("gradle", true) ||
                activeRunningStep.label.contains("ci", true) ||
                activeRunningStep.label.contains("actions", true) ||
                activeRunningStep.command.contains("gradle", true) -> "Building\u2026"
            activeRunningStep.kind.equals("execute", true) ||
                activeRunningStep.label.contains("command", true) ||
                activeRunningStep.label.contains("run", true) -> "Running\u2026"
            else -> "Thinking\u2026"
        }
    }

    Row(
        modifier = Modifier
            .clip(RoundedCornerShape(10.dp))
            .clickable(enabled = hasDetails) { onOpenTurnActivity(realTools) }
            .padding(vertical = 3.dp, horizontal = 2.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(6.dp)
    ) {
        if (isStreaming) {
            StreamingSparkleHeaderContent(label = streamingHeaderLabel)
        } else {
            CodeGramSvgIcon(
                resId = if (hasFailure) R.drawable.ic_warning else R.drawable.ic_sparkle,
                contentDescription = null,
                size = 12.dp,
                tint = if (hasFailure) Color(0xFFF59E0B) else c.textMuted.copy(alpha = 0.78f)
            )
            Text(
                text = collapsedLabel,
                color = if (hasFailure) Color(0xFFF59E0B) else c.textMuted,
                fontSize = 12.sp,
                fontWeight = FontWeight.Normal,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis
            )
            if (hasDetails) {
                CodeGramSvgIcon(
                    resId = R.drawable.ic_chevron_right,
                    contentDescription = "View details",
                    size = 12.dp,
                    tint = c.textMuted.copy(alpha = 0.65f)
                )
            }
        }
    }
}

@Composable
private fun LiveThoughtPreviewCard(
    message: ChatMessage,
    mode: ThoughtDisplayMode,
    onOpenTurnActivity: (List<ToolStep>) -> Unit
) {
    val c = CodeGramThemeTokens.colors
    var expanded by remember(message.id) { mutableStateOf(false) }
    val isLive = mode == ThoughtDisplayMode.LIVE_PREVIEW

    // Auto-collapse smoothly whenever answer text begins / turn completes
    LaunchedEffect(mode) {
        if (mode == ThoughtDisplayMode.COLLAPSED) {
            expanded = false
        }
    }

    val headerLabel = remember(message.thoughtsText, message.currentThoughtHeading) {
        ThoughtDisplayLogic.resolveHeaderLabel(message.thoughtsText, message.currentThoughtHeading)
    }
    val realTools = remember(message.toolSteps) {
        TurnActivityFormatter.realToolSteps(message.toolSteps)
    }
    val collapsedLabel = remember(message.thinkingDurationMs, realTools.size) {
        val base = ThoughtDisplayLogic.formatThoughtToggleLabel(message.thinkingDurationMs)
        if (realTools.isNotEmpty()) "$base · ${realTools.size} ${if (realTools.size == 1) "step" else "steps"}" else base
    }

    var liveElapsedMs by remember(message.id) { mutableLongStateOf(message.thinkingDurationMs.coerceAtLeast(0L)) }
    LaunchedEffect(message.id, isLive) {
        if (isLive) {
            val origin = System.currentTimeMillis() - message.thinkingDurationMs.coerceAtLeast(0L)
            while (true) {
                liveElapsedMs = (System.currentTimeMillis() - origin).coerceAtLeast(0L)
                kotlinx.coroutines.delay(100L)
            }
        } else {
            liveElapsedMs = message.thinkingDurationMs.coerceAtLeast(0L)
        }
    }

    val chevronAngle by animateFloatAsState(
        targetValue = if (expanded) 90f else 0f,
        animationSpec = tween(180),
        label = "thoughtChevron"
    )
    val previewScroll = rememberScrollState()
    LaunchedEffect(message.thoughtsText.length, isLive, expanded) {
        if (isLive && !expanded) {
            previewScroll.animateScrollTo(previewScroll.maxValue, tween(160))
        }
    }

    val cardBg = if (c.isDark) Color(0xFF0E1320) else Color(0xFFF3F6FC)
    val cardBorder = if (isLive) c.accent.copy(alpha = 0.42f) else c.border

    AnimatedContent(
        targetState = isLive,
        transitionSpec = {
            fadeIn(tween(200)) togetherWith fadeOut(tween(160))
        },
        label = "thoughtModeSwitch"
    ) { liveMode ->
        if (liveMode) {
            Surface(
                shape = RoundedCornerShape(14.dp),
                color = cardBg,
                border = BorderStroke(1.dp, cardBorder),
                modifier = Modifier
                    .fillMaxWidth()
                    .clip(RoundedCornerShape(14.dp))
                    .clickable { expanded = !expanded }
            ) {
                Row(modifier = Modifier.fillMaxWidth().height(IntrinsicSize.Min)) {
                    // Slim vertical accent bar on the left
                    Box(
                        modifier = Modifier
                            .width(2.5.dp)
                            .fillMaxHeight()
                            .background(c.accent)
                    )
                    Column(
                        modifier = Modifier
                            .weight(1f)
                            .padding(horizontal = 12.dp, vertical = 9.dp),
                        verticalArrangement = Arrangement.spacedBy(5.dp)
                    ) {
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(7.dp)
                        ) {
                            LiveThoughtPulseSparkle(tint = c.accent)
                            Text(
                                text = headerLabel,
                                color = c.textPrimary,
                                fontSize = 12.5.sp,
                                fontWeight = FontWeight.SemiBold,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis,
                                modifier = Modifier.weight(1f)
                            )
                            Text(
                                text = ThoughtDisplayLogic.formatLiveTimer(liveElapsedMs),
                                color = c.accent,
                                fontSize = 11.5.sp,
                                fontFamily = FontFamily.Monospace,
                                fontWeight = FontWeight.Medium
                            )
                            CodeGramSvgIcon(
                                resId = R.drawable.ic_chevron_right,
                                contentDescription = if (expanded) "Collapse thought" else "Expand thought",
                                size = 14.dp,
                                tint = c.textMuted,
                                modifier = Modifier.graphicsLayer { rotationZ = chevronAngle }
                            )
                        }

                        if (!expanded) {
                            // Sleek 2-line auto-scrolling live preview with subtle top fade
                            Box(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .heightIn(max = 36.dp)
                            ) {
                                Text(
                                    text = message.thoughtsText.trim(),
                                    color = c.textMuted.copy(alpha = 0.88f),
                                    fontSize = 12.sp,
                                    lineHeight = 17.sp,
                                    modifier = Modifier
                                        .fillMaxWidth()
                                        .verticalScroll(previewScroll)
                                )
                                Box(
                                    modifier = Modifier
                                        .fillMaxWidth()
                                        .height(10.dp)
                                        .align(Alignment.TopCenter)
                                        .background(
                                            Brush.verticalGradient(
                                                colors = listOf(cardBg, Color.Transparent)
                                            )
                                        )
                                )
                            }
                        }

                        AnimatedVisibility(visible = expanded) {
                            Text(
                                text = message.thoughtsText.trim(),
                                color = c.textMuted.copy(alpha = 0.92f),
                                fontSize = 12.sp,
                                lineHeight = 18.sp,
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .padding(top = 2.dp)
                            )
                        }
                    }
                }
            }
        } else {
            // Auto-collapsed single-line toggle row once answer starts or turn completes
            Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                Row(
                    modifier = Modifier
                        .clip(RoundedCornerShape(10.dp))
                        .clickable { expanded = !expanded }
                        .padding(vertical = 3.dp, horizontal = 2.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(6.dp)
                ) {
                    CodeGramSvgIcon(
                        resId = R.drawable.ic_sparkle,
                        contentDescription = null,
                        size = 12.dp,
                        tint = c.textMuted.copy(alpha = 0.82f)
                    )
                    Text(
                        text = collapsedLabel,
                        color = c.textMuted,
                        fontSize = 12.sp,
                        fontWeight = FontWeight.Medium,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis
                    )
                    CodeGramSvgIcon(
                        resId = R.drawable.ic_chevron_right,
                        contentDescription = if (expanded) "Hide thought" else "Show thought",
                        size = 12.5.dp,
                        tint = c.textMuted.copy(alpha = 0.7f),
                        modifier = Modifier.graphicsLayer { rotationZ = chevronAngle }
                    )
                }

                AnimatedVisibility(visible = expanded) {
                    Surface(
                        shape = RoundedCornerShape(14.dp),
                        color = cardBg,
                        border = BorderStroke(1.dp, c.border),
                        modifier = Modifier.fillMaxWidth()
                    ) {
                        Row(modifier = Modifier.fillMaxWidth().height(IntrinsicSize.Min)) {
                            Box(
                                modifier = Modifier
                                    .width(2.5.dp)
                                    .fillMaxHeight()
                                    .background(c.accent.copy(alpha = 0.55f))
                            )
                            Column(
                                modifier = Modifier
                                    .weight(1f)
                                    .padding(horizontal = 12.dp, vertical = 10.dp),
                                verticalArrangement = Arrangement.spacedBy(8.dp)
                            ) {
                                Text(
                                    text = message.thoughtsText.trim(),
                                    color = c.textMuted,
                                    fontSize = 12.sp,
                                    lineHeight = 18.sp
                                )
                                if (realTools.isNotEmpty()) {
                                    Text(
                                        text = "View ${realTools.size} tool ${if (realTools.size == 1) "step" else "steps"}",
                                        color = c.accent,
                                        fontSize = 12.sp,
                                        fontWeight = FontWeight.Medium,
                                        modifier = Modifier.clickable { onOpenTurnActivity(realTools) }
                                    )
                                }
                            }
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun LiveThoughtPulseSparkle(tint: Color) {
    val infinite = rememberInfiniteTransition(label = "thoughtPulse")
    val alpha by infinite.animateFloat(
        initialValue = 0.5f,
        targetValue = 1f,
        animationSpec = infiniteRepeatable(tween(720), RepeatMode.Reverse),
        label = "tpAlpha"
    )
    val scale by infinite.animateFloat(
        initialValue = 0.9f,
        targetValue = 1.12f,
        animationSpec = infiniteRepeatable(tween(720), RepeatMode.Reverse),
        label = "tpScale"
    )
    CodeGramSvgIcon(
        resId = R.drawable.ic_sparkle,
        contentDescription = null,
        size = 13.5.dp,
        tint = tint.copy(alpha = alpha),
        modifier = Modifier.graphicsLayer {
            scaleX = scale
            scaleY = scale
        }
    )
}

@Composable
private fun StreamingSparkleHeaderContent(label: String) {
    val c = CodeGramThemeTokens.colors
    val infinite = rememberInfiniteTransition(label = "compactThinking")
    val wave1 by infinite.animateFloat(-2.5f, 2f, infiniteRepeatable(tween(460), RepeatMode.Reverse), label = "tw1")
    val wave2 by infinite.animateFloat(-2.5f, 2f, infiniteRepeatable(tween(460, delayMillis = 120), RepeatMode.Reverse), label = "tw2")
    val wave3 by infinite.animateFloat(-2.5f, 2f, infiniteRepeatable(tween(460, delayMillis = 240), RepeatMode.Reverse), label = "tw3")
    val dot1 by infinite.animateFloat(0.32f, 1f, infiniteRepeatable(tween(460), RepeatMode.Reverse), label = "td1")
    val dot2 by infinite.animateFloat(0.32f, 1f, infiniteRepeatable(tween(460, delayMillis = 120), RepeatMode.Reverse), label = "td2")
    val dot3 by infinite.animateFloat(0.32f, 1f, infiniteRepeatable(tween(460, delayMillis = 240), RepeatMode.Reverse), label = "td3")
    val sparkleAlpha by infinite.animateFloat(0.6f, 1f, infiniteRepeatable(tween(720), RepeatMode.Reverse), label = "ts")
    val sparkleScale by infinite.animateFloat(0.92f, 1.12f, infiniteRepeatable(tween(720), RepeatMode.Reverse), label = "tss")
    val sparkleRotation by infinite.animateFloat(0f, 360f, infiniteRepeatable(tween(3200, easing = LinearEasing), RepeatMode.Restart), label = "tsr")

    CodeGramSvgIcon(
        resId = R.drawable.ic_sparkle,
        contentDescription = null,
        size = 13.5.dp,
        tint = c.accent.copy(alpha = sparkleAlpha),
        modifier = Modifier.graphicsLayer {
            rotationZ = sparkleRotation
            scaleX = sparkleScale
            scaleY = sparkleScale
        }
    )
    Text(
        text = label,
        color = c.textMuted,
        fontSize = 12.5.sp,
        fontWeight = FontWeight.Medium,
        maxLines = 1
    )
    Row(horizontalArrangement = Arrangement.spacedBy(3.dp), verticalAlignment = Alignment.CenterVertically) {
        Box(Modifier.size(3.5.dp).graphicsLayer { translationY = wave1 * density }.alpha(dot1).clip(CircleShape).background(c.accent))
        Box(Modifier.size(3.5.dp).graphicsLayer { translationY = wave2 * density }.alpha(dot2).clip(CircleShape).background(c.accent))
        Box(Modifier.size(3.5.dp).graphicsLayer { translationY = wave3 * density }.alpha(dot3).clip(CircleShape).background(c.accent))
    }
}

@OptIn(ExperimentalFoundationApi::class)
@Composable
private fun AssistantTurnBlock(
    message: ChatMessage,
    userPrompt: String = "",
    sessionMode: SessionMode = SessionMode.CHAT,
    isStreaming: Boolean,
    isStopRequestedForMessage: Boolean = false,
    onRevealedLengthChanged: ((Int) -> Unit)? = null,
    showInlineStatusRow: Boolean = true,
    splitTaskHudHeader: Boolean = false,
    onUndo: () -> Unit,
    onOpenFile: (String) -> Unit,
    onOpenImage: (ChatAttachment) -> Unit = {},
    onSaveImage: (ChatAttachment) -> Unit = {},
    onRegenerate: () -> Unit = {},
    onDeleteImage: (ChatAttachment) -> Unit = {},
    onNotify: (String) -> Unit = {},
    onOpenTurnActivity: (List<ToolStep>) -> Unit = {},
    onOpenReviewChanges: () -> Unit = {},
    onOpenDeliverable: (DeliverableFile) -> Unit = {},
    onOpenCanvasArtifact: (CanvasArtifact) -> Unit = {},
    onDownloadDeliverable: (DeliverableFile) -> Unit = {},
    onOpenHtmlPreview: (String) -> Unit = {},
    resolveHostFile: (String) -> java.io.File? = { null },
    apkArtifacts: Map<String, ApkArtifactMeta> = emptyMap(),
    apkDownloadProgress: Map<String, Int> = emptyMap(),
    apkDownloadErrors: Map<String, String> = emptyMap(),
    onDownloadApkArtifact: (ApkArtifactMeta) -> Unit = {},
    onInstallApkArtifact: (ApkArtifactMeta) -> Unit = {},
    onOpenInstalledApp: (String) -> Unit = {},
    liveBrowserState: com.codegram.android.runtime.LiveBrowserController.LiveUiState =
        com.codegram.android.runtime.LiveBrowserController.LiveUiState(),
    liveBrowserController: com.codegram.android.runtime.LiveBrowserController? = null,
    onOpenCiUrl: (String) -> Unit = {},
    activeCiStatus: String = "",
    isBackgroundBuildActive: Boolean = false,
    buildCompletedSteps: Int = 0,
    buildTotalSteps: Int = 0,
    onOpenBuildStatus: () -> Unit = {},
    taskExecutionTree: com.codegram.android.data.TaskExecutionTreeState? = null,
    liveStatusFlow: kotlinx.coroutines.flow.StateFlow<String>? = null,
    turnStartedAtFlow: kotlinx.coroutines.flow.StateFlow<Long>? = null,
    onStopTask: () -> Unit = {},
    onOpenTaskFile: (String) -> Unit = onOpenFile,
    allowApkCard: Boolean = true,
    allowCiChip: Boolean = true,
    onOpenInterviewFallback: (String) -> Unit = {},
    onRetryInterviewFallback: () -> Unit = {},
    onSkipInterviewFallback: () -> Unit = {},
    onLongPress: () -> Unit
) {
    val c = CodeGramThemeTokens.colors
    val clipboard = LocalClipboardManager.current
    val showUnifiedCard = remember(message.thoughtsText, message.toolSteps, message.content, isStreaming) {
        ChatDisplayGuards.shouldShowUnifiedReasoningCard(message, isStreaming)
    }
    val thoughtMode = remember(message.thoughtsText, message.content, isStreaming) {
        ThoughtDisplayLogic.resolveMode(message.thoughtsText, message.content, isStreaming)
    }
    val liveImageState = remember(message.toolSteps, message.attachments, message.currentThoughtHeading, message.content, userPrompt, isStreaming) {
        GeneratedImageExtractor.resolveLiveImageState(message, isStreaming, userPrompt)
    }
    val showImagePlaceholder = liveImageState.showPlaceholder
    val hasInProgressInterview = remember(message.content, isStreaming) {
        isStreaming && com.codegram.android.data.InterviewBlockSanitizer.containsInProgressInterviewBlock(message.content)
    }
    val hasUnparsedInterview = remember(message.content, isStreaming) {
        !isStreaming && com.codegram.android.data.InterviewBlockSanitizer.containsUnparsedInterviewBlock(message.content)
    }
    // Raw codegram-interview JSON must NEVER be rendered in a chat bubble, even when invalid.
    val sanitizedContentForExtraction = remember(message.content, isStreaming) {
        val strippedMemory = com.codegram.android.data.MemoryMarkerLogic.stripMemoryMarkers(message.content, isStreaming = isStreaming)
        val strippedTitle = com.codegram.android.data.ChatTitleMarkerLogic.stripTitleMarkers(strippedMemory, isStreaming = isStreaming)
        val strippedImages = GeneratedImageExtractor.stripImageLinks(strippedTitle)
        com.codegram.android.data.InterviewBlockSanitizer.sanitizeForDisplay(strippedImages)
    }
    val cleanDisplayContent = remember(sanitizedContentForExtraction, sessionMode) {
        LinkSanitizer.stripBrokenFileLinks(
            ChatModeClutterFilter.stripChatModePathsAndNoise(sanitizedContentForExtraction, sessionMode)
        )
    }
    val showUndo = remember(sessionMode, message.diffs, message.shadowGitRef) {
        ChatModeClutterFilter.shouldShowUndoButton(sessionMode, message.hasFileChanges, message.shadowGitRef) &&
            ChatDisplayGuards.shouldShowUndoButton(message)
    }
    // Single render source of truth: strictly deduplicated generated images created/modified in this turn
    val generatedImages = remember(message.attachments, message.createdAt) {
        GeneratedImageExtractor.deduplicateImageAttachments(message.attachments)
            .filter { att ->
                if (!att.isImage || att.hostPath.isBlank()) return@filter false
                val srcFile = att.guestPath.takeIf { it.isNotBlank() }?.let { resolveHostFile(it) }
                val checkFile = if (srcFile != null && srcFile.isFile) srcFile else java.io.File(att.hostPath)
                checkFile.isFile && TurnReplayDedupLogic.isFileFromCurrentTurn(checkFile.lastModified(), message.createdAt)
            }
    }
    val nonImageDiffs = remember(message.diffs, generatedImages) {
        message.diffs.filterNot { diff ->
            GeneratedImageExtractor.isDuplicateOfImageAttachments(diff.file, generatedImages)
        }
    }
    val editedTreeFilePaths = remember(taskExecutionTree?.entries) {
        taskExecutionTree?.entries
            ?.filterIsInstance<com.codegram.android.data.ExecutionTimelineEntry.Edit>()
            ?.map { it.record.path }
            ?.filter { it.isNotBlank() }
            .orEmpty()
    }
    val referencedFiles = remember(sessionMode, nonImageDiffs, editedTreeFilePaths, generatedImages, message.createdAt) {
        if (!ChatModeClutterFilter.shouldShowRawFileChips(sessionMode)) {
            emptyList()
        } else {
            TurnReplayDedupLogic.filterCurrentTurnFileChips(
                diffPaths = nonImageDiffs.map { it.file },
                editedTreePaths = editedTreeFilePaths,
                turnStartedAtMillis = message.createdAt,
                resolveLastModifiedMs = { path ->
                    val f = resolveHostFile(path)
                    if (f != null && f.isFile) f.lastModified() else null
                }
            ).filterNot { path ->
                GeneratedImageExtractor.isDuplicateOfImageAttachments(path, generatedImages)
            }
        }
    }
    // Real persisted deliverables ONLY (persisted from real successful tool calls / workspace diff).
    // Never regex-extract card candidates from assistant prose or tool text.
    // Suppress duplicate IMG deliverable cards when the inline generated image preview already renders.
    val canvasArtifacts = remember(message.deliverables, generatedImages) {
        CanvasArtifactLogic.filterOutDuplicateInlineImages(message.deliverables, generatedImages)
    }
    val primaryDeliverableCardState = remember(
        sessionMode,
        isStreaming,
        userPrompt,
        message.toolSteps,
        canvasArtifacts
    ) {
        DeliverableCardTransitionLogic.resolveCardState(
            sessionMode = sessionMode,
            isStreaming = isStreaming,
            userPrompt = userPrompt,
            toolSteps = message.toolSteps,
            readyArtifact = canvasArtifacts.firstOrNull()
        )
    }
    val diffTotals = remember(nonImageDiffs) {
        if (nonImageDiffs.isNotEmpty()) UnifiedDiffParser.parseFromFileDiffs(nonImageDiffs) else null
    }
    val hasFailure = remember(message.toolSteps) { TurnActivityFormatter.hasFailure(message.toolSteps) }
    val showTaskHud = sessionMode == SessionMode.TASK &&
        taskExecutionTree != null &&
        (isStreaming || taskExecutionTree.hasAnyRealData)

    val assistantHaptics = LocalHapticFeedback.current
    val assistantCtx = LocalContext.current
    val singleCopyText = remember(message.id, message.content) {
        com.codegram.android.data.ChatBranchHelper.formatSingleMessageForCopy(message)
    }
    var copiedMessage by remember(message.id) { mutableStateOf(false) }
    LaunchedEffect(copiedMessage) {
        if (copiedMessage) {
            kotlinx.coroutines.delay(1_800L)
            copiedMessage = false
        }
    }
    Column(
        modifier = Modifier.fillMaxWidth(),
        verticalArrangement = Arrangement.spacedBy(10.dp)
    ) {
        // Style 5: Split-Header Pro IDE HUD strictly in Task mode (single source of truth)
        if (showTaskHud && taskExecutionTree != null) {
            com.codegram.android.ui.components.TaskExecutionTreeHud(
                state = taskExecutionTree,
                onStop = onStopTask,
                onOpenFile = onOpenTaskFile,
                onNotify = onNotify,
                liveStatusFlow = if (isStreaming) liveStatusFlow else null,
                showStatusHeader = !splitTaskHudHeader,
                showThoughtRow = !splitTaskHudHeader,
                showBodyContent = true
            )
        }

        // Legacy post-turn summary shown ONLY when TaskExecutionTreeHud is absent (zero duplicates)
        if (!showTaskHud &&
            ChatModeClutterFilter.shouldShowCollapsedActivityHeader(
                sessionMode = sessionMode,
                hasActivitySteps = ChatDisplayGuards.shouldShowActivityCard(message.toolSteps),
                isStreaming = isStreaming || isBackgroundBuildActive
            ) && !showImagePlaceholder
        ) {
            UnifiedReasoningActivityCard(
                message = message,
                isStreaming = false,
                hasFailure = hasFailure,
                onOpenTurnActivity = onOpenTurnActivity
            )
        }

        // Inline Live Browser Agent Card (strictly inside assistant message card; old chats never create WebView)
        val isLiveBrowserForMsg = liveBrowserState.activeMessageId == message.id
        val browserTraceForMsg = if (isLiveBrowserForMsg) {
            liveBrowserState.trace
        } else {
            message.browserTrace
        }
        if (browserTraceForMsg != null && (
                browserTraceForMsg.steps.isNotEmpty() ||
                    browserTraceForMsg.currentUrl.isNotBlank() ||
                    isLiveBrowserForMsg && liveBrowserState.webViewAlive
                )
        ) {
            BrowserInlineCard(
                trace = browserTraceForMsg,
                isLiveForThisMessage = isLiveBrowserForMsg,
                webViewAlive = isLiveBrowserForMsg && liveBrowserState.webViewAlive,
                canGoBack = isLiveBrowserForMsg && liveBrowserState.canGoBack,
                pendingApproval = if (isLiveBrowserForMsg) liveBrowserState.pendingApproval else null,
                controller = if (isLiveBrowserForMsg) liveBrowserController else null
            )
        }

        // Real Error / Cancelled image-generation state with working Retry button
        if (liveImageState.showErrorOrCancelled && generatedImages.isEmpty()) {
            Surface(
                shape = RoundedCornerShape(16.dp),
                color = if (c.isDark) Color(0xFF1A1418) else c.cardAlt,
                border = BorderStroke(1.dp, c.danger.copy(alpha = 0.4f)),
                modifier = Modifier.fillMaxWidth()
            ) {
                Row(
                    modifier = Modifier.padding(horizontal = 14.dp, vertical = 12.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(10.dp)
                ) {
                    CodeGramSvgIcon(R.drawable.ic_warning, null, size = 18.dp, tint = c.danger)
                    Column(modifier = Modifier.weight(1f)) {
                        Text(liveImageState.statusText, color = c.textPrimary, fontSize = 13.5.sp, fontWeight = FontWeight.SemiBold)
                        if (liveImageState.errorMessage.isNotBlank()) {
                            Text(liveImageState.errorMessage, color = c.textMuted, fontSize = 12.sp, maxLines = 2, overflow = TextOverflow.Ellipsis)
                        }
                    }
                    Surface(
                        shape = RoundedCornerShape(999.dp),
                        color = c.accent.copy(alpha = 0.16f),
                        border = BorderStroke(1.dp, c.accent.copy(alpha = 0.5f)),
                        modifier = Modifier.clickable(onClick = onRegenerate)
                    ) {
                        Text("Retry", color = c.accent, fontSize = 12.sp, fontWeight = FontWeight.SemiBold, modifier = Modifier.padding(horizontal = 12.dp, vertical = 6.dp))
                    }
                }
            }
        }

        // Compact inline Multi-File Edit Summary Card strictly in Task mode when HUD is absent
        if (!showTaskHud && ChatModeClutterFilter.shouldShowDiffCard(sessionMode, nonImageDiffs.size) && diffTotals != null) {
            Surface(
                shape = RoundedCornerShape(12.dp),
                color = if (c.isDark) Color(0xFF131824) else c.card,
                border = BorderStroke(1.dp, c.accent.copy(alpha = 0.4f)),
                modifier = Modifier
                    .fillMaxWidth()
                    .sapphireCardShimmer(cornerRadius = 12.dp)
                    .pressScaleAnimation(pressedScale = 0.985f)
                    .clickable(onClick = onOpenReviewChanges)
            ) {
                Row(
                    modifier = Modifier.padding(horizontal = 12.dp, vertical = 10.dp),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    CodeGramSvgIcon(R.drawable.ic_code, null, size = 16.dp, tint = c.accent)
                    Spacer(modifier = Modifier.width(8.dp))
                    Text(
                        text = "Edited ${nonImageDiffs.size} ${if (nonImageDiffs.size == 1) "file" else "files"}",
                        color = c.textPrimary,
                        fontSize = 13.sp,
                        fontWeight = FontWeight.SemiBold,
                        modifier = Modifier.weight(1f)
                    )
                    Text("+${diffTotals.totalAdded} ", color = Color(0xFF6EE7B7), fontSize = 12.sp, fontFamily = FontFamily.Monospace)
                    Text("-${diffTotals.totalRemoved}", color = Color(0xFFFCA5A5), fontSize = 12.sp, fontFamily = FontFamily.Monospace)
                    Spacer(modifier = Modifier.width(6.dp))
                    CodeGramSvgIcon(R.drawable.ic_chevron_right, null, size = 15.dp, tint = c.textMuted)
                }
            }
        }

        if (!showTaskHud && message.buildMilestones.isNotEmpty()) {
            BuildMilestonesBlock(
                milestones = message.buildMilestones,
                isActive = isStreaming || isBackgroundBuildActive
            )
        }

        // Live In-Progress Deliverable CardView -> Instant Open Transition (above closing summary in Chat mode)
        AnimatedContent(
            targetState = primaryDeliverableCardState,
            transitionSpec = {
                fadeIn(tween(220)) togetherWith fadeOut(tween(180))
            },
            label = "deliverableCardTransition"
        ) { cardState ->
            when (cardState) {
                is DeliverableCardState.CreatingDocument -> {
                    CanvasCreatingCardView(state = cardState)
                }
                is DeliverableCardState.Ready -> {
                    CanvasArtifactCardView(
                        artifact = cardState.artifact,
                        subtitleOverride = cardState.subtitle,
                        onOpen = { onOpenCanvasArtifact(cardState.artifact) }
                    )
                }
                DeliverableCardState.Hidden -> Unit
            }
        }

        val startedLiveFromBlank = remember(message.id) { mutableStateOf(isStreaming && cleanDisplayContent.isBlank()) }
        if (isStreaming && cleanDisplayContent.isBlank()) {
            startedLiveFromBlank.value = true
        }
        var isMarkdownRevealing by remember(message.id) { mutableStateOf(false) }
        if (cleanDisplayContent.isBlank() && isMarkdownRevealing) {
            isMarkdownRevealing = false
        }

        if (cleanDisplayContent.isNotBlank()) {
            val netWarn = com.codegram.android.data.NETWORK_DROP_WARNING_TEXT
            val hasNetworkWarning = cleanDisplayContent.contains(netWarn)
            val bodyWithoutWarning = if (hasNetworkWarning) {
                cleanDisplayContent.replace(netWarn, "").trim()
            } else {
                cleanDisplayContent
            }
            // Per-message SelectionContainer so Android drag handles and "Select all" stay strictly inside this 1 reply.
            val bodyContent: @Composable () -> Unit = {
                if (bodyWithoutWarning.isNotBlank()) {
                    val isStoppedOrErrored = isStopRequestedForMessage ||
                        hasNetworkWarning ||
                        taskExecutionTree?.status == com.codegram.android.data.TaskRunStatus.STOPPED ||
                        taskExecutionTree?.status == com.codegram.android.data.TaskRunStatus.FAILED
                    LiveStreamingMarkdownBlock(
                        messageId = message.id,
                        text = bodyWithoutWarning,
                        isStreaming = isStreaming,
                        isStoppedOrErrored = isStoppedOrErrored,
                        startedFromBlank = startedLiveFromBlank.value,
                        onOpenFile = onOpenFile,
                        onRevealedLengthChanged = onRevealedLengthChanged,
                        onRevealActiveChanged = { active ->
                            if (isMarkdownRevealing != active) {
                                isMarkdownRevealing = active
                            }
                        }
                    )
                }
                if (hasNetworkWarning) {
                    Text(
                        text = netWarn,
                        color = if (c.isDark) Color(0xFFF87171) else Color(0xFFDC2626),
                        fontSize = 13.5.sp,
                        fontWeight = FontWeight.Medium,
                        lineHeight = 19.sp
                    )
                }
            }
            // Keep SelectionContainer strictly OFF while streaming/revealing so live text updates
            // never invalidate selection geometry or trigger full-screen redraw blinks.
            if (isStreaming || isMarkdownRevealing) {
                Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                    bodyContent()
                }
            } else {
                SelectionContainer {
                Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                    bodyContent()
                }
                }
            }
        }

        if (hasUnparsedInterview) {
            InterviewFallbackActionCard(
                onRetry = onRetryInterviewFallback,
                onSkipAndBuild = onSkipInterviewFallback
            )
        }

        // Single unified borderless live status indicator (zero stacked duplicates, zero boxy card):
        // - Chat mode -> Option 1: LiquidShimmerIndicatorRow
        // - Task mode -> Option 5: DotMatrixWaveIndicatorRow
        val activeTool = remember(message.toolSteps) {
            message.toolSteps.lastOrNull { it.status == StepStatus.RUNNING }
        }
        val realToolsCount = remember(message.toolSteps) {
            TurnActivityFormatter.realToolSteps(message.toolSteps).size
        }
        val liveStartedAtMs = remember(message.id) { System.currentTimeMillis() }
        val indicatorState = remember(
            sessionMode,
            isStreaming,
            cleanDisplayContent,
            isBackgroundBuildActive,
            activeCiStatus,
            activeTool?.label,
            showImagePlaceholder,
            liveImageState.statusText,
            buildCompletedSteps,
            buildTotalSteps,
            realToolsCount,
            thoughtMode,
            liveStartedAtMs
        ) {
            StreamingIndicatorLogic.resolve(
                sessionMode = sessionMode,
                isStreaming = isStreaming,
                hasTextContent = cleanDisplayContent.isNotBlank(),
                isBackgroundBuildActive = isBackgroundBuildActive,
                activeCiLabel = activeCiStatus,
                activeToolLabel = activeTool?.label.orEmpty(),
                imageStatusLabel = when {
                    hasInProgressInterview -> com.codegram.android.data.InterviewBlockSanitizer.PREPARING_QUESTIONS_LABEL
                    showImagePlaceholder -> liveImageState.statusText
                    else -> ""
                },
                completedSteps = buildCompletedSteps,
                totalSteps = buildTotalSteps,
                startedAtMs = liveStartedAtMs,
                hasRealTools = realToolsCount > 0,
                suppressForLiveThought = false
            )
        }
        var lastActiveIndicator by remember { mutableStateOf<StreamingIndicatorState>(StreamingIndicatorState.Idle) }
        if (indicatorState !is StreamingIndicatorState.Idle) {
            lastActiveIndicator = indicatorState
        }
        val hasDeliverableCardNow = primaryDeliverableCardState !is DeliverableCardState.Hidden
        val showMatrixThoughtRow = showInlineStatusRow &&
            isStreaming &&
            sessionMode == SessionMode.CHAT &&
            (liveStatusFlow != null || cleanDisplayContent.isBlank()) &&
            !hasDeliverableCardNow &&
            !showImagePlaceholder &&
            !hasInProgressInterview
        AnimatedVisibility(
            visible = indicatorState !is StreamingIndicatorState.Idle &&
                ((showInlineStatusRow && !showTaskHud) || isBackgroundBuildActive) &&
                !(showMatrixThoughtRow && liveStatusFlow != null),
            enter = fadeIn() + expandVertically(),
            exit = fadeOut(tween(180)) + shrinkVertically()
        ) {
            when (val active = if (indicatorState !is StreamingIndicatorState.Idle) indicatorState else lastActiveIndicator) {
                is StreamingIndicatorState.LiquidShimmerIndicator -> {
                    LiquidShimmerIndicatorRow(
                        state = active,
                        onClick = {
                            if (active.opensDetails) {
                                onOpenTurnActivity(TurnActivityFormatter.realToolSteps(message.toolSteps))
                            }
                        }
                    )
                }
                is StreamingIndicatorState.DotMatrixWaveIndicator -> {
                    DotMatrixWaveIndicatorRow(
                        state = active,
                        onClick = {
                            if (active.opensBuildStatus) {
                                onOpenBuildStatus()
                            } else {
                                onOpenTurnActivity(TurnActivityFormatter.realToolSteps(message.toolSteps))
                            }
                        }
                    )
                }
                StreamingIndicatorState.Idle -> Unit
            }
        }

        // Option 5: 3x3 Sapphire Dot Matrix + muted plain live status + elapsed timer (Chat mode)
        var heldRealThought by remember(message.id) { mutableStateOf("") }
        val activeRealThought = RealThoughtHoldTracker.resolveDisplayedThought(
            isStreaming = isStreaming,
            hasFinalAnswerContent = cleanDisplayContent.isNotBlank(),
            hasDeliverableCard = hasDeliverableCardNow,
            rawThoughtText = message.thoughtsText,
            heldThoughtText = heldRealThought
        )
        if (activeRealThought.isNotBlank()) {
            heldRealThought = activeRealThought
        }
        AnimatedVisibility(
            visible = showMatrixThoughtRow,
            enter = fadeIn(tween(150)) + expandVertically(tween(150)),
            exit = fadeOut(tween(180)) + shrinkVertically(tween(180))
        ) {
            MatrixNeonGlintThoughtRow(
                realThoughtText = activeRealThought,
                startedAtMs = if (message.createdAt > 0L) message.createdAt else liveStartedAtMs,
                liveStatusFlow = liveStatusFlow,
                startedAtMsFlow = turnStartedAtFlow,
                modifier = Modifier.padding(top = 2.dp)
            )
        }

        // In-chat APK Artifact Card (Download -> Downloading % -> Install -> Open App / Update)
        val ciRef = remember(message.content) {
            ApkArtifactStateMachine.extractCiRunRef(message.content)
        }
        if (!isStreaming && ciRef != null && allowApkCard) {
            val artifactId = "${ciRef.repoSlug}:${ciRef.runId}"
            val meta = apkArtifacts[artifactId] ?: ApkArtifactMeta(
                id = artifactId,
                messageId = message.id,
                repoSlug = ciRef.repoSlug,
                runId = ciRef.runId,
                runNumber = ciRef.runNumber,
                buildType = ciRef.buildType,
                fileName = GitHubCiAutomation.buildApkFileName(ciRef.repoSlug, ciRef.buildType, ciRef.runNumber),
                htmlUrl = ciRef.htmlUrl,
                isRelease = ciRef.buildType == "release"
            )
            val dlPct = apkDownloadProgress[artifactId]
            val dlErr = apkDownloadErrors[artifactId].orEmpty()
            ApkArtifactCard(
                meta = meta,
                isDownloading = dlPct != null,
                downloadPercent = dlPct ?: 0,
                errorMessage = dlErr,
                onDownload = { onDownloadApkArtifact(meta) },
                onInstall = onInstallApkArtifact,
                onOpenApp = onOpenInstalledApp,
                onOpenCiUrl = onOpenCiUrl
            )
        }

        // Additional deduplicated In-Chat Canvas Artifact CardViews from real persisted deliverables
        if (!isStreaming && canvasArtifacts.isNotEmpty()) {
            val extraCanvasArtifacts = if (primaryDeliverableCardState is DeliverableCardState.Ready) {
                canvasArtifacts.drop(1)
            } else {
                canvasArtifacts
            }
            if (extraCanvasArtifacts.isNotEmpty()) {
                Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    extraCanvasArtifacts.forEach { artifact ->
                        CanvasArtifactCardView(
                            artifact = artifact,
                            onOpen = { onOpenCanvasArtifact(artifact) }
                        )
                    }
                }
            }
        }

        // Real generated image cards rendered directly inside the assistant chat bubble (deduplicated above)
        if (generatedImages.isNotEmpty()) {
            val ctx = LocalContext.current
            Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                generatedImages.forEach { imgAtt ->
                    GeneratedImageBubbleCard(
                        attachment = imgAtt,
                        onOpenZoom = { onOpenImage(imgAtt) },
                        onSaveToGallery = { onSaveImage(imgAtt) },
                        onShare = {
                            shareImageFile(ctx, imgAtt) { onNotify(it) }
                        },
                        onRegenerate = onRegenerate,
                        onCopyImage = {
                            val ok = copyImageToClipboard(ctx, imgAtt)
                            onNotify(if (ok) "Image copied" else "Image file not found")
                        },
                        onDeleteImage = { onDeleteImage(imgAtt) },
                        onNotify = onNotify
                    )
                }
            }
        }

        if (!isStreaming && referencedFiles.isNotEmpty()) {
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .horizontalScroll(rememberScrollState()),
                horizontalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                referencedFiles.forEach { path ->
                    val baseName = path.substringAfterLast('/')
                    Surface(
                        shape = RoundedCornerShape(10.dp),
                        color = c.card,
                        border = BorderStroke(1.dp, c.borderStrong),
                        modifier = Modifier
                            .pressScaleAnimation(pressedScale = 0.94f)
                            .clickable { onOpenFile(path) }
                    ) {
                        Row(
                            modifier = Modifier.padding(horizontal = 10.dp, vertical = 6.dp),
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            CodeGramSvgIcon(R.drawable.ic_file_code, null, size = 14.dp, tint = c.accent)
                            Spacer(modifier = Modifier.width(6.dp))
                            Text(
                                text = baseName,
                                color = c.textPrimary,
                                fontSize = 12.sp,
                                fontFamily = FontFamily.Monospace
                            )
                        }
                    }
                }
            }
        }

        // Minimal Gemini-style icon-only action row below completed assistant replies (hidden while streaming or smoothly revealing).
        val showAssistantActionRow = !isStreaming && (
            !isMarkdownRevealing && (
                singleCopyText.isNotBlank() ||
                    (!hasUnparsedInterview && (generatedImages.isNotEmpty() || canvasArtifacts.isNotEmpty()))
                )
            )
        if (showAssistantActionRow) {
            val actionIconTint = if (c.isDark) Color(0xFF8A99B8) else Color(0xFF64748B)
            val emerald = Color(0xFF10B981)
            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(2.dp)
            ) {
                if (singleCopyText.isNotBlank()) {
                    AnimatedContent(
                        targetState = copiedMessage,
                        transitionSpec = { fadeIn(tween(150)) togetherWith fadeOut(tween(120)) },
                        label = "assistantCopyIconMorph"
                    ) { isCopied ->
                        Box(
                            modifier = Modifier
                                .size(40.dp)
                                .pressScaleAnimation(pressedScale = 0.90f)
                                .clip(CircleShape)
                                .clickable {
                                    val cm = assistantCtx.getSystemService(android.content.Context.CLIPBOARD_SERVICE) as android.content.ClipboardManager
                                    cm.setPrimaryClip(android.content.ClipData.newPlainText("CodeGram Message", singleCopyText))
                                    assistantHaptics.performHapticFeedback(HapticFeedbackType.TextHandleMove)
                                    copiedMessage = true
                                    onNotify("Message copied")
                                },
                            contentAlignment = Alignment.Center
                        ) {
                            CodeGramSvgIcon(
                                resId = if (isCopied) R.drawable.ic_check else R.drawable.ic_copy,
                                contentDescription = if (isCopied) "Copied" else "Copy message",
                                size = 17.dp,
                                tint = if (isCopied) emerald else actionIconTint
                            )
                        }
                    }
                }
                Box(
                    modifier = Modifier
                        .size(40.dp)
                        .pressScaleAnimation(pressedScale = 0.90f)
                        .clip(CircleShape)
                        .clickable {
                            assistantHaptics.performHapticFeedback(HapticFeedbackType.TextHandleMove)
                            onLongPress()
                        },
                    contentAlignment = Alignment.Center
                ) {
                    CodeGramSvgIcon(
                        resId = R.drawable.ic_more_horiz,
                        contentDescription = "Message actions",
                        size = 18.dp,
                        tint = actionIconTint
                    )
                }
            }
        }
        val showCiButton = allowCiChip && ciRef != null && ciRef.htmlUrl.isNotBlank()
        if (!isStreaming && (showCiButton || showUndo)) {
            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                if (showCiButton && ciRef != null) {
                    Surface(
                        shape = RoundedCornerShape(999.dp),
                        color = c.chip,
                        border = BorderStroke(1.dp, c.border),
                        modifier = Modifier
                            .pressScaleAnimation(pressedScale = 0.94f)
                            .clip(RoundedCornerShape(999.dp))
                            .clickable { onOpenCiUrl(ciRef.htmlUrl) }
                    ) {
                        Row(
                            modifier = Modifier.padding(horizontal = 10.dp, vertical = 6.dp),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(5.dp)
                        ) {
                            CodeGramSvgIcon(R.drawable.ic_external_link, "CI Run", size = 13.5.dp, tint = c.accent)
                            Text("CI Run", color = c.accent, fontSize = 12.sp, fontWeight = FontWeight.Medium)
                        }
                    }
                }
                if (showUndo) {
                    Surface(
                        shape = RoundedCornerShape(999.dp),
                        color = c.card,
                        border = BorderStroke(1.dp, c.borderStrong),
                        modifier = Modifier
                            .pressScaleAnimation(pressedScale = 0.94f)
                            .clip(RoundedCornerShape(999.dp))
                            .clickable(onClick = onUndo)
                    ) {
                        Row(
                            modifier = Modifier.padding(horizontal = 11.dp, vertical = 6.dp),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(5.dp)
                        ) {
                            CodeGramSvgIcon(R.drawable.ic_undo, "Undo", size = 13.5.dp, tint = c.textPrimary)
                            Text(
                                text = ChatDisplayGuards.undoLabel(message.changedFileCount),
                                color = c.textPrimary,
                                fontSize = 12.sp,
                                fontWeight = FontWeight.Medium
                            )
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun LiveActivityCard(
    steps: List<ToolStep>,
    expanded: Boolean,
    onToggle: () -> Unit
) {
    val c = CodeGramThemeTokens.colors
    Surface(
        shape = RoundedCornerShape(14.dp),
        color = c.cardAlt,
        border = BorderStroke(1.dp, c.borderStrong.copy(alpha = 0.7f)),
        modifier = Modifier
            .fillMaxWidth()
            .clickable(onClick = onToggle)
    ) {
        Column(
            modifier = Modifier.padding(horizontal = 14.dp, vertical = 12.dp),
            verticalArrangement = Arrangement.spacedBy(10.dp)
        ) {
            val shown = if (expanded) steps else listOf(steps.last())
            shown.forEach { step ->
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    when (step.status) {
                        StepStatus.RUNNING -> CircularProgressIndicator(
                            modifier = Modifier.size(14.dp),
                            color = c.accent,
                            strokeWidth = 2.dp
                        )
                        StepStatus.ERROR -> CodeGramSvgIcon(R.drawable.ic_error_circle, "Error", size = 15.dp, tint = Color.Unspecified)
                        StepStatus.STOPPED -> CodeGramSvgIcon(R.drawable.ic_stop_square, "Stopped", size = 13.dp, tint = c.textMuted)
                        StepStatus.DONE -> CodeGramSvgIcon(R.drawable.ic_check, "Done", size = 15.dp, tint = c.success)
                    }
                    Spacer(modifier = Modifier.width(10.dp))
                    Text(
                        text = step.label,
                        color = c.textPrimary,
                        fontSize = 13.5.sp,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                        modifier = Modifier.weight(1f)
                    )
                    Spacer(modifier = Modifier.width(8.dp))
                    when {
                        step.added > 0 || step.removed > 0 -> {
                            Surface(shape = RoundedCornerShape(6.dp), color = c.diffAddedBg) {
                                Text(
                                    text = "+${step.added} -${step.removed}",
                                    color = c.diffAddedText,
                                    fontSize = 11.5.sp,
                                    fontFamily = FontFamily.Monospace,
                                    modifier = Modifier.padding(horizontal = 6.dp, vertical = 2.dp)
                                )
                            }
                        }
                        step.exitCode != null -> {
                            Text(
                                text = "exit ${step.exitCode}",
                                color = if (step.exitCode == 0) c.success else c.danger,
                                fontSize = 12.sp,
                                fontFamily = FontFamily.Monospace
                            )
                        }
                        step.durationMs > 0L -> {
                            Text(
                                text = formatDurationSec(step.durationMs),
                                color = c.textMuted,
                                fontSize = 12.sp,
                                fontFamily = FontFamily.Monospace
                            )
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun InlineDiffCard(
    diff: FileDiff,
    onOpenFile: () -> Unit
) {
    val c = CodeGramThemeTokens.colors
    var expanded by remember { mutableStateOf(true) }
    val diffLines = remember(diff.hunk) { MarkdownParser.parseDiffLines(diff.hunk).take(30) }

    Surface(
        shape = RoundedCornerShape(12.dp),
        color = c.diffBg,
        border = BorderStroke(1.dp, c.borderStrong.copy(alpha = 0.7f)),
        modifier = Modifier.fillMaxWidth()
    ) {
        Column {
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .background(c.cardAlt)
                    .clickable { expanded = !expanded }
                    .padding(horizontal = 12.dp, vertical = 9.dp),
                verticalAlignment = Alignment.CenterVertically
            ) {
                CodeGramSvgIcon(R.drawable.ic_file_code, null, size = 16.dp, tint = c.accent)
                Spacer(modifier = Modifier.width(8.dp))
                Text(
                    text = diff.file,
                    color = c.textPrimary,
                    fontSize = 13.sp,
                    fontFamily = FontFamily.Monospace,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                    modifier = Modifier.weight(1f).clickable(onClick = onOpenFile)
                )
                Text("+${diff.added} ", color = c.diffAddedText, fontSize = 11.5.sp, fontFamily = FontFamily.Monospace)
                Text("-${diff.removed}", color = c.diffRemovedText, fontSize = 11.5.sp, fontFamily = FontFamily.Monospace)
            }
            AnimatedVisibility(visible = expanded) {
                Column {
                    Box(modifier = Modifier.fillMaxWidth().height(1.dp).background(c.border))
                    Column(
                        modifier = Modifier
                            .fillMaxWidth()
                            .horizontalScroll(rememberScrollState())
                            .padding(vertical = 6.dp)
                    ) {
                        diffLines.forEach { dLine ->
                            val bg = when (dLine.kind) {
                                DiffLineKind.ADDED -> c.diffAddedBg
                                DiffLineKind.REMOVED -> c.diffRemovedBg
                                DiffLineKind.CONTEXT -> Color.Transparent
                            }
                            val fg = when (dLine.kind) {
                                DiffLineKind.ADDED -> c.diffAddedText
                                DiffLineKind.REMOVED -> c.diffRemovedText
                                DiffLineKind.CONTEXT -> c.textMuted
                            }
                            Text(
                                text = dLine.text,
                                color = fg,
                                fontSize = 12.sp,
                                fontFamily = FontFamily.Monospace,
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .background(bg)
                                    .padding(horizontal = 12.dp, vertical = 2.dp)
                            )
                        }
                    }
                }
            }
        }
    }
}
