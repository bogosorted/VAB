package com.aragao.vab

import android.Manifest
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.graphics.Color
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.provider.Settings
import androidx.activity.ComponentActivity
import androidx.activity.SystemBarStyle
import androidx.activity.compose.BackHandler
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.activity.result.IntentSenderRequest
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.slideInVertically
import androidx.compose.animation.slideOutVertically
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.saveable.rememberSaveableStateHolder
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.ColorFilter
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.unit.dp
import androidx.core.content.ContextCompat
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewmodel.compose.viewModel
import com.aragao.vab.core.buddy.AppIconManager
import com.aragao.vab.core.buddy.BuddyVisualState
import com.aragao.vab.core.buddy.FacePattern
import com.aragao.vab.data.queue.QueueStatus
import com.aragao.vab.overlay.VabNotificationCenter
import com.aragao.vab.ui.ClassroomViewModel
import com.aragao.vab.ui.VabViewModel
import com.aragao.vab.ui.screens.BoardScreen
import com.aragao.vab.ui.screens.ClassroomScreen
import com.aragao.vab.ui.screens.OnboardingScreen
import com.aragao.vab.ui.screens.QueueScreen
import com.aragao.vab.ui.screens.SettingsScreen
import com.aragao.vab.ui.screens.TaskChoiceDialog
import com.aragao.vab.ui.theme.VabTheme
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import java.time.LocalDate

class MainActivity : ComponentActivity() {
    private val pendingEditScheduleTicketId = MutableStateFlow<String?>(null)

    private fun handleIncomingIntent(intent: Intent?) {
        val ticketId = intent?.getStringExtra(VabNotificationCenter.EXTRA_EDIT_SCHEDULE_TICKET_ID)
            ?.takeIf { it.isNotBlank() }
        if (ticketId != null) {
            pendingEditScheduleTicketId.value = ticketId
            intent.removeExtra(VabNotificationCenter.EXTRA_EDIT_SCHEDULE_TICKET_ID)
        }
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        setIntent(intent)
        handleIncomingIntent(intent)
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)

        handleIncomingIntent(intent)
        enableEdgeToEdge(
            statusBarStyle = SystemBarStyle.light(
                Color.parseColor("#FFF9F7F0"),
                Color.parseColor("#FFCDD0C2")
            ),
            navigationBarStyle = SystemBarStyle.light(
                Color.parseColor("#FFF9F7F0"),
                Color.parseColor("#FFCDD0C2")
            )
        )

