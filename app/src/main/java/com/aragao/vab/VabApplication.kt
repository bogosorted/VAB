package com.aragao.vab

import android.annotation.SuppressLint
import android.app.Activity
import android.app.Application
import android.os.Bundle
import android.provider.Settings
import com.aragao.vab.core.ai.ModelDownloadCoordinator
import com.aragao.vab.core.ai.ModelManager
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.launch
import java.io.File
import com.aragao.vab.core.buddy.AppIconManager
import com.aragao.vab.core.buddy.BuddyDna
import com.aragao.vab.core.buddy.BuddyGenerator
import com.aragao.vab.core.markdown.BoardRepository
import com.aragao.vab.data.classroom.ClassroomAutoSyncManager
import com.aragao.vab.data.classroom.ClassroomRepository
import com.aragao.vab.data.queue.QueueDatabase
import com.aragao.vab.data.queue.QueueOrchestrator
import com.aragao.vab.data.settings.SettingsRepository
import com.aragao.vab.overlay.VabNotificationCenter
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow

class VabApplication : Application() {

    private var defaultDeviceDna: BuddyDna = BuddyGenerator.generateDna("vab-default")
    private val _buddyDnaFlow = MutableStateFlow(defaultDeviceDna)
    val buddyDnaFlow: StateFlow<BuddyDna> = _buddyDnaFlow.asStateFlow()

    private val _isAppInForeground = MutableStateFlow(false)
    val isAppInForeground: StateFlow<Boolean> = _isAppInForeground.asStateFlow()
    private var startedActivityCount = 0

    val buddyDna: BuddyDna
        get() = _buddyDnaFlow.value

    lateinit var settingsRepository: SettingsRepository
        private set

    lateinit var boardRepository: BoardRepository
        private set

    lateinit var modelManager: ModelManager
        private set

    internal val classroomRepository by lazy { ClassroomRepository(this) }

    lateinit var queueDatabase: QueueDatabase
        private set

    lateinit var queueOrchestrator: QueueOrchestrator
        private set

    internal lateinit var notificationCenter: VabNotificationCenter
        private set

    internal lateinit var classroomAutoSyncManager: ClassroomAutoSyncManager
        private set

    @SuppressLint("HardwareIds")
    override fun onCreate() {
        super.onCreate()

        registerActivityLifecycleCallbacks(object : ActivityLifecycleCallbacks {
            override fun onActivityCreated(activity: Activity, savedInstanceState: Bundle?) {}
            override fun onActivityStarted(activity: Activity) {
                startedActivityCount++
                _isAppInForeground.value = startedActivityCount > 0
            }
            override fun onActivityResumed(activity: Activity) {}
            override fun onActivityPaused(activity: Activity) {}
            override fun onActivityStopped(activity: Activity) {
                startedActivityCount = (startedActivityCount - 1).coerceAtLeast(0)
                _isAppInForeground.value = startedActivityCount > 0
            }
            override fun onActivitySaveInstanceState(activity: Activity, outState: Bundle) {}
            override fun onActivityDestroyed(activity: Activity) {}
        })

        val androidId = Settings.Secure.getString(contentResolver, Settings.Secure.ANDROID_ID)
            ?: "vab-immutable-fallback"
        defaultDeviceDna = BuddyGenerator.generateDna(androidId)
        _buddyDnaFlow.value = defaultDeviceDna

        settingsRepository = SettingsRepository(this)
        boardRepository = BoardRepository(this, settingsRepository)
        modelManager = ModelManager(this)
        val installed3b = modelManager.recommendedModelFile()
        ModelDownloadCoordinator.syncInstalledState(
            installed = modelManager.isRecommendedModelInstalled(),
            sizeBytes = if (installed3b.isFile) installed3b.length() else ModelManager.DEFAULT_QWEN_EXPECTED_BYTES
        )
        notificationCenter = VabNotificationCenter(this, boardRepository, classroomRepository, settingsRepository)
        notificationCenter.startBackgroundReminderLoop()
        classroomAutoSyncManager = ClassroomAutoSyncManager(
            context = this,
            settingsRepository = settingsRepository,
            classroomRepository = classroomRepository,
            onFeedSynced = { freshFeed ->
                boardRepository.importClassroomFeed(freshFeed)
                notificationCenter.scheduleNextAlarmAsync()
            }
        )
        classroomAutoSyncManager.start()
        queueDatabase = QueueDatabase.getInstance(this)
        queueOrchestrator = QueueOrchestrator(
            queueDao = queueDatabase.queueDao(),
            boardRepository = boardRepository,
            settingsRepository = settingsRepository,
            modelManager = modelManager,
            onTaskProcessed = { title, detail, silent ->
                notificationCenter.notifyTaskProcessed(title, detail, silent)
            },
            onPastScheduleDetected = { ticket ->
                notificationCenter.notifyPastScheduleConfirmation(ticket)
            },
            onBoardChanged = {
                notificationCenter.scheduleNextAlarmAsync()
            }
        )
    }

    private val appScope = CoroutineScope(SupervisorJob() + Dispatchers.IO)

    fun onOfflineModelReady(modelFile: File) {
        appScope.launch {
            if (!modelFile.isFile || modelFile.length() <= 0L) return@launch
            settingsRepository.setCustomSlmModelPath(null)
            modelManager.forceReleaseAllRam()
            val s = settingsRepository.getSnapshot()
            modelManager.refreshDetectedModels(s.customWhisperModelPath, null, s.useNativeAndroidSpeech)
            queueOrchestrator.retryPendingAfterModelInstalled()
        }
    }

    fun updateBuddySeed(customSeed: Long?) {
        val nextDna = if (customSeed != null) {
            BuddyGenerator.generateDnaFromSeed(customSeed)
        } else {
            defaultDeviceDna
        }
        _buddyDnaFlow.value = nextDna
        AppIconManager.syncLauncherAlias(this, nextDna)
    }

    override fun onTrimMemory(level: Int) {
        super.onTrimMemory(level)
        if (this::queueOrchestrator.isInitialized) {
            queueOrchestrator.releaseRamIfQueueIdle()
        }
    }

    override fun onLowMemory() {
        super.onLowMemory()
        if (this::queueOrchestrator.isInitialized) {
            queueOrchestrator.releaseRamIfQueueIdle()
        }
    }
}
