package com.aragao.vab.overlay

import android.Manifest
import android.animation.ValueAnimator
import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.content.pm.ServiceInfo
import android.content.res.Configuration
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.PixelFormat
import android.graphics.Typeface
import android.graphics.drawable.GradientDrawable
import android.os.Build
import android.os.IBinder
import android.os.VibrationEffect
import android.os.Vibrator
import android.os.VibratorManager
import android.provider.Settings
import android.text.Editable
import android.text.InputType
import android.text.TextUtils
import android.text.TextWatcher
import android.util.TypedValue
import android.view.Gravity
import android.view.MotionEvent
import android.view.View
import android.view.WindowManager
import android.view.animation.DecelerateInterpolator
import android.view.inputmethod.EditorInfo
import android.widget.EditText
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.TextView
import android.widget.Toast
import androidx.core.app.NotificationCompat
import androidx.core.content.ContextCompat
import androidx.core.content.res.ResourcesCompat
import androidx.lifecycle.LifecycleService
import androidx.lifecycle.lifecycleScope
import com.aragao.vab.MainActivity
import com.aragao.vab.R
import com.aragao.vab.VabApplication
import com.aragao.vab.core.buddy.BuddyVisualState
import com.aragao.vab.core.buddy.FacePattern
import com.aragao.vab.core.buddy.MonoBuddyEngine
import com.aragao.vab.core.buddy.MonoShapeMode
import com.aragao.vab.core.markdown.ReminderScheduleEvaluator
import com.aragao.vab.data.queue.QueueItemEntity
import com.aragao.vab.data.queue.QueueStatus
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.firstOrNull
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import java.time.LocalDate
import java.time.LocalDateTime
import java.time.LocalTime
import java.time.ZoneId
import kotlin.math.abs
import kotlin.math.cos
import kotlin.math.exp
import kotlin.math.sin

class FloatingBubbleService : LifecycleService() {

    companion object {
        private const val CHANNEL_ID = "vab_buddy_silent_bg"
        private const val ALERT_CHANNEL_ID = "vab_buddy_alerts"
        private const val NOTIFICATION_ID = 1001
        private const val INVALID_NOTIFICATION_ID = 1002
        private const val ORGANIZED_NOTIFICATION_ID = 1003
        private const val REMINDER_NOTIFICATION_ID = 1004
        private const val STEALTH_ALPHA = 0.62f

        private val COOL_TITLES = listOf(
            "Tudo organizado no fichário.",
            "Anotado e salvo na aba certa.",
            "Prontinho! Seu VAB já guardou no .md."
        )

        fun start(context: Context) {
            if (!Settings.canDrawOverlays(context)) return
            val intent = Intent(context, FloatingBubbleService::class.java)
            ContextCompat.startForegroundService(context, intent)
        }

        fun stop(context: Context) {
            context.stopService(Intent(context, FloatingBubbleService::class.java))
        }
    }

    private lateinit var windowManager: WindowManager
    private lateinit var recorder: WavAudioRecorder
    private lateinit var nativeSpeech: AndroidNativeSpeechRecognizer

    private var bubbleView: BuddyBubbleOverlayView? = null
    private var bubbleParams: WindowManager.LayoutParams? = null
    private var actionPillView: View? = null
    private var actionPillParams: WindowManager.LayoutParams? = null
    private var quickInputCardView: View? = null
    private var listOverlayCardView: View? = null
    private var listOverlayContainer: LinearLayout? = null
    private var cancelZoneView: TextView? = null
    private var cancelZoneParams: WindowManager.LayoutParams? = null
    private var cancelZoneCenterX: Int = 0
    private var cancelZoneCenterY: Int = 0

    private var dockedOnRight: Boolean = false
    private var isActionMenuOpen: Boolean = false
    private var lastMenuOutsideDismissMs: Long = 0L
    private var isStartingVoice: Boolean = false
    private var isHoldToTalkRecording: Boolean = false
    private var pendingStopAfterVoiceStart: Boolean = false
    private var isTypingOverlayOpen: Boolean = false
    private var isListOverlayOpen: Boolean = false
    private var isHoveringCancelZone: Boolean = false
    private var activeQueueItemsSnapshot: List<QueueItemEntity> = emptyList()
    private var activeJobCount: Int = 0
    private var liveThinkingSnapshot: Pair<Long, String>? = null
    private var recordingStartMs: Long = 0L
    private var edgeAnimator: ValueAnimator? = null