        setContent {
            val vm: VabViewModel = viewModel()
            val loadedSettings by vm.loadedSettingsFlow.collectAsState()
            val settings = loadedSettings ?: com.aragao.vab.data.settings.VabSettings()
            val downloadState by vm.modelDownloadStateFlow.collectAsState()

            LaunchedEffect(settings.darkTheme) {
                if (settings.darkTheme) {
                    enableEdgeToEdge(
                        statusBarStyle = SystemBarStyle.dark(Color.parseColor("#FF131419")),
                        navigationBarStyle = SystemBarStyle.dark(Color.parseColor("#FF131419"))
                    )
                } else {
                    enableEdgeToEdge(
                        statusBarStyle = SystemBarStyle.light(
                            Color.parseColor("#FFF9F7F0"),
                            Color.parseColor("#FFCDD0C2")
                        ),
                        navigationBarStyle = SystemBarStyle.light(
                            Color.parseColor("#FFF9F7F0"),
                            Color.parseColor("#FFCDD0C2")
                        )
                    )
                }
            }

            VabTheme(darkTheme = settings.darkTheme) {
                val colors = VabTheme.colors
                val context = LocalContext.current

                val classroomVm: ClassroomViewModel = viewModel()
                ClassroomAuthorizationHost(classroomVm)
                val classroomUi by classroomVm.ui.collectAsStateWithLifecycle()
                val screenState = rememberSaveableStateHolder()
                var showClassroom by rememberSaveable { mutableStateOf(false) }
                var selectedClassroomAssignmentKey by rememberSaveable { mutableStateOf<String?>(null) }
                var showTopDrawer by remember { mutableStateOf(false) }
                var drawerTab by remember { mutableIntStateOf(0) } // 0=Bastidores | 1=Buddy & Ajustes
                val lifecycleOwner = LocalLifecycleOwner.current
                val onboardingPrefs = remember(context) {
                    context.getSharedPreferences("vab_onboarding", Context.MODE_PRIVATE)
                }
                var showStartupOverlayDialog by remember { mutableStateOf(false) }
                var pendingStartupOverlayEnable by remember { mutableStateOf(false) }

                var hasMicPerm by remember {
                    mutableStateOf(
                        ContextCompat.checkSelfPermission(
                            context,
                            Manifest.permission.RECORD_AUDIO
                        ) == PackageManager.PERMISSION_GRANTED
                    )
                }

                val permissionLauncher = rememberLauncherForActivityResult(
                    contract = ActivityResultContracts.RequestMultiplePermissions()
                ) { perms ->
                    hasMicPerm = perms[Manifest.permission.RECORD_AUDIO] == true ||
                        ContextCompat.checkSelfPermission(
                            context,
                            Manifest.permission.RECORD_AUDIO
                        ) == PackageManager.PERMISSION_GRANTED
                    if (!Settings.canDrawOverlays(context) &&
                        loadedSettings?.onboardingCompleted == true &&
                        !onboardingPrefs.getBoolean("asked_overlay_on_start", false)
                    ) {
                        showStartupOverlayDialog = true
                    }
                }

                DisposableEffect(lifecycleOwner) {
                    val observer = LifecycleEventObserver { _, event ->
                        if (event == Lifecycle.Event.ON_RESUME && pendingStartupOverlayEnable) {
                            pendingStartupOverlayEnable = false
                            if (Settings.canDrawOverlays(context)) {
                                vm.setFloatingBubbleEnabled(true)
                            }
                        }
                    }
                    lifecycleOwner.lifecycle.addObserver(observer)
                    onDispose {
                        lifecycleOwner.lifecycle.removeObserver(observer)
                    }
                }

                val startModelDownloadWithNotification: () -> Unit = {
                    if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU &&
                        ContextCompat.checkSelfPermission(
                            context,
                            Manifest.permission.POST_NOTIFICATIONS
                        ) != PackageManager.PERMISSION_GRANTED
                    ) {
                        permissionLauncher.launch(arrayOf(Manifest.permission.POST_NOTIFICATIONS))
                    }
                    vm.startRecommendedModelDownload()
                }

                LaunchedEffect(loadedSettings?.onboardingCompleted) {
                    if (loadedSettings?.onboardingCompleted != true) return@LaunchedEffect
                    val toRequest = mutableListOf<String>()
                    if (!hasMicPerm) {
                        toRequest.add(Manifest.permission.RECORD_AUDIO)
                    }
                    if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU &&
                        ContextCompat.checkSelfPermission(
                            context,
                            Manifest.permission.POST_NOTIFICATIONS
                        ) != PackageManager.PERMISSION_GRANTED
                    ) {
                        toRequest.add(Manifest.permission.POST_NOTIFICATIONS)
                    }
                    if (toRequest.isNotEmpty()) {
                        permissionLauncher.launch(toRequest.toTypedArray())
                    } else if (!Settings.canDrawOverlays(context) && !onboardingPrefs.getBoolean("asked_overlay_on_start", false)) {
                        showStartupOverlayDialog = true
                    }
                }

                val buddyDna by vm.buddyDnaFlow.collectAsState()
                val board by vm.boardFlow.collectAsState()
                val rawMd by vm.rawMarkdownFlow.collectAsState()
                val queueItems by vm.queueItemsFlow.collectAsState()
                val activeQueueCount by vm.activeQueueCountFlow.collectAsState()
                val liveThinking by vm.liveThinkingFlow.collectAsState()
                val modelStatus by vm.modelStatusFlow.collectAsState()
                val isRecordingVoice by vm.isRecordingInApp.collectAsState()
                val isTypingInApp by vm.isTypingInApp.collectAsState()
                val voiceAmplitude by vm.inAppAmplitude.collectAsState()
                val liveSpeechPreview by vm.liveSpeechPreviewFlow.collectAsState()
                val pendingVoiceDraft by vm.pendingVoiceDraftFlow.collectAsState()
                val celebrationTs by vm.celebrationTimestampFlow.collectAsState()
                val importingModel by vm.importingModel.collectAsState()
                val cloudTestMessage by vm.cloudTestMessage.collectAsState()
                val latestInvalidNotice by vm.latestInvalidNoticeFlow.collectAsState()
                val latestMemoryNotice by vm.latestMemoryNoticeFlow.collectAsState()
                val latestPastScheduleTicket by vm.latestPastScheduleTicketFlow.collectAsState()
                val requestedEditScheduleTicketId by pendingEditScheduleTicketId.collectAsState()
                val rawEditorLocked by vm.isRawEditorLockedFlow.collectAsState()
                val pendingTaskChoice = queueItems.filter { it.status == QueueStatus.WAITING_TASK_CHOICE }.minByOrNull { it.id }

