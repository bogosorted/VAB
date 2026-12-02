package com.aragao.vab.overlay

import android.Manifest
import android.app.AlarmManager
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.os.Build
import androidx.core.app.NotificationCompat
import androidx.core.content.ContextCompat
import com.aragao.vab.MainActivity
import com.aragao.vab.R
import com.aragao.vab.core.buddy.MonoBuddyEngine
import com.aragao.vab.core.classroom.ClassroomFeed
import com.aragao.vab.core.markdown.BoardRepository
import com.aragao.vab.core.markdown.ReminderScheduleEvaluator
import com.aragao.vab.core.markdown.Ticket
import com.aragao.vab.data.classroom.ClassroomRepository
import com.aragao.vab.data.settings.SettingsRepository
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.firstOrNull
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import java.time.LocalDate
import java.time.LocalDateTime
import java.time.LocalTime
import java.time.ZoneId
import java.util.concurrent.ConcurrentHashMap

internal class VabNotificationCenter(
    private val context: Context,
    private val boardRepository: BoardRepository,
    private val classroomRepository: ClassroomRepository,
    private val settingsRepository: SettingsRepository
) {
    companion object {
        const val ALERT_CHANNEL_ID = "vab_buddy_alerts"
        const val TASK_CREATED_NORMAL_CHANNEL_ID = "vab_task_created_normal"
        const val TASK_CREATED_SILENT_CHANNEL_ID = "vab_task_created_silent"
        const val EXTRA_EDIT_SCHEDULE_TICKET_ID = "vab_edit_schedule_ticket_id"
        private const val TASK_CREATED_NOTIFICATION_ID = 1003
        private const val REMINDER_NOTIFICATION_ID = 1004
        private const val PAST_SCHEDULE_NOTIFICATION_ID = 1005
        private const val ALARM_REQUEST_CODE = 9021
        private const val PREFS_NAME = "vab_notified_reminders"
        private const val PREFS_KEY_SET = "keys"
    }

    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private val prefs by lazy { context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE) }
    private val notifiedKeys = ConcurrentHashMap.newKeySet<String>()

    init {
        notifiedKeys.addAll(prefs.getStringSet(PREFS_KEY_SET, emptySet()).orEmpty())
        ensureChannels()
    }

    fun ensureChannels() {
        val nm = context.getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager
        nm.createNotificationChannel(
            NotificationChannel(
                ALERT_CHANNEL_ID,
                "Avisos e prazos do VAB",
                NotificationManager.IMPORTANCE_DEFAULT
            ).apply {
                description = "Lembretes de tarefas e entregas do Google Classroom."
            }
        )
        nm.createNotificationChannel(
            NotificationChannel(
                TASK_CREATED_NORMAL_CHANNEL_ID,
                "Tarefa criada (com alerta)",
                NotificationManager.IMPORTANCE_DEFAULT
            ).apply {
                description = "Avisa com som/alerta quando o VAB termina de criar ou atualizar uma tarefa."
            }
        )
        nm.createNotificationChannel(
            NotificationChannel(
                TASK_CREATED_SILENT_CHANNEL_ID,
                "Tarefa criada (silencioso)",
                NotificationManager.IMPORTANCE_LOW
            ).apply {
                description = "Avisa silenciosamente quando o VAB termina de criar ou atualizar uma tarefa."
                setSound(null, null)
                enableVibration(false)
            }
        )
    }

    private fun canPostNotifications(): Boolean {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.TIRAMISU) return true
        return ContextCompat.checkSelfPermission(
            context,
            Manifest.permission.POST_NOTIFICATIONS
        ) == PackageManager.PERMISSION_GRANTED
    }

    fun notifyTaskProcessed(title: String, detail: String, silent: Boolean) {
        if (!canPostNotifications()) return
        ensureChannels()
        val nm = context.getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager
        val openIntent = PendingIntent.getActivity(
            context,
            2,
            Intent(context, MainActivity::class.java),
            PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT
        )
        val channelId = if (silent) TASK_CREATED_SILENT_CHANNEL_ID else TASK_CREATED_NORMAL_CHANNEL_ID
        val notif = NotificationCompat.Builder(context, channelId)
            .setContentTitle(title)
            .setContentText(detail)
            .setStyle(NotificationCompat.BigTextStyle().bigText(detail))
            .setSmallIcon(R.drawable.ic_vab_notification)
            .setColor(MonoBuddyEngine.COLOR_DEEP_CYAN)
            .setContentIntent(openIntent)
            .setSilent(silent)
            .setAutoCancel(true)
            .build()
        nm.notify(TASK_CREATED_NOTIFICATION_ID, notif)
    }

    fun notifyPastScheduleConfirmation(ticket: Ticket) {
        if (!canPostNotifications()) return
        ensureChannels()
        val nm = context.getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager
        val editIntent = Intent(context, MainActivity::class.java).apply {
            putExtra(EXTRA_EDIT_SCHEDULE_TICKET_ID, ticket.id)
            addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_SINGLE_TOP or Intent.FLAG_ACTIVITY_CLEAR_TOP)
        }
        val editPending = PendingIntent.getActivity(
            context,
            (ticket.id.hashCode() and 0x7FFF) + 4000,
            editIntent,
            PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT
        )
        val whenText = listOfNotNull(ticket.deadline, ticket.time).joinToString(" às ")
        val body = "\"${ticket.title}\" ficou para $whenText. É isso mesmo? Toque para editar."
        val notif = NotificationCompat.Builder(context, ALERT_CHANNEL_ID)
            .setContentTitle("Horário já passou — é isso mesmo?")
            .setContentText(body)
            .setStyle(NotificationCompat.BigTextStyle().bigText(body))
            .setSmallIcon(R.drawable.ic_vab_notification)
            .setColor(MonoBuddyEngine.COLOR_DEEP_CYAN)
            .setContentIntent(editPending)
            .addAction(0, "Editar horário", editPending)
            .setAutoCancel(true)
            .build()
        nm.notify(PAST_SCHEDULE_NOTIFICATION_ID + (ticket.id.hashCode() and 0xFF), notif)
    }

    fun startBackgroundReminderLoop() {
        scope.launch {
            while (isActive) {
                checkAndFireDueRemindersNow()
                delay(15_000L)
            }
        }
    }

    fun scheduleNextAlarmAsync() {
        scope.launch {
            val feed = runCatching { classroomRepository.data.firstOrNull()?.feed }.getOrNull()
            val settings = runCatching { settingsRepository.getSnapshot() }.getOrNull()
            scheduleNextAlarm(
                classroomFeed = feed,
                preferredDays = settings?.preferredReminderDays.orEmpty(),
                preferredTimes = settings?.preferredReminderTimes.orEmpty()
            )
        }
    }

    suspend fun checkAndFireDueRemindersNow() {
        val nowMs = System.currentTimeMillis()
        val zone = ZoneId.systemDefault()
        val today = LocalDate.now()
        val settings = runCatching { settingsRepository.getSnapshot() }.getOrNull()
        val preferredDays = settings?.preferredReminderDays.orEmpty()
        val preferredTimes = settings?.preferredReminderTimes.orEmpty()
        val defaultSlotTime = preferredTimes.firstOrNull()
            ?.let { runCatching { LocalTime.parse(it) }.getOrNull() }
            ?: LocalTime.of(9, 0)

        val openTickets = boardRepository.board.value.openTicketsWithSection()
        val ticketTriggers = ReminderScheduleEvaluator.evaluateDueReminders(
            openTickets = openTickets,
            nowMs = nowMs,
            today = today,
            zone = zone,
            alreadyNotifiedKeys = notifiedKeys,
            defaultReminderTime = defaultSlotTime
        )
        val preferredSlotTriggers = ReminderScheduleEvaluator.evaluatePreferredSlotReminders(
            openTickets = openTickets,
            nowMs = nowMs,
            today = today,
            zone = zone,
            preferredDays = preferredDays,
            preferredTimes = preferredTimes,
            alreadyNotifiedKeys = notifiedKeys
        )
        val classroomFeed = runCatching { classroomRepository.data.firstOrNull()?.feed }.getOrNull()
        val classroomTriggers = ReminderScheduleEvaluator.evaluateDueClassroomReminders(
            feed = classroomFeed,
            nowMs = nowMs,
            zone = zone,
            alreadyNotifiedKeys = notifiedKeys
        )
        val triggers = ticketTriggers + preferredSlotTriggers + classroomTriggers

        if (triggers.isNotEmpty() && canPostNotifications()) {
            ensureChannels()
            val nm = context.getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager
            val openIntent = PendingIntent.getActivity(
                context,
                3,
                Intent(context, MainActivity::class.java),
                PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT
            )
            var changed = false
            for (trig in triggers) {
                if (notifiedKeys.add(trig.scheduleKey)) {
                    changed = true
                    val notif = NotificationCompat.Builder(context, ALERT_CHANNEL_ID)
                        .setContentTitle(trig.title)
                        .setContentText(trig.body)
                        .setSmallIcon(R.drawable.ic_vab_notification)
                        .setColor(MonoBuddyEngine.COLOR_DEEP_CYAN)
                        .setContentIntent(openIntent)
                        .setAutoCancel(true)
                        .build()
                    val notifId = REMINDER_NOTIFICATION_ID + (((trig.scheduleKey.hashCode() + trig.notificationIdSalt) and 0x7FF))
                    nm.notify(notifId, notif)
                }
            }
            if (changed) {
                val trimmed = notifiedKeys.toList().takeLast(250).toSet()
                prefs.edit().putStringSet(PREFS_KEY_SET, trimmed).apply()
            }
        }
        scheduleNextAlarm(classroomFeed, preferredDays, preferredTimes)
    }

    private fun scheduleNextAlarm(
        classroomFeed: ClassroomFeed?,
        preferredDays: Set<Int> = emptySet(),
        preferredTimes: List<String> = emptyList()
    ) {
        val nowMs = System.currentTimeMillis()
        val zone = ZoneId.systemDefault()
        val today = LocalDate.now()
        val defaultSlotTime = preferredTimes.firstOrNull()
            ?.let { runCatching { LocalTime.parse(it) }.getOrNull() }
            ?: LocalTime.of(9, 0)
        val upcomingTimes = mutableListOf<Long>()

        val openTickets = boardRepository.board.value.openTicketsWithSection()
        for ((_, ticket) in openTickets) {
            if (ticket.deadline == null && ticket.time == null) continue
            val eventDate = ticket.deadline?.let { runCatching { LocalDate.parse(it) }.getOrNull() } ?: today
            val eventTime = ticket.time?.let { runCatching { LocalTime.parse(it) }.getOrNull() } ?: defaultSlotTime
            val eventMs = LocalDateTime.of(eventDate, eventTime).atZone(zone).toInstant().toEpochMilli()
            if (ticket.reminderHours > 0) {
                val preMs = eventMs - ticket.reminderHours * 60_000L
                if (preMs > nowMs) upcomingTimes.add(preMs)
            }
            if (eventMs > nowMs) upcomingTimes.add(eventMs)
        }

        if (openTickets.isNotEmpty() && preferredTimes.isNotEmpty()) {
            val activeDays = if (preferredDays.isEmpty()) (1..7).toSet() else preferredDays
            for (dayOffset in 0L..7L) {
                val candidateDate = today.plusDays(dayOffset)
                if (candidateDate.dayOfWeek.value !in activeDays) continue
                for (rawTime in preferredTimes) {
                    val t = runCatching { LocalTime.parse(rawTime) }.getOrNull() ?: continue
                    val ms = LocalDateTime.of(candidateDate, t).atZone(zone).toInstant().toEpochMilli()
                    if (ms > nowMs) upcomingTimes.add(ms)
                }
            }
        }

        classroomFeed?.assignments.orEmpty()
            .filter { !it.submitted && it.dueEpochSeconds != null }
            .forEach { assignment ->
                val dueMs = assignment.dueEpochSeconds!! * 1000L
                listOf(dueMs - 24 * 3600_000L, dueMs - 3600_000L, dueMs)
                    .filter { it > nowMs }
                    .forEach(upcomingTimes::add)
            }

        val alarmManager = context.getSystemService(Context.ALARM_SERVICE) as? AlarmManager ?: return
        val pending = PendingIntent.getBroadcast(
            context,
            ALARM_REQUEST_CODE,
            Intent(context, VabReminderReceiver::class.java),
            PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT
        )
        val nextAt = upcomingTimes.minOrNull()
        if (nextAt == null) {
            alarmManager.cancel(pending)
            return
        }
        val triggerAt = maxOf(nextAt, nowMs + 5_000L)
        runCatching {
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S && !alarmManager.canScheduleExactAlarms()) {
                alarmManager.setAndAllowWhileIdle(AlarmManager.RTC_WAKEUP, triggerAt, pending)
            } else {
                alarmManager.setExactAndAllowWhileIdle(AlarmManager.RTC_WAKEUP, triggerAt, pending)
            }
        }.onFailure {
            runCatching {
                alarmManager.setAndAllowWhileIdle(AlarmManager.RTC_WAKEUP, triggerAt, pending)
            }
        }
    }
}