    private var animationLoopJob: Job? = null
    private var celebrationUntilMs: Long = 0L
    private var questionUntilMs: Long = 0L
    private var activeFacePattern: FacePattern = FacePattern.BLINK_CYCLE

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        super.onStartCommand(intent, flags, startId)
        return START_NOT_STICKY
    }

    override fun onCreate() {
        super.onCreate()
        windowManager = getSystemService(Context.WINDOW_SERVICE) as WindowManager
        recorder = WavAudioRecorder(applicationContext)
        nativeSpeech = AndroidNativeSpeechRecognizer(applicationContext)

        startForegroundSafely()

        if (!Settings.canDrawOverlays(this)) {
            stopSelf()
            return
        }

        attachBubbleOverlay()
        observeSettings()
        observeAppForegroundVisibility()
        startBuddyAnimationLoop()
        observeInvalidInputs()
    }

    private fun observeAppForegroundVisibility() {
        val app = application as VabApplication
        lifecycleScope.launch {
            app.isAppInForeground.collect { inForeground ->
                if (inForeground) {
                    dismissActionPill(returnToStealth = false)
                    dismissQuickTextOverlay()
                    dismissFloatingListOverlay()
                    dismissCancelDropZone()
                    bubbleView?.visibility = View.GONE
                } else {
                    bubbleView?.let { v ->
                        v.visibility = View.VISIBLE
                        v.alpha = STEALTH_ALPHA
                    }
                }
            }
        }
    }

    private fun observeSettings() {
        val app = application as VabApplication
        lifecycleScope.launch {
            app.settingsRepository.settingsFlow.collect { s ->
                activeFacePattern = FacePattern.fromName(s.facePatternName)
            }
        }
    }

    private fun startForegroundSafely() {
        val nm = getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager
        nm.createNotificationChannel(
            NotificationChannel(
                CHANNEL_ID,
                "VAB em segundo plano",
                NotificationManager.IMPORTANCE_LOW
            ).apply {
                description = "Mantém o atalho flutuante do VAB ativo sem poluir a tela de bloqueio."
                setSound(null, null)
                enableVibration(false)
                lockscreenVisibility = Notification.VISIBILITY_SECRET
            }
        )
        nm.createNotificationChannel(
            NotificationChannel(
                ALERT_CHANNEL_ID,
                "Avisos do VAB",
                NotificationManager.IMPORTANCE_DEFAULT
            ).apply {
                description = "Notificações e alertas de prazo do fichário."
            }
        )

        val openIntent = PendingIntent.getActivity(
            this,
            0,
            Intent(this, MainActivity::class.java),
            PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT
        )

        val notification: Notification = NotificationCompat.Builder(this, CHANNEL_ID)
            .setContentTitle("VAB por perto")
            .setContentText("Toque para abrir o VAB")
            .setSmallIcon(R.drawable.ic_vab_notification)
            .setColor(MonoBuddyEngine.COLOR_DEEP_CYAN)
            .setVisibility(NotificationCompat.VISIBILITY_SECRET)
            .setSilent(true)
            .setContentIntent(openIntent)
            .setOngoing(true)
            .build()

        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.UPSIDE_DOWN_CAKE) {
            val hasMicPerm = ContextCompat.checkSelfPermission(
                this,
                Manifest.permission.RECORD_AUDIO
            ) == PackageManager.PERMISSION_GRANTED
            val fgType = if (hasMicPerm) {
                ServiceInfo.FOREGROUND_SERVICE_TYPE_SPECIAL_USE or ServiceInfo.FOREGROUND_SERVICE_TYPE_MICROPHONE
            } else {
                ServiceInfo.FOREGROUND_SERVICE_TYPE_SPECIAL_USE
            }
            startForeground(NOTIFICATION_ID, notification, fgType)
        } else {
            startForeground(NOTIFICATION_ID, notification)
        }
    }

    private fun observeInvalidInputs() {
        val app = application as VabApplication
        lifecycleScope.launch {
            app.queueOrchestrator.invalidEvents.collect { notice ->
                questionUntilMs = System.currentTimeMillis() + 3600L
                vibrateShort(65L)
                Toast.makeText(
                    this@FloatingBubbleService,
                    if (notice.needsTaskChoice) notice.reason else "VAB pulou: ${notice.reason}",
                    Toast.LENGTH_LONG
                ).show()

                val nm = getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager
                val openIntent = PendingIntent.getActivity(
                    this@FloatingBubbleService,
                    1,
                    Intent(this@FloatingBubbleService, MainActivity::class.java),
                    PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT
                )
                val alert = NotificationCompat.Builder(this@FloatingBubbleService, CHANNEL_ID)
                    .setContentTitle(if (notice.needsTaskChoice) "Escolha uma tarefa no VAB" else "Nenhuma tarefa encontrada")
                    .setContentText(notice.reason)
                    .setStyle(NotificationCompat.BigTextStyle().bigText("\"${notice.inputText}\"\n${notice.reason}"))
                    .setSmallIcon(R.drawable.ic_vab_notification)
                    .setColor(MonoBuddyEngine.COLOR_DEEP_CYAN)
                    .setContentIntent(openIntent)
                    .setSilent(true)
                    .setAutoCancel(true)
                    .build()
                nm.notify(INVALID_NOTIFICATION_ID, alert)
            }
        }
    }

    private fun currentScreenWidth(): Int = resources.displayMetrics.widthPixels

    private fun currentScreenHeight(): Int = resources.displayMetrics.heightPixels

    private fun statusBarHeightPx(): Int {
        val resId = resources.getIdentifier("status_bar_height", "dimen", "android")
        return if (resId > 0) resources.getDimensionPixelSize(resId) else dpToPx(28)
    }

    private fun navigationBarHeightPx(): Int {
        val resId = resources.getIdentifier("navigation_bar_height", "dimen", "android")
        return if (resId > 0) resources.getDimensionPixelSize(resId) else dpToPx(42)
    }

    private fun safeMinY(): Int = OverlayBoundsCalculator.safeMinY(statusBarHeightPx(), dpToPx(36))

    private fun safeMaxY(sizePx: Int): Int = OverlayBoundsCalculator.safeMaxY(
        screenHeightPx = currentScreenHeight(),
        statusBarHeightPx = statusBarHeightPx(),
        navBarHeightPx = navigationBarHeightPx(),
        viewHeightPx = sizePx,
        topMarginPx = dpToPx(36),
        bottomMarginPx = dpToPx(20)
    )

    private fun targetStealthX(sizePx: Int, onRight: Boolean): Int =
        OverlayBoundsCalculator.targetAssistiveRestX(currentScreenWidth(), sizePx, dpToPx(2), onRight)

    private fun targetExpandedX(sizePx: Int, onRight: Boolean): Int =
        OverlayBoundsCalculator.targetAssistiveRestX(currentScreenWidth(), sizePx, dpToPx(4), onRight)

    override fun onConfigurationChanged(newConfig: Configuration) {
        super.onConfigurationChanged(newConfig)
        val lp = bubbleParams ?: return
        val view = bubbleView ?: return
        val sizePx = lp.width
        edgeAnimator?.cancel()
        lp.y = OverlayBoundsCalculator.clampY(
            y = lp.y,
            screenHeightPx = currentScreenHeight(),
            statusBarHeightPx = statusBarHeightPx(),
            navBarHeightPx = navigationBarHeightPx(),
            viewHeightPx = sizePx,
            topMarginPx = dpToPx(36),
            bottomMarginPx = dpToPx(20)
        )
        val activeNow = isActionMenuOpen || recorder.isRecording.value || nativeSpeech.isListening.value || isTypingOverlayOpen || isListOverlayOpen
        lp.x = if (activeNow) {
            targetExpandedX(sizePx, dockedOnRight)
        } else {
            targetStealthX(sizePx, dockedOnRight)
        }
        runCatching { windowManager.updateViewLayout(view, lp) }
        if (isActionMenuOpen) {
            showActionPill()
        }
        if (recorder.isRecording.value || nativeSpeech.isListening.value) {
            showCancelDropZone()
        }
    }

    private fun attachBubbleOverlay() {
        val app = application as VabApplication
        val sizePx = dpToPx(68)

        val view = BuddyBubbleOverlayView(
            context = this,
            onSingleTap = { handleBuddySingleTap() },
            onLongPressStart = { handleBuddyLongPressStart() },
            onLongPressRelease = { heldMs -> handleBuddyLongPressRelease(heldMs) },
            onDragStart = {
                dismissActionPill(returnToStealth = false)
                edgeAnimator?.cancel()
                bubbleView?.animate()?.alpha(1.0f)?.setDuration(80L)?.start()
                if (recorder.isRecording.value || nativeSpeech.isListening.value) {
                    showCancelDropZone()
                }
            },
            onDragDelta = { dx, dy ->
                val lp = bubbleParams ?: return@BuddyBubbleOverlayView
                lp.x = OverlayBoundsCalculator.clampDragX(lp.x + dx, currentScreenWidth(), sizePx)
                lp.y = OverlayBoundsCalculator.clampY(
                    y = lp.y + dy,
                    screenHeightPx = currentScreenHeight(),
                    statusBarHeightPx = statusBarHeightPx(),
                    navBarHeightPx = navigationBarHeightPx(),
                    viewHeightPx = sizePx,
                    topMarginPx = dpToPx(24),
                    bottomMarginPx = dpToPx(20)
                )
                bubbleView?.onDragVelocity(dx.toFloat(), dy.toFloat())
                runCatching { windowManager.updateViewLayout(bubbleView, lp) }

                if (isStartingVoice || recorder.isRecording.value || nativeSpeech.isListening.value) {
                    val cx = lp.x + sizePx / 2
                    val cy = lp.y + sizePx / 2
                    val dist = kotlin.math.hypot((cx - cancelZoneCenterX).toDouble(), (cy - cancelZoneCenterY).toDouble())
                    val hoveringNow = cancelZoneView != null && dist <= dpToPx(68).toDouble()
                    if (hoveringNow != isHoveringCancelZone) {
                        isHoveringCancelZone = hoveringNow
                        if (hoveringNow) vibrateShort(30L)
                        updateCancelZoneVisual(hoveringNow)
                    }
                }
            },
            onDragEnd = {
                val lp = bubbleParams ?: return@BuddyBubbleOverlayView
                val wasHoldRecording = isHoldToTalkRecording
                if ((isStartingVoice || recorder.isRecording.value || nativeSpeech.isListening.value) && isHoveringCancelZone) {
                    isHoveringCancelZone = false
                    cancelRecording(showToast = true)
                    dockedOnRight = OverlayBoundsCalculator.isDockedOnRight(lp.x, currentScreenWidth(), sizePx)
                    updateBuddyDockPosition(active = false, withSnapDeformation = true)
                    return@BuddyBubbleOverlayView
                }

                isHoveringCancelZone = false
                if (wasHoldRecording) {
                    handleBuddyLongPressRelease(0L)
                }
                dockedOnRight = OverlayBoundsCalculator.isDockedOnRight(lp.x, currentScreenWidth(), sizePx)
                lp.y = OverlayBoundsCalculator.clampY(
                    y = lp.y,
                    screenHeightPx = currentScreenHeight(),
                    statusBarHeightPx = statusBarHeightPx(),
                    navBarHeightPx = navigationBarHeightPx(),
                    viewHeightPx = sizePx,
                    topMarginPx = dpToPx(24),
                    bottomMarginPx = dpToPx(20)
                )
                updateBuddyDockPosition(
                    active = isActionMenuOpen || isStartingVoice || recorder.isRecording.value || nativeSpeech.isListening.value || isTypingOverlayOpen || isListOverlayOpen,
                    withSnapDeformation = true
                )
            }
        )

        val params = WindowManager.LayoutParams(
            sizePx,
            sizePx,
            WindowManager.LayoutParams.TYPE_APPLICATION_OVERLAY,
            WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE or WindowManager.LayoutParams.FLAG_LAYOUT_NO_LIMITS,
            PixelFormat.TRANSLUCENT
        ).apply {
            gravity = Gravity.TOP or Gravity.START
            x = targetStealthX(sizePx, onRight = false)
            y = OverlayBoundsCalculator.initialAssistiveRestingY(
                screenHeightPx = currentScreenHeight(),
                statusBarHeightPx = statusBarHeightPx(),
                navBarHeightPx = navigationBarHeightPx(),
                viewHeightPx = sizePx,
                topMarginPx = dpToPx(24),
                bottomMarginPx = dpToPx(20)
            )
        }

        view.alpha = STEALTH_ALPHA
        view.visibility = if (app.isAppInForeground.value) View.GONE else View.VISIBLE
        bubbleView = view
        bubbleParams = params
        windowManager.addView(view, params)

        lifecycleScope.launch {
            app.queueOrchestrator.lastCelebrationTimestamp.collect { ts ->
                if (ts > 0L) {
                    celebrationUntilMs = System.currentTimeMillis() + 2400L
                    bubbleView?.triggerJiggle()
                }
            }
        }
    }

    private fun updateBuddyDockPosition(active: Boolean, withSnapDeformation: Boolean = false) {
        val lp = bubbleParams ?: return
        val view = bubbleView ?: return
        val sizePx = lp.width
        val startX = lp.x
        val targetX = if (active) {
            targetExpandedX(sizePx, dockedOnRight)
        } else {
            targetStealthX(sizePx, dockedOnRight)
        }
        val travelDist = abs(targetX - startX).toFloat()
        val targetAlpha = if (active) 1.0f else STEALTH_ALPHA

        view.animate().alpha(targetAlpha).setDuration(220L).start()

        edgeAnimator?.cancel()
        edgeAnimator = ValueAnimator.ofFloat(0f, 1f).apply {
            duration = if (withSnapDeformation) 280L else 230L
            interpolator = DecelerateInterpolator(1.5f)
            var prevX = startX
            addUpdateListener { anim ->
                val frac = anim.animatedValue as Float
                val curX = (startX + (targetX - startX) * frac).toInt()
                val stepDx = (curX - prevX).toFloat()
                prevX = curX
                lp.x = curX
                if (withSnapDeformation && travelDist > dpToPx(24)) {
                    val flightStretch = sin(frac * Math.PI).toFloat() * (travelDist / resources.displayMetrics.widthPixels).coerceIn(0.08f, 0.34f)
                    view.setSquashStretch(
                        sx = 1f + flightStretch,
                        sy = 1f - flightStretch * 0.62f,
                        tiltDeg = (stepDx * 0.35f).coerceIn(-12f, 12f)
                    )
                }
                runCatching { windowManager.updateViewLayout(view, lp) }
                if (frac >= 1f && withSnapDeformation) {
                    val impactStrength = (travelDist / resources.displayMetrics.widthPixels).coerceIn(0.14f, 0.32f)
                    view.triggerWallImpactSquash(impactStrength)
                }
            }
            start()
        }
    }

    private fun startBuddyAnimationLoop() {
        val app = application as VabApplication
        animationLoopJob?.cancel()
        animationLoopJob = lifecycleScope.launch {
            var tick = 0
            var activeQueueCount = 0
            var wasActive = false
            var lastMode = MonoShapeMode.OCTAGON
            var faceIdx = 0
            var lastFaceStepMs = System.currentTimeMillis()
            val shuffleHistory = mutableListOf<Int>()

            launch {
                app.queueOrchestrator.activeCountFlow.collect { count ->
                    activeQueueCount = count
                    activeJobCount = count
                    if (isActionMenuOpen && !isStartingVoice && !recorder.isRecording.value && !nativeSpeech.isListening.value) {
                        showActionPill()
                    }
                    if (isListOverlayOpen) {
                        populateFloatingListContents()
                    }
                }
            }

            launch {
                app.queueOrchestrator.allItemsFlow.collect { items ->
                    activeQueueItemsSnapshot = items
                    if (isListOverlayOpen) {
                        populateFloatingListContents()
                    }
                }
            }

            launch {
                app.queueOrchestrator.liveThinking.collect { thinking ->
                    liveThinkingSnapshot = thinking
                    if (isListOverlayOpen) {
                        populateFloatingListContents()
                    }
                }
            }

            while (isActive) {
                val isRec = recorder.isRecording.value || nativeSpeech.isListening.value
                val amp = maxOf(recorder.amplitude.value, nativeSpeech.amplitude.value)
                val now = System.currentTimeMillis()
                val urgentP1 = app.boardRepository.board.value.hasUrgentDueOrOverdueP1(
                    LocalDate.now().toString()
                )

                val isActiveNow = isRec || isStartingVoice || isActionMenuOpen || isTypingOverlayOpen || isListOverlayOpen || activeQueueCount > 0 || now < celebrationUntilMs || now < questionUntilMs
                if (isActiveNow != wasActive) {
                    wasActive = isActiveNow
                    updateBuddyDockPosition(active = isActiveNow)
                    if (!isRec && !isStartingVoice) dismissCancelDropZone()
                }

                val visualState = when {
                    isRec || isStartingVoice -> BuddyVisualState.LISTENING
                    isTypingOverlayOpen -> BuddyVisualState.NOTING
                    now < celebrationUntilMs -> BuddyVisualState.CELEBRATING
                    now < questionUntilMs -> BuddyVisualState.QUESTION
                    activeQueueCount > 0 -> BuddyVisualState.THINKING
                    urgentP1 -> BuddyVisualState.IDLE_STRESSED_P1
                    else -> BuddyVisualState.IDLE_CHILL
                }

                val mode = MonoBuddyEngine.visualStateToMode(visualState)
                if (mode != lastMode) {
                    lastMode = mode
                    faceIdx = MonoBuddyEngine.firstIndexForMode(mode)
                    lastFaceStepMs = now
                } else {
                    val stepInterval = if (activeFacePattern == FacePattern.ACOUSTIC) 850L else 1800L
                    if (now - lastFaceStepMs >= stepInterval) {
                        lastFaceStepMs = now
                        faceIdx = MonoBuddyEngine.stepFaceIndex(faceIdx, activeFacePattern, mode, shuffleHistory)
                    }
                }

                val blinking = activeFacePattern == FacePattern.BLINK_CYCLE &&
                    mode == MonoShapeMode.OCTAGON &&
                    (tick % 14 == 0)

                bubbleView?.updateFrame(
                    mode = mode,
                    faceIndex = faceIdx,
                    isBlinking = blinking,
                    amplitude = amp,
                    queueBadgeCount = activeQueueCount,
                    stealthMode = !isActiveNow
                )

                if (isRec) {
                    updateRecordingPillTimer()
                }

                tick++
                delay(if (isRec) 55L else if (isTypingOverlayOpen || activeQueueCount > 0) 95L else 420L)
            }
        }
    }

    private fun handleBuddySingleTap() {
        bubbleView?.triggerJiggle()
        vibrateShort(22L)

        if (isStartingVoice || recorder.isRecording.value || nativeSpeech.isListening.value) {
            stopRecordingAndEnqueue()
            return
        }

        if (isListOverlayOpen) {
            dismissFloatingListOverlay()
            return
        }

        if (isActionMenuOpen) {
            dismissActionPill(returnToStealth = true)
        } else if (System.currentTimeMillis() - lastMenuOutsideDismissMs >= 350L) {
            showActionPill()
        }
    }

    private fun handleBuddyLongPressStart() {
        bubbleView?.triggerJiggle()
        // Nunca abre ou pisca o menu de opções ao segurar para falar
        dismissActionPill(returnToStealth = false)
        if (isStartingVoice || recorder.isRecording.value || nativeSpeech.isListening.value) {
            stopRecordingAndEnqueue()
        } else {
            startVoiceRecording(fromHoldGesture = true)
        }
    }

    private fun handleBuddyLongPressRelease(@Suppress("UNUSED_PARAMETER") heldDurationMs: Long) {
        if (!isHoldToTalkRecording) return
        isHoldToTalkRecording = false
        if (isStartingVoice) {
            pendingStopAfterVoiceStart = true
            return
        }
        if (recorder.isRecording.value || nativeSpeech.isListening.value) {
            stopRecordingAndEnqueue()
        }
    }

    private fun openMainAppFromOverlay() {
        dismissActionPill(returnToStealth = true)
        val openApp = Intent(this, MainActivity::class.java).apply {
            addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_SINGLE_TOP or Intent.FLAG_ACTIVITY_CLEAR_TOP)
        }
        startActivity(openApp)
    }

    private fun showActionPill(forceRecordingPill: Boolean = false) {
        val isRecNow = forceRecordingPill || recorder.isRecording.value || nativeSpeech.isListening.value
        if (isStartingVoice && !isRecNow) {
            // Evita piscar o menu de opções enquanto o microfone está inicializando
            return
        }
        dismissActionPill(returnToStealth = false)
        isActionMenuOpen = true
        updateBuddyDockPosition(active = true)

        val mode = OverlayBoundsCalculator.resolvePillMode(isRecNow, activeJobCount)

        val root = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            if (mode == OverlayPillMode.RECORDING) {
                setPadding(dpToPx(10), dpToPx(8), dpToPx(10), dpToPx(8))
                background = GradientDrawable().apply {
                    setColor(Color.parseColor("#EB111318"))
                    cornerRadius = dpToPx(18).toFloat()
                    setStroke(dpToPx(1), Color.parseColor("#F08A4B"))
                }
            } else {
                setPadding(dpToPx(10), dpToPx(10), dpToPx(10), dpToPx(10))
                background = GradientDrawable().apply {
                    setColor(Color.parseColor("#EB111318"))
                    cornerRadius = dpToPx(22).toFloat()
                    setStroke(dpToPx(1), Color.parseColor("#2C3140"))
                }
            }
            elevation = dpToPx(10).toFloat()
        }

        val bp = bubbleParams ?: return
        val sizePx = bp.width
        val screenW = resources.displayMetrics.widthPixels
        val expandedBuddyX = targetExpandedX(sizePx, dockedOnRight)
        val gapPx = dpToPx(2)
        val edgePadPx = dpToPx(10)
        val maxAvailableW = if (dockedOnRight) {
            (expandedBuddyX - gapPx - edgePadPx).coerceAtLeast(dpToPx(130))
        } else {
            (screenW - (expandedBuddyX + sizePx + gapPx) - edgePadPx).coerceAtLeast(dpToPx(130))
        }

        when (mode) {
            OverlayPillMode.RECORDING -> {
                val recRow = LinearLayout(this).apply {
                    orientation = LinearLayout.HORIZONTAL
                    gravity = Gravity.CENTER_VERTICAL
                }
                val controlsReservePx = if (isHoldToTalkRecording) dpToPx(24) else dpToPx(136)
                val statusLabel = TextView(this).apply {
                    tag = "REC_TIMER"
                    text = if (isHoldToTalkRecording) "● Ouvindo…" else "● 0:00"
                    setTextColor(Color.parseColor("#F4F5F8"))
                    setTextSize(TypedValue.COMPLEX_UNIT_SP, 12.5f)
                    typeface = Typeface.DEFAULT_BOLD
                    isSingleLine = true
                    maxLines = 1
                    ellipsize = TextUtils.TruncateAt.START
                    maxWidth = (maxAvailableW - controlsReservePx).coerceAtLeast(dpToPx(72))
                    setPadding(dpToPx(4), dpToPx(4), dpToPx(8), dpToPx(4))
                }
                recRow.addView(statusLabel)

                if (!isHoldToTalkRecording) {
                    val sendBtn = createPillButton("Enviar", "#F08A4B", "#0A0B0E", null) {
                        stopRecordingAndEnqueue()
                    }
                    val cancelBtn = createPillButton("✕", "#241419", "#FB7185", "#47202B") {
                        cancelRecording(showToast = true)
                    }
                    recRow.addView(sendBtn)
                    recRow.addView(spacerView(6))
                    recRow.addView(cancelBtn)
                }
                root.addView(recRow)
            }
            OverlayPillMode.ACTIVE_JOB, OverlayPillMode.IDLE -> {
                val app = application as VabApplication
                val row1 = LinearLayout(this).apply {
                    orientation = LinearLayout.HORIZONTAL
                    gravity = Gravity.CENTER
                }
                val row2 = LinearLayout(this).apply {
                    orientation = LinearLayout.HORIZONTAL
                    gravity = Gravity.CENTER
                    setPadding(0, dpToPx(8), 0, 0)
                }

                val speakTile = createAssistiveTile(
                    iconRes = R.drawable.ic_overlay_mic,
                    label = "Falar",
                    bgHex = "#271B14",
                    iconTintHex = "#F08A4B",
                    textHex = "#FDBA74",
                    strokeHex = "#5A3422"
                ) {
                    dismissActionPill(returnToStealth = false)
                    startVoiceRecording(fromHoldGesture = false)
                }
                val noteTile = createAssistiveTile(
                    iconRes = R.drawable.ic_overlay_note,
                    label = "Nota",
                    bgHex = "#1A1D26",
                    iconTintHex = "#F4F5F8",
                    textHex = "#CBD0DC",
                    strokeHex = "#2A2E3B"
                ) {
                    dismissActionPill(returnToStealth = false)
                    showQuickTextOverlay()
                }
                val openAppTile = createAssistiveTile(
                    iconRes = R.drawable.ic_overlay_open,
                    label = "Abrir",
                    bgHex = "#1A1D26",
                    iconTintHex = "#F4F5F8",
                    textHex = "#CBD0DC",
                    strokeHex = "#2A2E3B"
                ) {
                    openMainAppFromOverlay()
                }
                val exitTile = createAssistiveTile(
                    iconRes = R.drawable.ic_overlay_exit,
                    label = "Sair",
                    bgHex = "#231318",
                    iconTintHex = "#FB7185",
                    textHex = "#FDA4AF",
                    strokeHex = "#47202B"
                ) {
                    dismissActionPill(returnToStealth = false)
                    lifecycleScope.launch {
                        app.settingsRepository.setFloatingBubbleEnabled(false)
                        app.modelManager.forceReleaseAllRam()
                        stopSelf()
                    }
                }

                row1.addView(speakTile)
                row1.addView(spacerView(8))
                row1.addView(noteTile)

                row2.addView(openAppTile)
                row2.addView(spacerView(8))
                row2.addView(exitTile)

                root.addView(row1)
                root.addView(row2)

                if (mode == OverlayPillMode.ACTIVE_JOB) {
                    val cancelWrap = LinearLayout(this).apply {
                        orientation = LinearLayout.HORIZONTAL
                        gravity = Gravity.CENTER
                        setPadding(0, dpToPx(8), 0, 0)
                    }
                    val cancelJobBtn = createPillButton("Cancelar organização", "#2A141A", "#FB7185", "#47202B") {
                        vibrateShort(40L)
                        app.queueOrchestrator.cancelActiveOrNextJob()
                        dismissActionPill(returnToStealth = true)
                        Toast.makeText(this, "Cancelando organização...", Toast.LENGTH_SHORT).show()
                    }.apply {
                        gravity = Gravity.CENTER
                        layoutParams = LinearLayout.LayoutParams(
                            LinearLayout.LayoutParams.MATCH_PARENT,
                            LinearLayout.LayoutParams.WRAP_CONTENT
                        )
                    }
                    cancelWrap.addView(cancelJobBtn)
                    root.addView(cancelWrap)
                }
            }
        }

        // Toque fora do menu fecha suavemente
        root.setOnTouchListener { _, ev ->
            if (ev.actionMasked == MotionEvent.ACTION_OUTSIDE && mode != OverlayPillMode.RECORDING) {
                lastMenuOutsideDismissMs = System.currentTimeMillis()
                dismissActionPill(returnToStealth = true)
                true
            } else {
                false
            }
        }

        root.measure(
            View.MeasureSpec.makeMeasureSpec(maxAvailableW, View.MeasureSpec.AT_MOST),
            View.MeasureSpec.makeMeasureSpec(0, View.MeasureSpec.UNSPECIFIED)
        )
        val pillH = root.measuredHeight
        val pillY = (bp.y + (sizePx - pillH) / 2).coerceIn(safeMinY(), safeMaxY(pillH))

        // Ancoragem direcional: quando a bolha está na direita, a cápsula ancora pela borda direita (Gravity.END)
        // e cresce para a esquerda — nunca sobrepõe a bolha mesmo quando o texto de voz aumenta!
        val lp = WindowManager.LayoutParams(
            WindowManager.LayoutParams.WRAP_CONTENT,
            WindowManager.LayoutParams.WRAP_CONTENT,
            WindowManager.LayoutParams.TYPE_APPLICATION_OVERLAY,
            WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE or WindowManager.LayoutParams.FLAG_WATCH_OUTSIDE_TOUCH,
            PixelFormat.TRANSLUCENT
        ).apply {
            if (dockedOnRight) {
                gravity = Gravity.TOP or Gravity.END
                x = (screenW - expandedBuddyX + gapPx).coerceAtLeast(edgePadPx)
            } else {
                gravity = Gravity.TOP or Gravity.START
                x = (expandedBuddyX + sizePx + gapPx).coerceAtLeast(edgePadPx)
            }
            y = pillY
        }

        root.alpha = 0f
        root.scaleX = 0.90f
        root.scaleY = 0.90f
        actionPillView = root
        actionPillParams = lp
        windowManager.addView(root, lp)
        root.animate()
            .alpha(1f)
            .scaleX(1f)
            .scaleY(1f)
            .setDuration(105L)
            .setInterpolator(DecelerateInterpolator(1.6f))
            .start()
    }

    private fun createAssistiveTile(
        iconRes: Int,
        label: String,
        bgHex: String,
        iconTintHex: String,
        textHex: String,
        strokeHex: String,
        onClick: () -> Unit
    ): LinearLayout {
        return LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            gravity = Gravity.CENTER
            layoutParams = LinearLayout.LayoutParams(dpToPx(74), dpToPx(66))
            setPadding(dpToPx(6), dpToPx(8), dpToPx(6), dpToPx(8))
            background = GradientDrawable().apply {
                setColor(Color.parseColor(bgHex))
                cornerRadius = dpToPx(14).toFloat()
                setStroke(dpToPx(1), Color.parseColor(strokeHex))
            }
            val iconIv = ImageView(context).apply {
                setImageResource(iconRes)
                setColorFilter(Color.parseColor(iconTintHex))
                layoutParams = LinearLayout.LayoutParams(dpToPx(20), dpToPx(20))
                scaleType = ImageView.ScaleType.FIT_CENTER
            }
            val labelTv = TextView(context).apply {
                text = label
                setTextColor(Color.parseColor(textHex))
                setTextSize(TypedValue.COMPLEX_UNIT_SP, 11f)
                typeface = Typeface.DEFAULT_BOLD
                gravity = Gravity.CENTER
                maxLines = 1
                setPadding(0, dpToPx(5), 0, 0)
            }
            addView(iconIv)
            addView(labelTv)
            setOnClickListener { onClick() }
        }
    }

    private fun showCancelDropZone() {
        if (cancelZoneView != null) return
        val bp = bubbleParams ?: return
        val sizePx = bp.width
        val screenW = currentScreenWidth()

        val tv = TextView(this).apply {
            text = "✕  Cancelar"
            setTextColor(Color.parseColor("#FB7185"))
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 12.5f)
            typeface = Typeface.DEFAULT_BOLD
            gravity = Gravity.CENTER
            setPadding(dpToPx(16), dpToPx(10), dpToPx(16), dpToPx(10))
            background = GradientDrawable().apply {
                setColor(Color.parseColor("#EB231318"))
                cornerRadius = dpToPx(22).toFloat()
                setStroke(dpToPx(1), Color.parseColor("#FB7185"))
            }
            elevation = dpToPx(8).toFloat()
            setOnClickListener { cancelRecording(showToast = true) }
        }
        tv.measure(
            View.MeasureSpec.makeMeasureSpec(0, View.MeasureSpec.UNSPECIFIED),
            View.MeasureSpec.makeMeasureSpec(0, View.MeasureSpec.UNSPECIFIED)
        )
        val zoneW = tv.measuredWidth
        val zoneH = tv.measuredHeight

        // Posiciona bem perto de onde o usuário começou a segurar (~100dp abaixo; ou acima se perto da borda inferior)
        val belowY = bp.y + sizePx + dpToPx(42)
        val aboveY = bp.y - zoneH - dpToPx(42)
        val maxY = safeMaxY(zoneH)
        val minY = safeMinY()
        val zoneY = if (belowY <= maxY) belowY else aboveY.coerceIn(minY, maxY)
        val zoneX = if (dockedOnRight) {
            (screenW - zoneW - dpToPx(18)).coerceAtLeast(dpToPx(14))
        } else {
            dpToPx(18).coerceAtMost((screenW - zoneW - dpToPx(14)).coerceAtLeast(dpToPx(14)))
        }

        cancelZoneCenterX = zoneX + zoneW / 2
        cancelZoneCenterY = zoneY + zoneH / 2

        val lp = WindowManager.LayoutParams(
            WindowManager.LayoutParams.WRAP_CONTENT,
            WindowManager.LayoutParams.WRAP_CONTENT,
            WindowManager.LayoutParams.TYPE_APPLICATION_OVERLAY,
            WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE,
            PixelFormat.TRANSLUCENT
        ).apply {
            gravity = Gravity.TOP or Gravity.START
            x = zoneX
            y = zoneY
        }
        cancelZoneView = tv
        cancelZoneParams = lp
        tv.alpha = 0f
        tv.scaleX = 0.88f
        tv.scaleY = 0.88f
        runCatching { windowManager.addView(tv, lp) }
        tv.animate().alpha(1f).scaleX(1f).scaleY(1f).setDuration(100L).start()
    }

    private fun updateCancelZoneVisual(hovered: Boolean) {
        val tv = cancelZoneView ?: return
        tv.text = if (hovered) "Solte p/ cancelar" else "✕  Cancelar"
        tv.setTextColor(if (hovered) Color.WHITE else Color.parseColor("#FB7185"))
        tv.background = GradientDrawable().apply {
            setColor(Color.parseColor(if (hovered) "#E11D48" else "#EB231318"))
            cornerRadius = dpToPx(22).toFloat()
            setStroke(dpToPx(1), Color.parseColor(if (hovered) "#FFFFFF" else "#FB7185"))
        }
        tv.animate().scaleX(if (hovered) 1.10f else 1.0f).scaleY(if (hovered) 1.10f else 1.0f).setDuration(90L).start()
    }

    private fun dismissCancelDropZone() {
        cancelZoneView?.let { v ->
            runCatching { windowManager.removeView(v) }
        }
        cancelZoneView = null
        cancelZoneParams = null
        isHoveringCancelZone = false
    }

    private fun updateRecordingPillTimer() {
        val pill = actionPillView ?: return
        val label = pill.findViewWithTag<TextView>("REC_TIMER") ?: return
        val liveText = nativeSpeech.livePartialTranscript.value
        if (nativeSpeech.isListening.value && liveText.isNotBlank()) {
            val clipped = if (liveText.length > 22) "…${liveText.takeLast(21)}" else liveText
            label.text = "● $clipped"
            return
        }
        if (nativeSpeech.isListening.value && !nativeSpeech.isReadyForSpeech.value) {
            label.text = "◌ Conectando mic..."
            return
        }
        val elapsedSec = ((System.currentTimeMillis() - recordingStartMs) / 1000L).coerceAtLeast(0L)
        val mm = elapsedSec / 60
        val ss = elapsedSec % 60
        label.text = if (isHoldToTalkRecording) {
            String.format("● %d:%02d  (solte p/ enviar)", mm, ss)
        } else {
            String.format("● %d:%02d", mm, ss)
        }
    }

    private fun startVoiceRecording(fromHoldGesture: Boolean) {
        val hasMic = ContextCompat.checkSelfPermission(
            this,
            Manifest.permission.RECORD_AUDIO
        ) == PackageManager.PERMISSION_GRANTED
        if (!hasMic) {
            isStartingVoice = false
            isHoldToTalkRecording = false
            dismissActionPill(returnToStealth = true)
            Toast.makeText(this, "Abra o VAB para conceder permissão de microfone.", Toast.LENGTH_SHORT).show()
            openMainAppFromOverlay()
            return
        }
        // Garante FOREGROUND_SERVICE_TYPE_MICROPHONE ativo no Android 14+ mesmo se a permissão foi dada após iniciar a bolha
        runCatching { startForegroundSafely() }

        isStartingVoice = true
        isHoldToTalkRecording = fromHoldGesture
        pendingStopAfterVoiceStart = false
        dismissActionPill(returnToStealth = false)
        vibrateShort(35L)
        recordingStartMs = System.currentTimeMillis()
        val app = application as VabApplication
        lifecycleScope.launch {
            val preferNative = app.settingsRepository.getSnapshot().useNativeAndroidSpeech
            if (preferNative && nativeSpeech.isAvailable()) {
                val started = nativeSpeech.startListening(
                    onFinalTranscript = { spoken ->
                        isStartingVoice = false
                        isHoldToTalkRecording = false
                        pendingStopAfterVoiceStart = false
                        dismissCancelDropZone()
                        dismissActionPill(returnToStealth = true)
                        app.queueOrchestrator.enqueueText(spoken)
                    },
                    onError = { reason ->
                        if (app.modelManager.hasWhisperModel() && !reason.contains("Nenhuma fala", ignoreCase = true)) {
                            recorder.startRecording()
                            isStartingVoice = false
                            if (pendingStopAfterVoiceStart) {
                                pendingStopAfterVoiceStart = false
                                stopRecordingAndEnqueue()
                            } else {
                                showActionPill(forceRecordingPill = true)
                                showCancelDropZone()
                            }
                        } else {
                            isStartingVoice = false
                            isHoldToTalkRecording = false
                            pendingStopAfterVoiceStart = false
                            dismissCancelDropZone()
                            dismissActionPill(returnToStealth = true)
                            questionUntilMs = System.currentTimeMillis() + 2600L
                            vibrateShort(45L)
                            Toast.makeText(
                                this@FloatingBubbleService,
                                "Voz na bolha: $reason. Tente de novo ou fale dentro do app.",
                                Toast.LENGTH_SHORT
                            ).show()
                        }
                    },
                    holdToTalk = fromHoldGesture
                )
                if (started) {
                    isStartingVoice = false
                    if (pendingStopAfterVoiceStart) {
                        pendingStopAfterVoiceStart = false
                        stopRecordingAndEnqueue()
                    } else {
                        showActionPill(forceRecordingPill = true)
                        showCancelDropZone()
                    }
                    return@launch
                }
            }
            if (!app.modelManager.hasWhisperModel()) {
                isStartingVoice = false
                isHoldToTalkRecording = false
                pendingStopAfterVoiceStart = false
                dismissCancelDropZone()
                dismissActionPill(returnToStealth = true)
                Toast.makeText(
                    this@FloatingBubbleService,
                    "Reconhecimento de voz indisponível na bolha. Fale dentro do VAB.",
                    Toast.LENGTH_SHORT
                ).show()
                return@launch
            }
            recorder.startRecording()
            isStartingVoice = false
            if (pendingStopAfterVoiceStart) {
                pendingStopAfterVoiceStart = false
                stopRecordingAndEnqueue()
            } else {
                showActionPill(forceRecordingPill = true)
                showCancelDropZone()
            }
        }
    }

    private fun stopRecordingAndEnqueue() {
        val app = application as VabApplication
        isStartingVoice = false
        isHoldToTalkRecording = false
        pendingStopAfterVoiceStart = false
        vibrateShort(30L)
        dismissCancelDropZone()
        dismissActionPill(returnToStealth = true)
        if (nativeSpeech.isListening.value) {
            nativeSpeech.stopListening()
            return
        }
        lifecycleScope.launch {
            val wavFile = recorder.stopRecording()
            if (wavFile != null) {
                app.queueOrchestrator.enqueueAudio(wavFile)
            }
        }
    }

    private fun cancelRecording(showToast: Boolean = false) {
        isStartingVoice = false
        isHoldToTalkRecording = false
        vibrateShort(40L)
        dismissCancelDropZone()
        dismissActionPill(returnToStealth = true)
        if (nativeSpeech.isListening.value) {
            nativeSpeech.cancel()
        } else {
            lifecycleScope.launch {
                val wav = recorder.stopRecording()
                wav?.delete()
            }
        }
        if (showToast) {
            Toast.makeText(this, "Áudio cancelado", Toast.LENGTH_SHORT).show()
        }
    }

    private fun dismissActionPill(returnToStealth: Boolean) {
        actionPillView?.let { v ->
            runCatching { windowManager.removeView(v) }
        }
        actionPillView = null
        actionPillParams = null
        isActionMenuOpen = false
        if (returnToStealth && !recorder.isRecording.value && !nativeSpeech.isListening.value && !isTypingOverlayOpen && !isListOverlayOpen) {
            updateBuddyDockPosition(active = false)
        }
    }

    private fun createPillButton(
        label: String,
        bgHex: String,
        fgHex: String,
        strokeHex: String? = null,
        onClick: () -> Unit
    ): TextView {
        return TextView(this).apply {
            text = label
            setTextColor(Color.parseColor(fgHex))
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 12f)
            typeface = Typeface.DEFAULT_BOLD
            setPadding(dpToPx(11), dpToPx(8), dpToPx(11), dpToPx(8))
            background = GradientDrawable().apply {
                setColor(Color.parseColor(bgHex))
                cornerRadius = dpToPx(8).toFloat()
                if (strokeHex != null) {
                    setStroke(dpToPx(1), Color.parseColor(strokeHex))
                }
            }
            setOnClickListener { onClick() }
        }
    }

    private fun spacerView(dp: Int): View {
        return View(this).apply {
            layoutParams = LinearLayout.LayoutParams(dpToPx(dp), 1)
        }
    }

    private fun showQuickTextOverlay() {
        if (quickInputCardView != null) return
        isTypingOverlayOpen = true
        updateBuddyDockPosition(active = true)
        vibrateShort(35L)

        val app = application as VabApplication
        val container = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dpToPx(18), dpToPx(16), dpToPx(18), dpToPx(16))
            background = GradientDrawable().apply {
                setColor(Color.parseColor("#0A0B0E"))
                cornerRadius = dpToPx(12).toFloat()
                setStroke(dpToPx(1), Color.parseColor("#F08A4B"))
            }
            elevation = dpToPx(6).toFloat()
        }

        val title = TextView(this).apply {
            text = "Bloco de nota rápida"
            setTextColor(Color.parseColor("#F2F0EA"))
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 15f)
            typeface = Typeface.DEFAULT_BOLD
        }

        val input = EditText(this).apply {
            hint = "O que você não quer esquecer?"
            setHintTextColor(Color.parseColor("#96A0AA"))
            setTextColor(Color.parseColor("#F2F0EA"))
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 14.5f)
            inputType = InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_FLAG_CAP_SENTENCES or InputType.TYPE_TEXT_FLAG_MULTI_LINE
            maxLines = 4
            imeOptions = EditorInfo.IME_ACTION_SEND
            setPadding(dpToPx(12), dpToPx(10), dpToPx(12), dpToPx(10))
            background = GradientDrawable().apply {
                setColor(Color.parseColor("#050709"))
                cornerRadius = dpToPx(8).toFloat()
                setStroke(dpToPx(1), Color.parseColor("#242731"))
            }
            addTextChangedListener(object : TextWatcher {
                override fun beforeTextChanged(s: CharSequence?, start: Int, count: Int, after: Int) {}
                override fun onTextChanged(s: CharSequence?, start: Int, before: Int, count: Int) {
                    bubbleView?.triggerJiggle()
                }
                override fun afterTextChanged(s: Editable?) {}
            })
        }

        val btnRow = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.END
            setPadding(0, dpToPx(12), 0, 0)
        }

        val cancelBtn = TextView(this).apply {
            text = "Cancelar"
            setTextColor(Color.parseColor("#96A0AA"))
            typeface = Typeface.DEFAULT_BOLD
            setPadding(dpToPx(12), dpToPx(8), dpToPx(12), dpToPx(8))
            setOnClickListener { dismissQuickTextOverlay() }
        }

        val sendBtn = TextView(this).apply {
            text = "Guardar"
            setTextColor(Color.WHITE)
            typeface = Typeface.DEFAULT_BOLD
            setPadding(dpToPx(16), dpToPx(8), dpToPx(16), dpToPx(8))
            background = GradientDrawable().apply {
                setColor(Color.parseColor("#1C1E26"))
                cornerRadius = dpToPx(8).toFloat()
                setStroke(dpToPx(1), Color.parseColor("#F08A4B"))
            }
            setOnClickListener {
                val txt = input.text?.toString()?.trim().orEmpty()
                if (txt.isNotEmpty()) {
                    app.queueOrchestrator.enqueueText(txt)
                    vibrateShort(30L)
                }
                dismissQuickTextOverlay()
            }
        }

        input.setOnEditorActionListener { _, actionId, _ ->
            if (actionId == EditorInfo.IME_ACTION_SEND) {
                sendBtn.performClick()
                true
            } else {
                false
            }
        }

        val titleParams = LinearLayout.LayoutParams(
            LinearLayout.LayoutParams.MATCH_PARENT,
            LinearLayout.LayoutParams.WRAP_CONTENT
        ).apply { bottomMargin = dpToPx(10) }

        btnRow.addView(cancelBtn)
        btnRow.addView(spacerView(6))
        btnRow.addView(sendBtn)
        container.addView(title, titleParams)
        container.addView(input)
        container.addView(btnRow)

        val cardParams = WindowManager.LayoutParams(
            (resources.displayMetrics.widthPixels * 0.90f).toInt(),
            WindowManager.LayoutParams.WRAP_CONTENT,
            WindowManager.LayoutParams.TYPE_APPLICATION_OVERLAY,
            WindowManager.LayoutParams.FLAG_DIM_BEHIND,
            PixelFormat.TRANSLUCENT
        ).apply {
            dimAmount = 0.25f
            gravity = Gravity.TOP or Gravity.CENTER_HORIZONTAL
            y = statusBarHeightPx() + dpToPx(72)
            softInputMode = WindowManager.LayoutParams.SOFT_INPUT_STATE_ALWAYS_VISIBLE
        }

        quickInputCardView = container
        windowManager.addView(container, cardParams)
        input.requestFocus()
    }

    private fun dismissQuickTextOverlay() {
        val card = quickInputCardView ?: return
        quickInputCardView = null
        isTypingOverlayOpen = false
        runCatching { windowManager.removeView(card) }
        updateBuddyDockPosition(active = isActionMenuOpen || recorder.isRecording.value || nativeSpeech.isListening.value || isListOverlayOpen)
    }

    private fun showFloatingListOverlay() {
        dismissFloatingListOverlay()
        isListOverlayOpen = true
        updateBuddyDockPosition(active = true)

        val root = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dpToPx(14), dpToPx(12), dpToPx(14), dpToPx(12))
            background = GradientDrawable().apply {
                setColor(Color.parseColor("#0A0B0E"))
                cornerRadius = dpToPx(12).toFloat()
                setStroke(dpToPx(1), Color.parseColor("#F08A4B"))
            }
            elevation = dpToPx(8).toFloat()
        }

        val headerRow = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
        }

        val titleView = TextView(this).apply {
            text = "● VAB • Lista"
            setTextColor(Color.parseColor("#F2F0EA"))
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 14.5f)
            typeface = Typeface.DEFAULT_BOLD
            layoutParams = LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f)
        }

        val quickVoiceBtn = createPillButton("+ Falar", "#1C1E26", "#FFFFFF", "#F08A4B") {
            dismissFloatingListOverlay()
            startVoiceRecording(fromHoldGesture = false)
        }

        val quickTextBtn = createPillButton("+ Nota", "#F08A4B", "#FFFFFF", null) {
            dismissFloatingListOverlay()
            showQuickTextOverlay()
        }

        val openAppBtn = createPillButton("Abrir", "#1B1D24", "#F2F0EA", "#CBD0DC") {
            dismissFloatingListOverlay()
            openMainAppFromOverlay()
        }

        val closeBtn = createPillButton("✕", "#131419", "#96A0AA", "#242731") {
            dismissFloatingListOverlay()
        }

        headerRow.addView(titleView)
        headerRow.addView(quickVoiceBtn)
        headerRow.addView(spacerView(4))
        headerRow.addView(quickTextBtn)
        headerRow.addView(spacerView(4))
        headerRow.addView(openAppBtn)
        headerRow.addView(spacerView(4))
        headerRow.addView(closeBtn)

        val bodyColumn = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(0, dpToPx(10), 0, 0)
        }
        listOverlayContainer = bodyColumn

        val scroll = ScrollView(this).apply {
            addView(bodyColumn)
        }
        val maxBodyH = (currentScreenHeight() * 0.44f).toInt().coerceAtLeast(dpToPx(180))
        val scrollLp = LinearLayout.LayoutParams(
            LinearLayout.LayoutParams.MATCH_PARENT,
            maxBodyH
        )

        root.addView(headerRow)
        root.addView(scroll, scrollLp)

        val panelLp = WindowManager.LayoutParams(
            (currentScreenWidth() * 0.90f).toInt(),
            WindowManager.LayoutParams.WRAP_CONTENT,
            WindowManager.LayoutParams.TYPE_APPLICATION_OVERLAY,
            WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE or WindowManager.LayoutParams.FLAG_DIM_BEHIND,
            PixelFormat.TRANSLUCENT
        ).apply {
            dimAmount = 0.25f
            gravity = Gravity.TOP or Gravity.CENTER_HORIZONTAL
            y = statusBarHeightPx() + dpToPx(58)
        }

        listOverlayCardView = root
        populateFloatingListContents()
        runCatching { windowManager.addView(root, panelLp) }
    }

    private fun populateFloatingListContents() {
        val container = listOverlayContainer ?: return
        container.removeAllViews()
        val app = application as VabApplication

        val activeJobs = OverlayBoundsCalculator.filterActiveJobs(activeQueueItemsSnapshot)
        if (activeJobs.isNotEmpty()) {
            val jobsHeader = TextView(this).apply {
                text = "EM ANDAMENTO (${activeJobs.size})"
                setTextColor(Color.parseColor("#F08A4B"))
                setTextSize(TypedValue.COMPLEX_UNIT_SP, 11f)
                typeface = Typeface.DEFAULT_BOLD
            }
            container.addView(jobsHeader)

            for (job in activeJobs) {
                val jobRow = LinearLayout(this).apply {
                    orientation = LinearLayout.VERTICAL
                    setPadding(dpToPx(10), dpToPx(8), dpToPx(10), dpToPx(8))
                    background = GradientDrawable().apply {
                        setColor(Color.parseColor("#050709"))
                        cornerRadius = dpToPx(8).toFloat()
                        setStroke(dpToPx(1), Color.parseColor("#7D4329"))
                    }
                    layoutParams = LinearLayout.LayoutParams(
                        LinearLayout.LayoutParams.MATCH_PARENT,
                        LinearLayout.LayoutParams.WRAP_CONTENT
                    ).apply { topMargin = dpToPx(6) }
                }

                val topLine = LinearLayout(this).apply {
                    orientation = LinearLayout.HORIZONTAL
                    gravity = Gravity.CENTER_VERTICAL
                }
                val labelTxt = TextView(this).apply {
                    val statusTag = when (job.status) {
                        QueueStatus.DECIDING -> "PENSANDO"
                        QueueStatus.TRANSCRIBING -> "OUVINDO"
                        QueueStatus.WAITING_EDITOR -> "NO EDITOR"
                        else -> "NA FILA"
                    }
                    val inputPreview = job.contentText.ifBlank { "Áudio" }.take(46)
                    text = "[$statusTag] $inputPreview"
                    setTextColor(Color.parseColor("#F2F0EA"))
                    setTextSize(TypedValue.COMPLEX_UNIT_SP, 12.5f)
                    layoutParams = LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f)
                }
                val cancelBtn = createPillButton("Cancelar", "#F08A4B", "#FFFFFF", null) {
                    vibrateShort(40L)
                    app.queueOrchestrator.cancelItem(job.id)
                    Toast.makeText(this, "Organização cancelada", Toast.LENGTH_SHORT).show()
                }
                topLine.addView(labelTxt)
                topLine.addView(spacerView(6))
                topLine.addView(cancelBtn)
                jobRow.addView(topLine)

                val liveThought = if (liveThinkingSnapshot?.first == job.id) liveThinkingSnapshot?.second else null
                val thoughtPreview = when {
                    !liveThought.isNullOrBlank() -> liveThought.take(260)
                    job.status == QueueStatus.DECIDING -> "Interpretando pedido no contexto local..."
                    else -> null
                }
                if (!thoughtPreview.isNullOrBlank()) {
                    val thinkView = TextView(this).apply {
                        text = "> $thoughtPreview"
                        setTextColor(Color.parseColor("#CBD0DC"))
                        setTextSize(TypedValue.COMPLEX_UNIT_SP, 11.5f)
                        setPadding(0, dpToPx(4), 0, 0)
                    }
                    jobRow.addView(thinkView)
                }
                container.addView(jobRow)
            }
        }

        val latestDoneThought = activeQueueItemsSnapshot.firstOrNull {
            it.status in listOf(QueueStatus.APPLIED, QueueStatus.INVALID) && it.reasoningText.isNotBlank()
        }
        if (latestDoneThought != null) {
            val doneThinkCard = TextView(this).apply {
                text = "> Último raciocínio: ${latestDoneThought.reasoningText.take(200)}"
                setTextColor(Color.parseColor("#96A0AA"))
                setTextSize(TypedValue.COMPLEX_UNIT_SP, 11f)
                setPadding(dpToPx(8), dpToPx(6), dpToPx(8), dpToPx(6))
                background = GradientDrawable().apply {
                    setColor(Color.parseColor("#050709"))
                    cornerRadius = dpToPx(6).toFloat()
                    setStroke(dpToPx(1), Color.parseColor("#242731"))
                }
                layoutParams = LinearLayout.LayoutParams(
                    LinearLayout.LayoutParams.MATCH_PARENT,
                    LinearLayout.LayoutParams.WRAP_CONTENT
                ).apply { topMargin = dpToPx(8) }
            }
            container.addView(doneThinkCard)
        }

        val openTickets = app.boardRepository.board.value.openTicketsWithSection().take(18)
        val listHeader = TextView(this).apply {
            text = "CHECKLIST ABERTO (${openTickets.size})"
            setTextColor(Color.parseColor("#CBD0DC"))
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 11f)
            typeface = Typeface.DEFAULT_BOLD
            setPadding(0, dpToPx(if (activeJobs.isNotEmpty()) 12 else 0), 0, dpToPx(4))
        }
        container.addView(listHeader)

        if (openTickets.isEmpty()) {
            val emptyTxt = TextView(this).apply {
                text = "Nenhuma tarefa pendente na lista."
                setTextColor(Color.parseColor("#96A0AA"))
                setTextSize(TypedValue.COMPLEX_UNIT_SP, 12f)
                setPadding(0, dpToPx(4), 0, dpToPx(4))
            }
            container.addView(emptyTxt)
        } else {
            for ((secName, ticket) in openTickets) {
                val card = LinearLayout(this).apply {
                    orientation = LinearLayout.VERTICAL
                    setPadding(dpToPx(10), dpToPx(8), dpToPx(10), dpToPx(8))
                    background = GradientDrawable().apply {
                        setColor(Color.parseColor("#131419"))
                        cornerRadius = dpToPx(8).toFloat()
                        setStroke(dpToPx(1), Color.parseColor("#242731"))
                    }
                    layoutParams = LinearLayout.LayoutParams(
                        LinearLayout.LayoutParams.MATCH_PARENT,
                        LinearLayout.LayoutParams.WRAP_CONTENT
                    ).apply { topMargin = dpToPx(5) }
                    setOnClickListener {
                        vibrateShort(25L)
                        lifecycleScope.launch {
                            app.boardRepository.toggleTicketCompleted(ticket.id)
                            populateFloatingListContents()
                        }
                    }
                }
                val whenStr = listOfNotNull(ticket.deadline, ticket.time).joinToString(" ")
                val meta = buildString {
                    append("[${ticket.priority.label}] $secName")
                    if (whenStr.isNotEmpty()) append(" • $whenStr")
                }
                val metaView = TextView(this).apply {
                    text = meta
                    setTextColor(Color.parseColor("#F29D74"))
                    setTextSize(TypedValue.COMPLEX_UNIT_SP, 10.5f)
                    typeface = Typeface.DEFAULT_BOLD
                }
                val titleView = TextView(this).apply {
                    text = "□ ${ticket.title}"
                    setTextColor(Color.parseColor("#F2F0EA"))
                    setTextSize(TypedValue.COMPLEX_UNIT_SP, 13f)
                    setPadding(0, dpToPx(2), 0, 0)
                }
                card.addView(metaView)
                card.addView(titleView)
                if (ticket.notes.isNotBlank()) {
                    val noteView = TextView(this).apply {
                        text = ticket.notes
                        setTextColor(Color.parseColor("#CBD0DC"))
                        setTextSize(TypedValue.COMPLEX_UNIT_SP, 11.5f)
                        setPadding(0, dpToPx(3), 0, 0)
                    }
                    card.addView(noteView)
                }
                container.addView(card)
            }
        }
    }

    private fun dismissFloatingListOverlay() {
        val card = listOverlayCardView ?: return
        listOverlayCardView = null
        listOverlayContainer = null
        isListOverlayOpen = false
        runCatching { windowManager.removeView(card) }
        updateBuddyDockPosition(active = isActionMenuOpen || recorder.isRecording.value || nativeSpeech.isListening.value || isTypingOverlayOpen)
    }

    private fun vibrateShort(durationMs: Long) {
        runCatching {
            val vibrator = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
                val vm = getSystemService(Context.VIBRATOR_MANAGER_SERVICE) as VibratorManager
                vm.defaultVibrator
            } else {
                @Suppress("DEPRECATION")
                getSystemService(Context.VIBRATOR_SERVICE) as Vibrator
            }
            vibrator.vibrate(VibrationEffect.createOneShot(durationMs, VibrationEffect.DEFAULT_AMPLITUDE))
        }
    }

    private fun dpToPx(dp: Int): Int {
        return TypedValue.applyDimension(
            TypedValue.COMPLEX_UNIT_DIP,
            dp.toFloat(),
            resources.displayMetrics
        ).toInt()
    }

    override fun onTaskRemoved(rootIntent: Intent?) {
        super.onTaskRemoved(rootIntent)
        (application as? VabApplication)?.queueOrchestrator?.releaseRamIfQueueIdle()
    }

    override fun onDestroy() {
        (application as? VabApplication)?.queueOrchestrator?.releaseRamIfQueueIdle()
        animationLoopJob?.cancel()
        edgeAnimator?.cancel()
        dismissCancelDropZone()
        dismissActionPill(returnToStealth = false)
        dismissQuickTextOverlay()
        dismissFloatingListOverlay()
        bubbleView?.let { view ->
            runCatching { windowManager.removeView(view) }
        }
        bubbleView = null
        super.onDestroy()
    }

    override fun onBind(intent: Intent): IBinder? {
        return super.onBind(intent)
    }
}