                LaunchedEffect(requestedEditScheduleTicketId) {
                    if (requestedEditScheduleTicketId != null) {
                        showClassroom = false
                        showTopDrawer = false
                    }
                }

                val exitAppCompletely: () -> Unit = {
                    showTopDrawer = false
                    vm.exitAppCompletely {
                        finishAndRemoveTask()
                        android.os.Process.killProcess(android.os.Process.myPid())
                    }
                }

                LaunchedEffect(buddyDna, settings.darkBrandIcon) {
                    AppIconManager.updateActivityTaskDescription(this@MainActivity, buddyDna, settings.darkBrandIcon)
                }

                var isCelebrating by remember { mutableStateOf(false) }
                LaunchedEffect(celebrationTs) {
                    if (celebrationTs > 0L) {
                        isCelebrating = true
                        delay(2200L)
                        isCelebrating = false
                    }
                }

                val buddyVisualState = when {
                    isRecordingVoice -> BuddyVisualState.LISTENING
                    isTypingInApp -> BuddyVisualState.NOTING
                    isCelebrating -> BuddyVisualState.CELEBRATING
                    latestInvalidNotice != null || pendingTaskChoice != null -> BuddyVisualState.QUESTION
                    liveThinking != null || activeQueueCount > 0 -> BuddyVisualState.THINKING
                    board.hasUrgentDueOrOverdueP1(LocalDate.now().toString()) -> BuddyVisualState.IDLE_STRESSED_P1
                    else -> BuddyVisualState.IDLE_CHILL
                }

                val facePattern = remember(settings.facePatternName) {
                    FacePattern.fromName(settings.facePatternName)
                }

                BackHandler(enabled = showTopDrawer) {
                    showTopDrawer = false
                }

