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
import android.text.TextWatcher
import android.util.TypedValue
import android.view.Gravity
import android.view.MotionEvent
import android.view.View
import android.view.WindowManager
import android.view.animation.DecelerateInterpolator
import android.view.inputmethod.EditorInfo
import android.widget.EditText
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
        private const val CHANNEL_ID = "vab_buddy_overlay"
        private const val ALERT_CHANNEL_ID = "vab_buddy_alerts"
        private const val NOTIFICATION_ID = 1001
        private const val INVALID_NOTIFICATION_ID = 1002
        private const val ORGANIZED_NOTIFICATION_ID = 1003
        private const val REMINDER_NOTIFICATION_ID = 1004
        private const val STEALTH_ALPHA = 0.56f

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

    private var dockedOnRight: Boolean = true
    private var isActionMenuOpen: Boolean = false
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
        startBuddyAnimationLoop()
        observeInvalidInputs()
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
                "VAB Buddy Flutuante",
                NotificationManager.IMPORTANCE_LOW
            ).apply {
                description = "Mantém seu Buddy em modo stealth pronto para anotar."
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
            .setContentText("Toque abre o menu • Segure para gravar voz")
            .setSmallIcon(android.R.drawable.ic_btn_speak_now)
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
                    .setSmallIcon(android.R.drawable.ic_dialog_alert)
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
        OverlayBoundsCalculator.targetStealthX(currentScreenWidth(), sizePx, onRight)

    private fun targetExpandedX(sizePx: Int, onRight: Boolean): Int =
        OverlayBoundsCalculator.targetExpandedX(currentScreenWidth(), sizePx, dpToPx(12), onRight)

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
        val sizePx = dpToPx(78)

        val view = BuddyBubbleOverlayView(
            context = this,
            onSingleTap = { handleBuddySingleTap() },
            onLongPress = { handleBuddyLongPressToRecord() },
            onDragStart = {
                dismissActionPill(returnToStealth = false)
                edgeAnimator?.cancel()
                bubbleView?.animate()?.alpha(1.0f)?.setDuration(100L)?.start()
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
                    topMarginPx = dpToPx(36),
                    bottomMarginPx = dpToPx(20)
                )
                bubbleView?.onDragVelocity(dx.toFloat(), dy.toFloat())
                runCatching { windowManager.updateViewLayout(bubbleView, lp) }

                if (recorder.isRecording.value || nativeSpeech.isListening.value) {
                    val cx = lp.x + sizePx / 2
                    val cy = lp.y + sizePx / 2
                    val centerX = currentScreenWidth() / 2
                    val zoneTopY = currentScreenHeight() - navigationBarHeightPx() - dpToPx(135)
                    val hoveringNow = abs(cx - centerX) < dpToPx(110) && cy >= zoneTopY
                    if (hoveringNow != isHoveringCancelZone) {
                        isHoveringCancelZone = hoveringNow
                        if (hoveringNow) vibrateShort(30L)
                        updateCancelZoneVisual(hoveringNow)
                    }
                }
            },
            onDragEnd = {
                val lp = bubbleParams ?: return@BuddyBubbleOverlayView
                if ((recorder.isRecording.value || nativeSpeech.isListening.value) && isHoveringCancelZone) {
                    isHoveringCancelZone = false
                    cancelRecording(showToast = true)
                    dockedOnRight = OverlayBoundsCalculator.isDockedOnRight(lp.x, currentScreenWidth(), sizePx)
                    updateBuddyDockPosition(active = false, withSnapDeformation = true)
                    return@BuddyBubbleOverlayView
                }

                isHoveringCancelZone = false
                dockedOnRight = OverlayBoundsCalculator.isDockedOnRight(lp.x, currentScreenWidth(), sizePx)
                lp.y = OverlayBoundsCalculator.clampY(
                    y = lp.y,
                    screenHeightPx = currentScreenHeight(),
                    statusBarHeightPx = statusBarHeightPx(),
                    navBarHeightPx = navigationBarHeightPx(),
                    viewHeightPx = sizePx,
                    topMarginPx = dpToPx(36),
                    bottomMarginPx = dpToPx(20)
                )
                updateBuddyDockPosition(
                    active = isActionMenuOpen || recorder.isRecording.value || nativeSpeech.isListening.value || isTypingOverlayOpen || isListOverlayOpen,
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
            x = targetStealthX(sizePx, onRight = true)
            y = (resources.displayMetrics.heightPixels / 3).coerceIn(safeMinY(), safeMaxY(sizePx))
        }

        view.alpha = STEALTH_ALPHA
        bubbleView = view
        bubbleParams = params
        windowManager.addView(view, params)

        lifecycleScope.launch {
            var coolIdx = 0
            app.queueOrchestrator.lastCelebrationTimestamp.collect { ts ->
                if (ts > 0L) {
                    celebrationUntilMs = System.currentTimeMillis() + 2400L
                    bubbleView?.triggerJiggle()
                    val title = COOL_TITLES[coolIdx++ % COOL_TITLES.size]
                    postCoolOrganizedNotification(title)
                }
            }
        }

        startPeriodicReminderCheck()
    }

    private fun postCoolOrganizedNotification(title: String) {
        val nm = getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager
        val openIntent = PendingIntent.getActivity(
            this,
            2,
            Intent(this, MainActivity::class.java),
            PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT
        )
        val notif = NotificationCompat.Builder(this, CHANNEL_ID)
            .setContentTitle(title)
            .setContentText("Toque para abrir o fichário.")
            .setSmallIcon(android.R.drawable.ic_menu_edit)
            .setContentIntent(openIntent)
            .setSilent(true)
            .setAutoCancel(true)
            .build()
        nm.notify(ORGANIZED_NOTIFICATION_ID, notif)
    }

    private fun startPeriodicReminderCheck() {
        val app = application as VabApplication
        val notifiedTicketSchedules = mutableSetOf<String>()
        lifecycleScope.launch {
            while (isActive) {
                val nowMs = System.currentTimeMillis()
                val zone = ZoneId.systemDefault()
                val today = LocalDate.now()
                val openTickets = app.boardRepository.board.value.openTicketsWithSection()
                val triggers = ReminderScheduleEvaluator.evaluateDueReminders(
                    openTickets = openTickets,
                    nowMs = nowMs,
                    today = today,
                    zone = zone,
                    alreadyNotifiedKeys = notifiedTicketSchedules
                )

                if (triggers.isNotEmpty()) {
                    val nm = getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager
                    val openIntent = PendingIntent.getActivity(
                        this@FloatingBubbleService,
                        3,
                        Intent(this@FloatingBubbleService, MainActivity::class.java),
                        PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT
                    )
                    for (trig in triggers) {
                        notifiedTicketSchedules.add(trig.scheduleKey)
                        val notif = NotificationCompat.Builder(this@FloatingBubbleService, ALERT_CHANNEL_ID)
                            .setContentTitle(trig.title)
                            .setContentText(trig.body)
                            .setSmallIcon(android.R.drawable.ic_popup_reminder)
                            .setContentIntent(openIntent)
                            .setAutoCancel(true)
                            .build()
                        val notifId = REMINDER_NOTIFICATION_ID + (((trig.scheduleKey.hashCode() + trig.notificationIdSalt) and 0x7FF))
                        nm.notify(notifId, notif)
                    }
                }
                delay(15_000L)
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
                    if (isActionMenuOpen && !recorder.isRecording.value && !nativeSpeech.isListening.value) {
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

                val isActiveNow = isRec || isActionMenuOpen || isTypingOverlayOpen || isListOverlayOpen || activeQueueCount > 0 || now < celebrationUntilMs || now < questionUntilMs
                if (isActiveNow != wasActive) {
                    wasActive = isActiveNow
                    updateBuddyDockPosition(active = isActiveNow)
                    if (!isRec) dismissCancelDropZone()
                }

                val visualState = when {
                    isRec -> BuddyVisualState.LISTENING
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
                delay(if (isRec || isTypingOverlayOpen || activeQueueCount > 0) 95L else 420L)
            }
        }
    }

    private fun handleBuddySingleTap() {
        bubbleView?.triggerJiggle()
        vibrateShort(28L)

        if (recorder.isRecording.value || nativeSpeech.isListening.value) {
            stopRecordingAndEnqueue()
            return
        }

        if (isListOverlayOpen) {
            dismissFloatingListOverlay()
            return
        }

        if (isActionMenuOpen) {
            dismissActionPill(returnToStealth = true)
        } else {
            showActionPill()
        }
    }

    private fun handleBuddyLongPressToRecord() {
        bubbleView?.triggerJiggle()
        if (recorder.isRecording.value || nativeSpeech.isListening.value) {
            stopRecordingAndEnqueue()
        } else {
            startVoiceFromMenu()
        }
    }

    private fun openMainAppFromOverlay() {
        dismissActionPill(returnToStealth = true)
        val openApp = Intent(this, MainActivity::class.java).apply {
            addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_SINGLE_TOP or Intent.FLAG_ACTIVITY_CLEAR_TOP)
        }
        startActivity(openApp)
    }

    private fun showActionPill() {
        dismissActionPill(returnToStealth = false)
        isActionMenuOpen = true
        updateBuddyDockPosition(active = true)

        val pill = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            setPadding(dpToPx(8), dpToPx(6), dpToPx(8), dpToPx(6))
            background = GradientDrawable().apply {
                setColor(Color.parseColor("#0A0D10"))
                cornerRadius = dpToPx(10).toFloat()
                setStroke(dpToPx(1), Color.parseColor("#E07A4B"))
            }
            elevation = dpToPx(4).toFloat()
        }

        when (OverlayBoundsCalculator.resolvePillMode(recorder.isRecording.value || nativeSpeech.isListening.value, activeJobCount)) {
            OverlayPillMode.RECORDING -> {
            val sendRecBtn = createPillButton("0:00  Enviar", "#174550", "#FFFFFF", "#E07A4B") {
                stopRecordingAndEnqueue()
            }
            sendRecBtn.tag = "REC_TIMER"
            val cancelHint = TextView(this).apply {
                text = "← Cancelar"
                setTextColor(Color.parseColor("#E06553"))
                setTextSize(TypedValue.COMPLEX_UNIT_SP, 12f)
                typeface = Typeface.DEFAULT_BOLD
                setPadding(dpToPx(10), dpToPx(8), dpToPx(10), dpToPx(8))
                background = GradientDrawable().apply {
                    setColor(Color.parseColor("#331816"))
                    cornerRadius = dpToPx(8).toFloat()
                    setStroke(dpToPx(1), Color.parseColor("#E06553"))
                }
                setOnClickListener { cancelRecording(showToast = true) }
            }
            // Gesto horizontal estilo WhatsApp: deslizar a barra de áudio para a esquerda cancela
            var startX = 0f
            pill.setOnTouchListener { v, ev ->
                when (ev.actionMasked) {
                    MotionEvent.ACTION_DOWN -> {
                        startX = ev.rawX
                        false
                    }
                    MotionEvent.ACTION_MOVE -> {
                        val dx = ev.rawX - startX
                        if (dx < 0) v.translationX = dx.coerceAtLeast(-dpToPx(90).toFloat())
                        if (dx < -dpToPx(65)) {
                            cancelRecording(showToast = true)
                            true
                        } else {
                            false
                        }
                    }
                    MotionEvent.ACTION_UP, MotionEvent.ACTION_CANCEL -> {
                        v.translationX = 0f
                        false
                    }
                    else -> false
                }
            }
            pill.addView(cancelHint)
            pill.addView(spacerView(6))
            pill.addView(sendRecBtn)
            }
            OverlayPillMode.ACTIVE_JOB -> {
            val app = application as VabApplication
            pill.orientation = LinearLayout.VERTICAL
            val topActions = LinearLayout(this).apply {
                orientation = LinearLayout.HORIZONTAL
                gravity = Gravity.CENTER_VERTICAL
            }
            val micBtn = createPillButton("+ Falar", "#174550", "#FFFFFF", "#E07A4B") {
                startVoiceFromMenu()
            }
            val textBtn = createPillButton("+ Digitar", "#E07A4B", "#FFFFFF", null) {
                dismissActionPill(returnToStealth = false)
                showQuickTextOverlay()
            }
            val listBtn = createPillButton("Lista ($activeJobCount)", "#1A2026", "#F2F0EA", "#6BBEC9") {
                dismissActionPill(returnToStealth = false)
                showFloatingListOverlay()
            }
            topActions.addView(micBtn)
            topActions.addView(spacerView(5))
            topActions.addView(textBtn)
            topActions.addView(spacerView(5))
            topActions.addView(listBtn)

            val bottomActions = LinearLayout(this).apply {
                orientation = LinearLayout.HORIZONTAL
                gravity = Gravity.CENTER_VERTICAL
                setPadding(0, dpToPx(6), 0, 0)
            }
            val cancelJobBtn = createPillButton("Cancelar organização", "#331816", "#F29D74", "#E07A4B") {
                vibrateShort(45L)
                app.queueOrchestrator.cancelActiveOrNextJob()
                dismissActionPill(returnToStealth = true)
                Toast.makeText(this, "Cancelando organização...", Toast.LENGTH_SHORT).show()
            }
            val closeBtn = createPillButton("✕", "#12161B", "#96A0AA", "#252D36") {
                dismissActionPill(returnToStealth = true)
            }
            bottomActions.addView(cancelJobBtn)
            bottomActions.addView(spacerView(5))
            bottomActions.addView(closeBtn)

            pill.addView(topActions)
            pill.addView(bottomActions)
            }
            OverlayPillMode.IDLE -> {
            val micBtn = createPillButton("Falar", "#174550", "#FFFFFF", "#E07A4B") {
                startVoiceFromMenu()
            }
            val textBtn = createPillButton("Digitar", "#E07A4B", "#FFFFFF", null) {
                dismissActionPill(returnToStealth = false)
                showQuickTextOverlay()
            }
            val listBtn = createPillButton("Lista", "#1A2026", "#F2F0EA", "#7D4329") {
                dismissActionPill(returnToStealth = false)
                showFloatingListOverlay()
            }
            val closeBtn = createPillButton("✕", "#12161B", "#96A0AA", "#252D36") {
                dismissActionPill(returnToStealth = true)
            }
            pill.addView(micBtn)
            pill.addView(spacerView(6))
            pill.addView(textBtn)
            pill.addView(spacerView(6))
            pill.addView(listBtn)
            pill.addView(spacerView(6))
            pill.addView(closeBtn)
            }
        }

        pill.measure(
            View.MeasureSpec.makeMeasureSpec(0, View.MeasureSpec.UNSPECIFIED),
            View.MeasureSpec.makeMeasureSpec(0, View.MeasureSpec.UNSPECIFIED)
        )
        val pillW = pill.measuredWidth
        val pillH = pill.measuredHeight

        val bp = bubbleParams ?: return
        val sizePx = bp.width
        val screenW = resources.displayMetrics.widthPixels
        val expandedBuddyX = targetExpandedX(sizePx, dockedOnRight)
        val pillX = if (dockedOnRight) {
            (expandedBuddyX - pillW - dpToPx(8)).coerceAtLeast(dpToPx(8))
        } else {
            (expandedBuddyX + sizePx + dpToPx(8)).coerceAtMost(screenW - pillW - dpToPx(8))
        }
        val pillY = (bp.y + (sizePx - pillH) / 2).coerceIn(safeMinY(), safeMaxY(pillH))

        val lp = WindowManager.LayoutParams(
            WindowManager.LayoutParams.WRAP_CONTENT,
            WindowManager.LayoutParams.WRAP_CONTENT,
            WindowManager.LayoutParams.TYPE_APPLICATION_OVERLAY,
            WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE,
            PixelFormat.TRANSLUCENT
        ).apply {
            gravity = Gravity.TOP or Gravity.START
            x = pillX
            y = pillY
        }

        actionPillView = pill
        actionPillParams = lp
        windowManager.addView(pill, lp)
    }

    private fun showCancelDropZone() {
        if (cancelZoneView != null) return
        val tv = TextView(this).apply {
            text = "✕  Arraste aqui para cancelar"
            setTextColor(Color.parseColor("#B84A39"))
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 12.5f)
            typeface = Typeface.DEFAULT_BOLD
            gravity = Gravity.CENTER
            setPadding(dpToPx(18), dpToPx(11), dpToPx(18), dpToPx(11))
            background = GradientDrawable().apply {
                setColor(Color.parseColor("#F5DDD6"))
                cornerRadius = dpToPx(22).toFloat()
                setStroke(dpToPx(2), Color.parseColor("#B84A39"))
            }
            setOnClickListener { cancelRecording(showToast = true) }
        }
        val lp = WindowManager.LayoutParams(
            WindowManager.LayoutParams.WRAP_CONTENT,
            WindowManager.LayoutParams.WRAP_CONTENT,
            WindowManager.LayoutParams.TYPE_APPLICATION_OVERLAY,
            WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE,
            PixelFormat.TRANSLUCENT
        ).apply {
            gravity = Gravity.BOTTOM or Gravity.CENTER_HORIZONTAL
            y = navigationBarHeightPx() + dpToPx(26)
        }
        cancelZoneView = tv
        cancelZoneParams = lp
        runCatching { windowManager.addView(tv, lp) }
    }

    private fun updateCancelZoneVisual(hovered: Boolean) {
        val tv = cancelZoneView ?: return
        tv.text = if (hovered) "Solte para cancelar!" else "✕  Arraste aqui para cancelar"
        tv.setTextColor(if (hovered) Color.WHITE else Color.parseColor("#B84A39"))
        tv.background = GradientDrawable().apply {
            setColor(Color.parseColor(if (hovered) "#B84A39" else "#F5DDD6"))
            cornerRadius = dpToPx(22).toFloat()
            setStroke(dpToPx(2), Color.parseColor("#B84A39"))
        }
        tv.animate().scaleX(if (hovered) 1.08f else 1.0f).scaleY(if (hovered) 1.08f else 1.0f).setDuration(120L).start()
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
        val pill = actionPillView as? LinearLayout ?: return
        val btn = pill.findViewWithTag<TextView>("REC_TIMER") ?: return
        val liveText = nativeSpeech.livePartialTranscript.value
        if (nativeSpeech.isListening.value && liveText.isNotBlank()) {
            val clipped = if (liveText.length > 24) "…${liveText.takeLast(23)}" else liveText
            btn.text = "$clipped • Enviar"
            return
        }
        val elapsedSec = ((System.currentTimeMillis() - recordingStartMs) / 1000L).coerceAtLeast(0L)
        val mm = elapsedSec / 60
        val ss = elapsedSec % 60
        btn.text = String.format("%d:%02d  Enviar", mm, ss)
    }

    private fun startVoiceFromMenu() {
        val hasMic = ContextCompat.checkSelfPermission(
            this,
            Manifest.permission.RECORD_AUDIO
        ) == PackageManager.PERMISSION_GRANTED
        if (!hasMic) {
            dismissActionPill(returnToStealth = true)
            Toast.makeText(this, "Abra o VAB para conceder permissão de microfone.", Toast.LENGTH_SHORT).show()
            openMainAppFromOverlay()
            return
        }
        vibrateShort(45L)
        recordingStartMs = System.currentTimeMillis()
        val app = application as VabApplication
        lifecycleScope.launch {
            val preferNative = app.settingsRepository.getSnapshot().useNativeAndroidSpeech
            if (preferNative && nativeSpeech.isAvailable()) {
                val started = nativeSpeech.startListening(
                    onFinalTranscript = { spoken ->
                        dismissCancelDropZone()
                        dismissActionPill(returnToStealth = true)
                        app.queueOrchestrator.enqueueText(spoken)
                    },
                    onError = {
                        recorder.startRecording()
                        showActionPill()
                        showCancelDropZone()
                    }
                )
                if (started) {
                    showActionPill()
                    showCancelDropZone()
                    return@launch
                }
            }
            recorder.startRecording()
            showActionPill()
            showCancelDropZone()
        }
    }

    private fun stopRecordingAndEnqueue() {
        val app = application as VabApplication
        vibrateShort(35L)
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
        vibrateShort(45L)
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
                setColor(Color.parseColor("#0A0D10"))
                cornerRadius = dpToPx(12).toFloat()
                setStroke(dpToPx(1), Color.parseColor("#E07A4B"))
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
                setStroke(dpToPx(1), Color.parseColor("#252D36"))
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
                setColor(Color.parseColor("#174550"))
                cornerRadius = dpToPx(8).toFloat()
                setStroke(dpToPx(1), Color.parseColor("#E07A4B"))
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
                setColor(Color.parseColor("#0A0D10"))
                cornerRadius = dpToPx(12).toFloat()
                setStroke(dpToPx(1), Color.parseColor("#E07A4B"))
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

        val quickVoiceBtn = createPillButton("+ Falar", "#174550", "#FFFFFF", "#E07A4B") {
            dismissFloatingListOverlay()
            startVoiceFromMenu()
        }

        val quickTextBtn = createPillButton("+ Nota", "#E07A4B", "#FFFFFF", null) {
            dismissFloatingListOverlay()
            showQuickTextOverlay()
        }

        val openAppBtn = createPillButton("Abrir", "#1A2026", "#F2F0EA", "#6BBEC9") {
            dismissFloatingListOverlay()
            openMainAppFromOverlay()
        }

        val closeBtn = createPillButton("✕", "#12161B", "#96A0AA", "#252D36") {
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
                setTextColor(Color.parseColor("#E07A4B"))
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
                val cancelBtn = createPillButton("Cancelar", "#E07A4B", "#FFFFFF", null) {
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
                        setTextColor(Color.parseColor("#6BBEC9"))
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
                    setStroke(dpToPx(1), Color.parseColor("#252D36"))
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
            setTextColor(Color.parseColor("#6BBEC9"))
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
                        setColor(Color.parseColor("#12161B"))
                        cornerRadius = dpToPx(8).toFloat()
                        setStroke(dpToPx(1), Color.parseColor("#252D36"))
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
                    append("[${ticket.priority.name}] $secName")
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
                        setTextColor(Color.parseColor("#6BBEC9"))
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
 * Overlay do Buddy sem moldura quadrada ou círculo lateral:
 * apenas a silhueta geométrica monocromática #2B7A88 com outline branco puro #FFFFFF e kaomoji.
 */
private class BuddyBubbleOverlayView(
    context: Context,
    private val onSingleTap: () -> Unit,
    private val onLongPress: () -> Unit,
    private val onDragStart: () -> Unit,
    private val onDragDelta: (Int, Int) -> Unit,
    private val onDragEnd: () -> Unit
) : View(context) {

    private val renderer = MonoBuddyRenderer(context)
    private val monoTypeface = runCatching {
        ResourcesCompat.getFont(context, R.font.ibm_plex_mono_bold) ?: Typeface.DEFAULT_BOLD
    }.getOrElse { Typeface.DEFAULT_BOLD }

    private val badgePaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = MonoBuddyEngine.COLOR_CLAY_ORANGE
    }
    private val badgeOutlinePaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = Color.WHITE
        style = Paint.Style.STROKE
        strokeWidth = 3.5f
    }
    private val badgeTextPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = Color.WHITE
        textSize = 24f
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

    private val longPressRunnable = Runnable {
        if (!isDragging) {
            longPressTriggered = true
            onLongPress()
        }
    }

    fun triggerJiggle() {
        jiggleBurstUntilMs = System.currentTimeMillis() + 420L
        postInvalidate()
    }

    fun onDragVelocity(dx: Float, dy: Float) {
        squashAnimator?.cancel()
        val speedX = abs(dx)
        val speedY = abs(dy)
        val stretchX = ((speedX - speedY) * 0.011f).coerceIn(-0.22f, 0.26f)
        squashScaleX = 1f + stretchX
        squashScaleY = 1f - stretchX * 0.68f
        dragTiltDeg = (dx * 0.35f).coerceIn(-13f, 13f)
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
            duration = 460L
            addUpdateListener { anim ->
                val t = anim.animatedValue as Float
                val env = exp(-5.0 * t).toFloat()
                val wave = -cos(t * Math.PI * 2.5).toFloat() * strength * env
                squashScaleX = 1f + wave
                squashScaleY = 1f - wave * 0.72f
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
        val now = System.currentTimeMillis()
        val timeSec = (now - createdMs) / 1000f
        val burstActive = now < jiggleBurstUntilMs

        val angle = when {
            burstActive -> sin(now * 0.04).toFloat() * 7f
            abs(dragTiltDeg) > 0.2f -> dragTiltDeg
            currentMode == MonoShapeMode.SPIKY14 -> sin(timeSec * 3.0f) * 2.5f
            currentMode == MonoShapeMode.TERMINAL -> sin(timeSec * 4.0f) * 1.8f
            else -> 0f
        }

        val baseScale = when {
            burstActive -> 1.07f
            currentMode == MonoShapeMode.CHECKMARK -> 1.04f
            !isStealth -> 1.0f
            else -> 0.96f
        }

        canvas.save()
        canvas.rotate(angle, cx, cy)
        canvas.scale(baseScale * squashScaleX, baseScale * squashScaleY, cx, cy)

        val spike = if (currentMode == MonoShapeMode.SPIKY14) {
            (0.68f + currentAmplitude * 0.52f).coerceIn(0.60f, 1.22f)
        } else {
            1.0f
        }

        // ZERO moldura ao redor: apenas o corpo #2B7A88 + outline branco #FFFFFF flutuando
        renderer.draw(
            canvas = canvas,
            widthPx = width.toFloat(),
            heightPx = height.toFloat(),
            mode = currentMode,
            faceIndex = currentFaceIdx,
            isBlinking = currentBlinking,
            timeSec = timeSec,
            spikeFactor = spike,
            outlineFactor = 1.16f,
            drawDarkStageBg = false,
            isCompactOverlay = true
        )

        if (badgeCount > 0) {
            val bx = width * 0.72f
            val by = height * 0.24f
            val br = width * 0.125f
            canvas.drawCircle(bx, by, br, badgePaint)
            canvas.drawCircle(bx, by, br, badgeOutlinePaint)
            badgeTextPaint.textSize = br * 1.2f
            canvas.drawText(
                badgeCount.coerceAtMost(9).toString(),
                bx,
                by + (badgeTextPaint.textSize * 0.36f),
                badgeTextPaint
            )
        }

        canvas.restore()
        if (burstActive) {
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
                handler?.postDelayed(longPressRunnable, 420L)
                return true
            }
            MotionEvent.ACTION_MOVE -> {
                val totalDx = abs(event.rawX - downRawX)
                val totalDy = abs(event.rawY - downRawY)
                if (!isDragging && (totalDx > 18f || totalDy > 18f)) {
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
                } else if (!longPressTriggered && event.actionMasked == MotionEvent.ACTION_UP) {
                    onSingleTap()
                }
                return true
            }
        }
        return super.onTouchEvent(event)
    }
}
