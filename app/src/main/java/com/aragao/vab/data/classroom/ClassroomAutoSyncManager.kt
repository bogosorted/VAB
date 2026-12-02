package com.aragao.vab.data.classroom

import android.accounts.Account
import android.app.AlarmManager
import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import android.os.Build
import com.aragao.vab.core.classroom.ClassroomFeed
import com.aragao.vab.data.settings.SettingsRepository
import com.aragao.vab.overlay.VabReminderReceiver
import com.google.android.gms.auth.api.identity.AuthorizationRequest
import com.google.android.gms.auth.api.identity.Identity
import com.google.android.gms.common.api.Scope
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.firstOrNull
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.tasks.await

object ClassroomAutoSyncPolicy {
    val OPTIONS_MINUTES: List<Int> = listOf(0, 30, 60, 180, 360)

    fun shouldSyncNow(lastSyncedAtMs: Long, intervalMinutes: Int, nowMs: Long): Boolean {
        if (intervalMinutes <= 0) return false
        val intervalMs = intervalMinutes * 60_000L
        return (nowMs - lastSyncedAtMs) >= intervalMs
    }

    fun nextSyncEpochMs(lastSyncedAtMs: Long, intervalMinutes: Int, nowMs: Long): Long? {
        if (intervalMinutes <= 0) return null
        val intervalMs = intervalMinutes * 60_000L
        val target = if (lastSyncedAtMs > 0L) lastSyncedAtMs + intervalMs else nowMs + intervalMs
        return maxOf(nowMs + 60_000L, target)
    }

    fun formatIntervalLabel(minutes: Int): String = when {
        minutes <= 0 -> "Manual"
        minutes < 60 -> "$minutes min"
        minutes % 60 == 0 -> "${minutes / 60}h"
        else -> "${minutes / 60}h${minutes % 60}m"
    }
}

internal class ClassroomAutoSyncManager(
    private val context: Context,
    private val settingsRepository: SettingsRepository,
    private val classroomRepository: ClassroomRepository,
    private val onFeedSynced: suspend (ClassroomFeed) -> Unit
) {
    companion object {
        const val ACTION_CLASSROOM_AUTO_SYNC = "com.aragao.vab.ACTION_CLASSROOM_AUTO_SYNC"
        private const val SYNC_ALARM_REQUEST_CODE = 9033
        private val SCOPES = listOf(
            Scope("https://www.googleapis.com/auth/classroom.courses.readonly"),
            Scope("https://www.googleapis.com/auth/classroom.coursework.me.readonly"),
            Scope("https://www.googleapis.com/auth/classroom.profile.emails")
        )
    }

    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private val syncMutex = Mutex()
    private val api = ClassroomApi()

    fun start() {
        scope.launch {
            settingsRepository.settingsFlow
                .map { it.classroomAutoSyncMinutes }
                .distinctUntilChanged()
                .collect { interval ->
                    if (interval > 0) {
                        syncIfDue()
                    } else {
                        cancelAlarm()
                    }
                }
        }
        scope.launch {
            while (isActive) {
                delay(60_000L)
                syncIfDue()
            }
        }
    }

    fun scheduleNextAlarmAsync() {
        scope.launch {
            val interval = runCatching { settingsRepository.getSnapshot().classroomAutoSyncMinutes }.getOrDefault(0)
            val lastSync = runCatching { classroomRepository.data.firstOrNull()?.feed?.syncedAtMillis }.getOrNull() ?: 0L
            scheduleAlarm(lastSync, interval)
        }
    }

    suspend fun syncIfDue(force: Boolean = false): Boolean = syncMutex.withLock {
        val interval = runCatching { settingsRepository.getSnapshot().classroomAutoSyncMinutes }.getOrDefault(0)
        if (!force && interval <= 0) {
            cancelAlarm()
            return false
        }
        val feed = runCatching { classroomRepository.data.firstOrNull()?.feed }.getOrNull() ?: run {
            cancelAlarm()
            return false
        }
        val email = feed.account.email.takeIf { it.contains("@") } ?: return false
        val nowMs = System.currentTimeMillis()
        if (!force && !ClassroomAutoSyncPolicy.shouldSyncNow(feed.syncedAtMillis, interval, nowMs)) {
            scheduleAlarm(feed.syncedAtMillis, interval)
            return false
        }

        return try {
            val request = AuthorizationRequest.builder()
                .setRequestedScopes(SCOPES)
                .setAccount(Account(email, "com.google"))
                .build()
            val authResult = Identity.getAuthorizationClient(context).authorize(request).await()
            val token = if (!authResult.hasResolution()) authResult.accessToken else null
            if (token.isNullOrBlank()) {
                scheduleAlarm(nowMs, interval)
                false
            } else {
                val fresh = api.loadFeed(token, email)
                classroomRepository.saveFeed(fresh)
                onFeedSynced(fresh)
                scheduleAlarm(fresh.syncedAtMillis, interval)
                true
            }
        } catch (cancelled: CancellationException) {
            throw cancelled
        } catch (_: Exception) {
            scheduleAlarm(nowMs, interval)
            false
        }
    }

    private fun scheduleAlarm(lastSyncedAtMs: Long, intervalMinutes: Int) {
        val alarmManager = context.getSystemService(Context.ALARM_SERVICE) as? AlarmManager ?: return
        val pending = pendingIntent()
        val nextAt = ClassroomAutoSyncPolicy.nextSyncEpochMs(
            lastSyncedAtMs = lastSyncedAtMs,
            intervalMinutes = intervalMinutes,
            nowMs = System.currentTimeMillis()
        )
        if (nextAt == null) {
            alarmManager.cancel(pending)
            return
        }
        runCatching {
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S && !alarmManager.canScheduleExactAlarms()) {
                alarmManager.setAndAllowWhileIdle(AlarmManager.RTC_WAKEUP, nextAt, pending)
            } else {
                alarmManager.setAndAllowWhileIdle(AlarmManager.RTC_WAKEUP, nextAt, pending)
            }
        }
    }

    private fun cancelAlarm() {
        val alarmManager = context.getSystemService(Context.ALARM_SERVICE) as? AlarmManager ?: return
        alarmManager.cancel(pendingIntent())
    }

    private fun pendingIntent(): PendingIntent {
        val intent = Intent(context, VabReminderReceiver::class.java).apply {
            action = ACTION_CLASSROOM_AUTO_SYNC
        }
        return PendingIntent.getBroadcast(
            context,
            SYNC_ALARM_REQUEST_CODE,
            intent,
            PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT
        )
    }
}