                Box(
                    modifier = Modifier
                        .fillMaxSize()
                        .background(colors.canvasBg)
                        .statusBarsPadding()
                        .navigationBarsPadding()
                ) {
                    if (loadedSettings == null) {
                        // Aguarda leitura inicial do DataStore sem piscar telas
                    } else if (!loadedSettings!!.onboardingCompleted) {
                        OnboardingScreen(
                            facePattern = facePattern,
                            downloadState = downloadState,
                            isModelInstalled = modelStatus.slmModelFile?.name?.let {
                                it.contains("qwen3", ignoreCase = true) || it.equals("qwen-default.gguf", ignoreCase = true)
                            } == true,
                            initialSections = settings.sections,
                            isFloatingBubbleEnabled = settings.floatingBubbleEnabled,
                            onToggleFloatingBubble = vm::setFloatingBubbleEnabled,
                            onStartModelDownload = startModelDownloadWithNotification,
                            onCancelModelDownload = vm::cancelRecommendedModelDownload,
                            onComplete = { chosenSections, builtContext, initialMemories, reminderDays, reminderTimes ->
                                onboardingPrefs.edit().putBoolean("asked_overlay_on_start", true).apply()
                                vm.completeOnboarding(
                                    sections = chosenSections,
                                    personalContext = builtContext,
                                    initialMemories = initialMemories,
                                    preferredReminderDays = reminderDays,
                                    preferredReminderTimes = reminderTimes
                                )
                            }
                        )
                    } else if (showClassroom) {
                        screenState.SaveableStateProvider("classroom") {
                            ClassroomScreen(
                                vm = classroomVm,
                                initialAssignmentKey = selectedClassroomAssignmentKey,
                                onBack = {
                                    selectedClassroomAssignmentKey = null
                                    showClassroom = false
                                }
                            )
                        }
                    } else {
                        screenState.SaveableStateProvider("board") {
                            BoardScreen(
                                buddyVisualState = buddyVisualState,
                                facePattern = facePattern,
                                audioAmplitude = voiceAmplitude,
                                isRecordingVoice = isRecordingVoice,
                                liveSpeechPreview = liveSpeechPreview,
                                pendingVoiceDraft = pendingVoiceDraft,
                                onConfirmVoiceDraftNow = vm::confirmPendingVoiceDraftNow,
                                onCancelVoiceDraft = vm::cancelPendingVoiceDraft,
                                onEditVoiceDraft = vm::takePendingVoiceDraftForEdit,
                                isTypingInApp = isTypingInApp,
                                activeQueueCount = activeQueueCount,
                                liveThinking = liveThinking,
                                activeStageLabel = modelStatus.inferenceStage.takeIf { it != com.aragao.vab.core.ai.AiInferenceStage.IDLE }?.shortLabel,
                                board = board,
                                rawMarkdown = rawMd,
                                queueItems = queueItems,
                                latestInvalidNotice = latestInvalidNotice,
                                latestMemoryNotice = latestMemoryNotice,
                                latestPastScheduleTicket = latestPastScheduleTicket,
                                requestedEditScheduleTicketId = requestedEditScheduleTicketId,
                                onConsumeRequestedEditSchedule = { pendingEditScheduleTicketId.value = null },
                                hasMicPermission = hasMicPerm,
                                onRequestMicPermission = {
                                    permissionLauncher.launch(arrayOf(Manifest.permission.RECORD_AUDIO))
                                },
                                onDismissInvalidNotice = vm::dismissInvalidNotice,
                                onDismissMemoryNotice = vm::dismissMemoryNotice,
                                onDismissPastScheduleNotice = vm::dismissPastScheduleNotice,
                                onOpenTopDrawer = { openQueueFirst ->
                                    drawerTab = if (openQueueFirst) 0 else 1
                                    if (drawerTab == 1) vm.refreshModels()
                                    showTopDrawer = true
                                },
                                classroomFeed = classroomUi.storage.feed,
                                classroomWorkMap = classroomUi.storage.feed?.account?.id
                                    ?.let { classroomUi.storage.accounts[it] }
                                    .orEmpty(),
                                isClassroomSyncing = classroomUi.syncing,
                                onOpenClassroom = {
                                    selectedClassroomAssignmentKey = null
                                    showClassroom = true
                                },
                                onOpenClassroomAssignment = { assignmentKey ->
                                    selectedClassroomAssignmentKey = assignmentKey
                                    showClassroom = true
                                },
                                onRefreshClassroom = {
                                    classroomVm.authorize(chooseAccount = false)
                                },
                                onAddClassroomTodo = classroomVm::addTodo,
                                onToggleClassroomTodo = classroomVm::toggleTodo,
                                onRemoveClassroomTodo = classroomVm::removeTodo,
                                onSetClassroomPriority = classroomVm::setPriority,
                                onToggleClassroomDone = classroomVm::toggleAssignmentDone,
                                onToggleTicket = vm::toggleTicket,
                                onDeleteTicket = vm::deleteTicket,
                                onClearCompletedInSection = vm::clearCompletedInSection,
                                onUpdateTicketInline = vm::updateTicketInline,
                                onUpdateTicketSchedule = vm::updateTicketSchedule,
                                onAddTicketSubTodo = vm::addTicketSubTodo,
                                onToggleTicketSubTodo = vm::toggleTicketSubTodo,
                                onRemoveTicketSubTodo = vm::removeTicketSubTodo,
                                onCreateManualNote = vm::createManualNote,
                                onAddSectionTab = vm::addSectionTab,
                                onRemoveSectionTab = vm::removeSectionTab,
                                onSetRawEditorLocked = vm::setRawEditorLocked,
                                onSaveRawMarkdown = vm::saveRawMarkdownAndUnlock,
                                onTypingChanged = vm::setTypingInApp,
                                onEnqueueQuickText = vm::enqueueQuickText,
                                onStartVoiceRecord = { vm.startInAppVoiceRecording(holdToTalk = true) },
                                onSetVoiceHoldMode = vm::setInAppVoiceHoldMode,
                                onFinishVoiceRecord = vm::finishInAppVoiceRecording,
                                onCancelVoiceRecord = vm::cancelInAppVoiceRecording,
                                downloadState = downloadState,
                                hasLocalModel = modelStatus.slmModelFile != null,
                                hasCloudApiKey = settings.cloudApiKey.isNotBlank(),
                                onStartModelDownload = startModelDownloadWithNotification,
                                onCancelModelDownload = vm::cancelRecommendedModelDownload
                            )
                        }
                    }

                    // Visão 2: Gaveta Superior (Bastidores + Buddy & Ajustes) — animação rápida
                    AnimatedVisibility(
                        visible = showTopDrawer,
                        enter = fadeIn(animationSpec = tween(100)),
                        exit = fadeOut(animationSpec = tween(90))
                    ) {
                        Box(
                            modifier = Modifier
                                .fillMaxSize()
                                .background(androidx.compose.ui.graphics.Color(0xFF0A0B0E).copy(alpha = 0.65f))
                                .clickable(
                                    interactionSource = remember { MutableInteractionSource() },
                                    indication = null
                                ) { showTopDrawer = false }
                        )
                    }

                    AnimatedVisibility(
                        visible = showTopDrawer,
                        enter = slideInVertically(animationSpec = tween(120), initialOffsetY = { -it }),
                        exit = slideOutVertically(animationSpec = tween(100), targetOffsetY = { -it })
                    ) {
                        Surface(
                            color = colors.canvasBg,
                            shape = RoundedCornerShape(bottomStart = 14.dp, bottomEnd = 14.dp),
                            border = BorderStroke(1.2.dp, colors.clayOrange),
                            modifier = Modifier
                                .fillMaxWidth()
                                .fillMaxHeight(0.86f)
                                .clickable(
                                    interactionSource = remember { MutableInteractionSource() },
                                    indication = null
                                ) {}
                        ) {
                            Column(modifier = Modifier.fillMaxSize()) {
                                Surface(color = colors.cardSurface) {
                                    Column {
                                        Row(
                                            modifier = Modifier
                                                .fillMaxWidth()
                                                .padding(horizontal = 14.dp, vertical = 10.dp),
                                            verticalAlignment = Alignment.CenterVertically,
                                            horizontalArrangement = Arrangement.SpaceBetween
                                        ) {
                                            Column {
                                                Text(
                                                    text = "GAVETA SUPERIOR",
                                                    style = MaterialTheme.typography.labelSmall,
                                                    color = colors.clayOrange
                                                )
                                                Text(
                                                    text = "Bastidores e Ajustes",
                                                    style = MaterialTheme.typography.titleMedium,
                                                    color = colors.inkPrimary
                                                )
                                            }
                                            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                                                Surface(
                                                    color = colors.alertCrimsonSoft,
                                                    shape = RoundedCornerShape(6.dp),
                                                    border = BorderStroke(1.dp, colors.alertCrimson),
                                                    modifier = Modifier.clickable { exitAppCompletely() }
                                                ) {
                                                    Text(
                                                        text = "Sair",
                                                        style = MaterialTheme.typography.labelMedium,
                                                        color = colors.alertCrimson,
                                                        modifier = Modifier.padding(horizontal = 12.dp, vertical = 6.dp)
                                                    )
                                                }
                                                Surface(
                                                    color = colors.mutedSurface,
                                                    shape = RoundedCornerShape(6.dp),
                                                    border = BorderStroke(1.dp, colors.ruleBorder),
                                                    modifier = Modifier.clickable { showTopDrawer = false }
                                                ) {
                                                    Text(
                                                        text = "Fechar",
                                                        style = MaterialTheme.typography.labelMedium,
                                                        color = colors.inkPrimary,
                                                        modifier = Modifier.padding(horizontal = 12.dp, vertical = 6.dp)
                                                    )
                                                }
                                            }
                                        }

                                        Row(
                                            modifier = Modifier
                                                .fillMaxWidth()
                                                .padding(start = 14.dp, end = 14.dp, bottom = 10.dp),
                                            horizontalArrangement = Arrangement.spacedBy(8.dp)
                                        ) {
                                            val queueActive = drawerTab == 0
                                            Surface(
                                                color = if (queueActive) colors.deepCyan else colors.mutedSurface,
                                                shape = RoundedCornerShape(6.dp),
                                                border = BorderStroke(1.dp, if (queueActive) colors.clayOrange else colors.ruleBorder),
                                                modifier = Modifier
                                                    .weight(1f)
                                                    .clickable { drawerTab = 0 }
                                            ) {
                                                Row(
                                                    modifier = Modifier.padding(vertical = 8.dp),
                                                    horizontalArrangement = Arrangement.Center,
                                                    verticalAlignment = Alignment.CenterVertically
                                                ) {
                                                    Image(
                                                        painter = painterResource(id = R.drawable.ic_queue_pipeline),
                                                        contentDescription = null,
                                                        colorFilter = if (queueActive) {
                                                            ColorFilter.tint(androidx.compose.ui.graphics.Color.White)
                                                        } else {
                                                            colors.iconTint?.let { ColorFilter.tint(it) }
                                                        },
                                                        modifier = Modifier.size(15.dp)
                                                    )
                                                    Spacer(modifier = Modifier.width(6.dp))
                                                    Text(
                                                        text = if (activeQueueCount > 0) "Bastidores ($activeQueueCount)" else "Bastidores",
                                                        style = MaterialTheme.typography.labelMedium,
                                                        color = if (queueActive) androidx.compose.ui.graphics.Color.White else colors.inkPrimary
                                                    )
                                                }
                                            }

                                            val settingsActive = drawerTab == 1
                                            Surface(
                                                color = if (settingsActive) colors.deepCyan else colors.mutedSurface,
                                                shape = RoundedCornerShape(6.dp),
                                                border = BorderStroke(1.dp, if (settingsActive) colors.clayOrange else colors.ruleBorder),
                                                modifier = Modifier
                                                    .weight(1f)
                                                    .clickable {
                                                        vm.refreshModels()
                                                        drawerTab = 1
                                                    }
                                            ) {
                                                Row(
                                                    modifier = Modifier.padding(vertical = 8.dp),
                                                    horizontalArrangement = Arrangement.Center,
                                                    verticalAlignment = Alignment.CenterVertically
                                                ) {
                                                    Image(
                                                        painter = painterResource(id = R.drawable.ic_settings_drawer),
                                                        contentDescription = null,
                                                        colorFilter = if (settingsActive) {
                                                            ColorFilter.tint(androidx.compose.ui.graphics.Color.White)
                                                        } else {
                                                            colors.iconTint?.let { ColorFilter.tint(it) }
                                                        },
                                                        modifier = Modifier.size(15.dp)
                                                    )
                                                    Spacer(modifier = Modifier.width(6.dp))
                                                    Text(
                                                        text = "Buddy & Ajustes",
                                                        style = MaterialTheme.typography.labelMedium,
                                                        color = if (settingsActive) androidx.compose.ui.graphics.Color.White else colors.inkPrimary
                                                    )
                                                }
                                            }
                                        }
                                        HorizontalDivider(thickness = 1.dp, color = colors.ruleBorder)
                                    }
                                }

                                Box(modifier = Modifier.weight(1f)) {
                                    if (drawerTab == 0) {
                                        QueueScreen(
                                            items = queueItems,
                                            modelStatus = modelStatus,
                                            liveThinking = liveThinking,
                                            onUndo = vm::undoQueueItem,
                                            onReprocess = vm::reprocessQueueItem,
                                            onCancel = vm::cancelQueueItem,
                                            onRemove = vm::removeQueueItem,
                                            onClearHistory = vm::clearHistory
                                        )
                                    } else {
                                        SettingsScreen(
                                            buddyDna = buddyDna,
                                            settings = settings,
                                            modelStatus = modelStatus,
                                            importingModel = importingModel,
                                            hasMicPermission = hasMicPerm,
                                            onRequestMicPermission = {
                                                permissionLauncher.launch(arrayOf(Manifest.permission.RECORD_AUDIO))
                                            },
                                            onSelectFacePattern = vm::setFacePatternName,
                                            onSetDarkTheme = vm::setDarkTheme,
                                            onSetDarkBrandIcon = vm::setDarkBrandIcon,
                                            onPinBuddyIcon = {
                                                AppIconManager.pinExactBuddyShortcut(context, buddyDna, settings.darkBrandIcon)
                                            },
                                            onToggleFloatingBubble = vm::setFloatingBubbleEnabled,
                                            onSetSilentTaskCreatedNotification = vm::setSilentTaskCreatedNotification,
                                            onSetClassroomAutoSyncMinutes = vm::setClassroomAutoSyncMinutes,
                                            onExitAppCompletely = exitAppCompletely,
                                            onToggleNativeSpeech = vm::setUseNativeAndroidSpeech,
                                            onRemoveBuddyMemory = vm::removeBuddyMemory,
                                            onClearBuddyMemories = vm::clearBuddyMemories,
                                            onUpdateSections = vm::updateSections,
                                            onUpdatePersonalContext = vm::updatePersonalContext,
                                            onBindExternalFolder = vm::bindExternalSafFolder,
                                            onUnlinkExternalFolder = vm::unlinkExternalSafFolder,
                                            onImportCustomGguf = vm::importCustomGgufModel,
                                            onResetDefaultGguf = vm::resetToDefaultSlmModel,
                                            onImportCustomWhisper = vm::importCustomWhisperModel,
                                            onResetDefaultWhisper = vm::resetToDefaultWhisperModel,
                                            cloudTestMessage = cloudTestMessage,
                                            onUpdateCloudAiConfig = vm::updateCloudAiConfig,
                                            onTestCloudAiConnection = vm::testCloudAiConnection,
                                            downloadState = downloadState,
                                            onStartModelDownload = startModelDownloadWithNotification,
                                            onCancelModelDownload = vm::cancelRecommendedModelDownload,
                                            onReopenOnboarding = {
                                                showTopDrawer = false
                                                vm.reopenOnboarding()
                                            }
                                        )
                                    }
                                }
                            }
                        }
                    }