/**
 * Bolha minimalista estilo iPhone AssistiveTouch:
 * - Em repouso (idle/stealth): círculo escuro translúcido com anéis concêntricos suaves (sem rosto).
 * - Quando ativo (ouvindo, pensando, celebrando, alerta ou menu aberto): círculo limpo com rosto tipográfico.
 */
private class BuddyBubbleOverlayView(
    context: Context,
    private val onSingleTap: () -> Unit,
    private val onLongPressStart: () -> Unit,
    private val onLongPressRelease: (Long) -> Unit,
    private val onDragStart: () -> Unit,
    private val onDragDelta: (Int, Int) -> Unit,
    private val onDragEnd: () -> Unit
) : View(context) {

    private val density = context.resources.displayMetrics.density
    private val monoTypeface = runCatching {
        ResourcesCompat.getFont(context, R.font.ibm_plex_mono_bold) ?: Typeface.DEFAULT_BOLD
    }.getOrElse { Typeface.DEFAULT_BOLD }

    private val bodyFillPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.FILL
    }
    private val bodyStrokePaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.STROKE
        strokeWidth = 1.4f * density
    }
    private val pulseHaloPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.STROKE
        strokeWidth = 2.2f * density
    }
    private val spinnerArcPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.STROKE
        strokeCap = Paint.Cap.ROUND
        strokeWidth = 2.1f * density
        color = Color.parseColor("#F08A4B")
    }
    private val arcRect = android.graphics.RectF()

    // Identidade minimalista própria do VAB quando ocioso (sem rosto):
    // 3 micro-barras de voz verticais + arco discreto coral no topo-direito
    private val idleAccentArcPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = Color.parseColor("#CCF08A4B")
        style = Paint.Style.STROKE
        strokeCap = Paint.Cap.ROUND
        strokeWidth = 1.9f * density
    }
    private val idleBarPrimaryPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = Color.parseColor("#E6F4F5F8")
        style = Paint.Style.FILL
    }
    private val idleBarSecondaryPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = Color.parseColor("#8CF4F5F8")
        style = Paint.Style.FILL
    }
    private val idleBarAccentPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = Color.parseColor("#FFF08A4B")
        style = Paint.Style.FILL
    }
    private val barRect = android.graphics.RectF()

    private val facePaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = Color.parseColor("#F8FAFC")
        typeface = Typeface.create(monoTypeface, Typeface.BOLD)
        textAlign = Paint.Align.CENTER
    }

    private val badgePaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = Color.parseColor("#F08A4B")
    }
    private val badgeTextPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = Color.parseColor("#0A0B0E")
        typeface = monoTypeface
        textAlign = Paint.Align.CENTER
    }

    private var currentMode = MonoShapeMode.OCTAGON
    private var currentFaceIdx = 0
    private var currentBlinking = false
    private var currentAmplitude = 0f
    private var badgeCount = 0
    private var isStealth = true
    private var jiggleBurstUntilMs = 0L
    private val createdMs = System.currentTimeMillis()

    private var squashScaleX = 1f
    private var squashScaleY = 1f
    private var dragTiltDeg = 0f
    private var squashAnimator: ValueAnimator? = null

    private var downRawX = 0f
    private var downRawY = 0f
    private var lastRawX = 0f
    private var lastRawY = 0f
    private var isDragging = false
    private var longPressTriggered = false
    private var longPressStartedAtMs = 0L

    private val longPressRunnable = Runnable {
        if (!isDragging) {
            longPressTriggered = true
            longPressStartedAtMs = System.currentTimeMillis()
            onLongPressStart()
        }
    }

    fun triggerJiggle() {
        jiggleBurstUntilMs = System.currentTimeMillis() + 260L
        postInvalidate()
    }

    fun onDragVelocity(dx: Float, dy: Float) {
        squashAnimator?.cancel()
        val speedX = abs(dx)
        val speedY = abs(dy)
        val stretchX = ((speedX - speedY) * 0.008f).coerceIn(-0.14f, 0.16f)
        squashScaleX = 1f + stretchX
        squashScaleY = 1f - stretchX * 0.65f
        dragTiltDeg = (dx * 0.2f).coerceIn(-8f, 8f)
        postInvalidate()
    }

    fun setSquashStretch(sx: Float, sy: Float, tiltDeg: Float) {
        squashScaleX = sx
        squashScaleY = sy
        dragTiltDeg = tiltDeg
        postInvalidate()
    }

    fun triggerWallImpactSquash(strength: Float) {
        squashAnimator?.cancel()
        squashAnimator = ValueAnimator.ofFloat(0f, 1f).apply {
            duration = 260L
            addUpdateListener { anim ->
                val t = anim.animatedValue as Float
                val env = exp(-6.0 * t).toFloat()
                val wave = -cos(t * Math.PI * 2.0).toFloat() * (strength * 0.55f) * env
                squashScaleX = 1f + wave
                squashScaleY = 1f - wave * 0.65f
                dragTiltDeg *= (1f - t)
                postInvalidate()
            }
            start()
        }
    }

    fun updateFrame(
        mode: MonoShapeMode,
        faceIndex: Int,
        isBlinking: Boolean,
        amplitude: Float,
        queueBadgeCount: Int,
        stealthMode: Boolean
    ) {
        currentMode = mode
        currentFaceIdx = faceIndex
        currentBlinking = isBlinking
        currentAmplitude = amplitude
        badgeCount = queueBadgeCount
        isStealth = stealthMode
        postInvalidate()
    }

    override fun onDraw(canvas: Canvas) {
        super.onDraw(canvas)
        val cx = width / 2f
        val cy = height / 2f
        val dim = minOf(width, height).toFloat()
        // Margem generosa (~15% de cada lado) para o halo pulsante e o badge NUNCA serem cortados pela borda da View!
        val radius = dim * 0.35f
        val now = System.currentTimeMillis()
        val timeSec = (now - createdMs) / 1000f
        val burstActive = now < jiggleBurstUntilMs

        val baseScale = when {
            burstActive -> 1.05f
            currentMode == MonoShapeMode.SPIKY14 -> 1.0f + (currentAmplitude.coerceIn(0f, 1f) * 0.14f)
            else -> 1.0f
        }

        canvas.save()
        canvas.scale(baseScale * squashScaleX, baseScale * squashScaleY, cx, cy)

        // Halo pulsante reativo ao volume da voz (estritamente dentro da área da View, zero corte!)
        if (!isStealth && currentMode == MonoShapeMode.SPIKY14) {
            val amp = currentAmplitude.coerceIn(0f, 1f)
            val haloAlpha = ((0.22f + amp * 0.52f) * 255).toInt().coerceIn(36, 195)
            pulseHaloPaint.color = Color.argb(haloAlpha, 0xF0, 0x8A, 0x4B)
            val maxSafeHaloR = (dim * 0.46f) / baseScale
            val haloR = (radius + (2.5f + amp * 6.5f) * density).coerceAtMost(maxSafeHaloR)
            canvas.drawCircle(cx, cy, haloR, pulseHaloPaint)
        }

        // Corpo circular escuro minimalista
        bodyFillPaint.color = if (isStealth) Color.parseColor("#D4101218") else Color.parseColor("#EE101218")
        canvas.drawCircle(cx, cy, radius, bodyFillPaint)

        // Borda discreta reativa ao estado
        bodyStrokePaint.color = when {
            isStealth -> Color.parseColor("#33FFFFFF")
            currentMode == MonoShapeMode.SPIKY14 -> Color.parseColor("#F08A4B")
            currentMode == MonoShapeMode.CHECKMARK -> Color.parseColor("#34D399")
            currentMode == MonoShapeMode.QUESTION || currentMode == MonoShapeMode.EXCLAIM -> Color.parseColor("#F43F5E")
            else -> Color.parseColor("#4DFFFFFF")
        }
        canvas.drawCircle(cx, cy, radius, bodyStrokePaint)

        // Arco giratório minimalista enquanto pensa/organiza
        if (!isStealth && currentMode == MonoShapeMode.TERMINAL) {
            arcRect.set(cx - radius, cy - radius, cx + radius, cy + radius)
            val startDeg = (timeSec * 240f) % 360f
            canvas.drawArc(arcRect, startDeg, 96f, false, spinnerArcPaint)
        }

        if (isStealth) {
            // Ocioso (SEM rosto e diferente do iPhone): arco coral assinatura + 3 micro-barras minimalistas VAB
            arcRect.set(cx - radius, cy - radius, cx + radius, cy + radius)
            canvas.drawArc(arcRect, -58f, 52f, false, idleAccentArcPaint)

            val barW = 2.6f * density
            val barGap = 4.8f * density
            val corner = barW / 2f
            val hSide = radius * 0.34f
            val hMid = radius * 0.62f

            // Barra esquerda
            barRect.set(cx - barGap - barW / 2f, cy - hSide / 2f, cx - barGap + barW / 2f, cy + hSide / 2f)
            canvas.drawRoundRect(barRect, corner, corner, idleBarSecondaryPaint)
            // Barra central (mais alta, destaque)
            barRect.set(cx - barW / 2f, cy - hMid / 2f, cx + barW / 2f, cy + hMid / 2f)
            canvas.drawRoundRect(barRect, corner, corner, idleBarPrimaryPaint)
            // Barra direita (toque coral sutil do VAB)
            barRect.set(cx + barGap - barW / 2f, cy - hSide / 2f, cx + barGap + barW / 2f, cy + hSide / 2f)
            canvas.drawRoundRect(barRect, corner, corner, idleBarAccentPaint)
        } else {
            // Ativo: apenas rosto minimalista centralizado dentro do círculo
            val faceText = when {
                currentMode == MonoShapeMode.SPIKY14 -> if (currentAmplitude > 0.35f) "◉_◉" else "⊙_⊙"
                currentMode == MonoShapeMode.CHECKMARK -> "^‿^"
                currentMode == MonoShapeMode.QUESTION -> "?_?"
                currentMode == MonoShapeMode.EXCLAIM -> "!_!"
                currentMode == MonoShapeMode.TERMINAL -> {
                    val frames = arrayOf("•_•", "·_·", "¬_¬")
                    frames[((timeSec * 1.4f).toInt()) % frames.size]
                }
                currentBlinking -> "-_-"
                else -> MonoBuddyEngine.displayFaceText(currentFaceIdx, currentMode, isCompact = true)
                    .trim()
                    .ifBlank { "•_•" }
            }
            val availW = radius * 1.45f
            val charLen = faceText.length.coerceAtLeast(3)
            facePaint.textSize = (availW / (charLen * 0.62f)).coerceIn(9.5f * density, 14.5f * density)
            val fm = facePaint.fontMetrics
            val baselineY = cy - (fm.ascent + fm.descent) / 2f
            canvas.drawText(faceText, cx, baselineY, facePaint)
        }

        if (badgeCount > 0) {
            val bx = cx + radius * 0.78f
            val by = cy - radius * 0.78f
            val br = 7.5f * density
            canvas.drawCircle(bx, by, br, badgePaint)
            badgeTextPaint.textSize = 9f * density
            val bfm = badgeTextPaint.fontMetrics
            canvas.drawText(
                badgeCount.coerceAtMost(9).toString(),
                bx,
                by - (bfm.ascent + bfm.descent) / 2f,
                badgeTextPaint
            )
        }

        canvas.restore()
        if (burstActive || (!isStealth && currentMode == MonoShapeMode.TERMINAL)) {
            postInvalidateOnAnimation()
        }
    }

    override fun onTouchEvent(event: MotionEvent): Boolean {
        when (event.actionMasked) {
            MotionEvent.ACTION_DOWN -> {
                downRawX = event.rawX
                downRawY = event.rawY
                lastRawX = event.rawX
                lastRawY = event.rawY
                isDragging = false
                longPressTriggered = false
                longPressStartedAtMs = 0L
                handler?.postDelayed(longPressRunnable, 300L)
                return true
            }
            MotionEvent.ACTION_MOVE -> {
                val totalDx = abs(event.rawX - downRawX)
                val totalDy = abs(event.rawY - downRawY)
                val dragThreshold = if (longPressTriggered) 44f else 18f
                if (!isDragging && (totalDx > dragThreshold || totalDy > dragThreshold)) {
                    isDragging = true
                    handler?.removeCallbacks(longPressRunnable)
                    onDragStart()
                }
                if (isDragging) {
                    val dx = (event.rawX - lastRawX).toInt()
                    val dy = (event.rawY - lastRawY).toInt()
                    lastRawX = event.rawX
                    lastRawY = event.rawY
                    onDragDelta(dx, dy)
                }
                return true
            }
            MotionEvent.ACTION_UP, MotionEvent.ACTION_CANCEL -> {
                handler?.removeCallbacks(longPressRunnable)
                if (isDragging) {
                    onDragEnd()
                } else if (longPressTriggered) {
                    val heldMs = (System.currentTimeMillis() - longPressStartedAtMs).coerceAtLeast(0L)
                    onLongPressRelease(heldMs)
                } else if (event.actionMasked == MotionEvent.ACTION_UP) {
                    onSingleTap()
                }
                return true
            }
        }
        return super.onTouchEvent(event)
    }
}