                    if (pendingTaskChoice != null && loadedSettings?.onboardingCompleted == true &&
                        !showStartupOverlayDialog && !rawEditorLocked &&
                        !isRecordingVoice && !isTypingInApp
                    ) {
                        TaskChoiceDialog(
                            item = pendingTaskChoice,
                            onChoose = { targetId ->
                                vm.chooseTask(pendingTaskChoice.id, pendingTaskChoice.rawDecisionJson, targetId)
                            },
                            onCancel = { vm.cancelQueueItem(pendingTaskChoice.id) }
                        )
                    }
                    if (showStartupOverlayDialog) {
                        AlertDialog(
                            onDismissRequest = {
                                onboardingPrefs.edit().putBoolean("asked_overlay_on_start", true).apply()
                                showStartupOverlayDialog = false
                            },
                            containerColor = colors.cardSurface,
                            titleContentColor = colors.inkPrimary,
                            textContentColor = colors.inkMuted,
                            title = { Text("Permitir Buddy por cima dos apps?") },
                            text = {
                                Text("Ative a permissão de sobrepor outros apps para ditar notas e controlar suas tarefas com a bolha flutuante em qualquer tela.")
                            },
                            confirmButton = {
                                Button(
                                    onClick = {
                                        onboardingPrefs.edit().putBoolean("asked_overlay_on_start", true).apply()
                                        pendingStartupOverlayEnable = true
                                        showStartupOverlayDialog = false
                                        context.startActivity(
                                            Intent(
                                                Settings.ACTION_MANAGE_OVERLAY_PERMISSION,
                                                Uri.parse("package:${context.packageName}")
                                            )
                                        )
                                    }
                                ) {
                                    Text("Liberar")
                                }
                            },
                            dismissButton = {
                                TextButton(
                                    onClick = {
                                        onboardingPrefs.edit().putBoolean("asked_overlay_on_start", true).apply()
                                        showStartupOverlayDialog = false
                                    }
                                ) {
                                    Text("Agora não", color = colors.inkMuted)
                                }
                            }
                        )
                    }
                }
            }
        }
    }

    override fun onStop() {
        super.onStop()
        (application as? VabApplication)?.queueOrchestrator?.releaseRamIfQueueIdle()
    }

    override fun onDestroy() {
        (application as? VabApplication)?.queueOrchestrator?.releaseRamIfQueueIdle()
        super.onDestroy()
    }
}

@Composable
private fun ClassroomAuthorizationHost(vm: ClassroomViewModel) {
    val state by vm.ui.collectAsStateWithLifecycle()
    val launcher = rememberLauncherForActivityResult(ActivityResultContracts.StartIntentSenderForResult()) {
        vm.authorizationResult(it.data)
    }
    val accountPickerLauncher = rememberLauncherForActivityResult(ActivityResultContracts.StartActivityForResult()) {
        vm.accountPickedResult(it.data)
    }
    val chooseAccountIntent = state.chooseAccountIntent
    LaunchedEffect(chooseAccountIntent) {
        if (chooseAccountIntent != null) {
            vm.consumeAccountPicker()
            try {
                accountPickerLauncher.launch(chooseAccountIntent)
            } catch (error: Exception) {
                vm.authorizationFailed(error)
            }
        }
    }
    val resolution = state.resolution
    LaunchedEffect(resolution) {
        if (resolution != null) {
            vm.consumeResolution()
            try {
                launcher.launch(IntentSenderRequest.Builder(resolution).build())
            } catch (error: IllegalStateException) {
                vm.authorizationFailed(error)
            }
        }
    }
}
