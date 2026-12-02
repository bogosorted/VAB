package com.aragao.vab.core.ai

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Service
import android.content.Context
import android.content.Intent
import android.content.pm.ServiceInfo
import android.os.Build
import android.os.IBinder
import androidx.core.app.NotificationCompat
import androidx.core.content.ContextCompat
import com.aragao.vab.MainActivity
import com.aragao.vab.R
import com.aragao.vab.VabApplication
import com.aragao.vab.core.buddy.MonoBuddyEngine
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch
import java.io.File
import java.io.FileOutputStream
import java.io.IOException
import java.net.HttpURLConnection
import java.net.URL
import java.util.Locale
import java.util.concurrent.atomic.AtomicBoolean

enum class ModelDownloadStatus {
    IDLE,
    DOWNLOADING,
    COMPLETED,
    CANCELLED,
    ERROR
}

data class ModelDownloadState(
    val status: ModelDownloadStatus = ModelDownloadStatus.IDLE,
    val modelName: String = ModelManager.DEFAULT_QWEN_DISPLAY_NAME,
    val progressPercent: Int = 0,
    val downloadedBytes: Long = 0L,
    val totalBytes: Long = ModelManager.DEFAULT_QWEN_EXPECTED_BYTES,
    val speedBytesPerSec: Long = 0L,
    val errorMessage: String? = null
) {
    val isDownloading: Boolean
        get() = status == ModelDownloadStatus.DOWNLOADING

    fun formattedProgress(): String {
        val dl = formatBytes(downloadedBytes)
        val tot = if (totalBytes > 0L) formatBytes(totalBytes) else "~1,03 GB"
        return "$dl / $tot"
    }

    fun formattedSpeed(): String =
        if (speedBytesPerSec > 0L) "${formatBytes(speedBytesPerSec)}/s" else ""

    companion object {
        fun formatBytes(bytes: Long): String {
            val safe = bytes.coerceAtLeast(0L)
            val gb = 1024.0 * 1024.0 * 1024.0
            val mb = 1024.0 * 1024.0
            return when {
                safe >= gb -> String.format(Locale("pt", "BR"), "%.2f GB", safe / gb)
                safe >= mb -> String.format(Locale("pt", "BR"), "%.0f MB", safe / mb)
                safe >= 1024L -> String.format(Locale("pt", "BR"), "%.0f KB", safe / 1024.0)
                else -> "$safe B"
            }
        }
    }
}

object ModelDownloadCoordinator {
    private val _state = MutableStateFlow(ModelDownloadState())
    val state: StateFlow<ModelDownloadState> = _state.asStateFlow()
    internal val cancelRequested = AtomicBoolean(false)

    internal fun updateState(transform: (ModelDownloadState) -> ModelDownloadState) {
        _state.value = transform(_state.value)
    }

    fun syncInstalledState(installed: Boolean, sizeBytes: Long = ModelManager.DEFAULT_QWEN_EXPECTED_BYTES) {
        val current = _state.value
        if (current.isDownloading) return
        if (installed) {
            _state.value = ModelDownloadState(
                status = ModelDownloadStatus.COMPLETED,
                progressPercent = 100,
                downloadedBytes = sizeBytes,
                totalBytes = sizeBytes
            )
        } else if (current.status == ModelDownloadStatus.COMPLETED) {
            _state.value = ModelDownloadState(status = ModelDownloadStatus.IDLE)
        }
    }

    fun startRecommendedDownload(context: Context) {
        if (_state.value.isDownloading) return
        cancelRequested.set(false)
        val intent = Intent(context, ModelDownloadService::class.java).apply {
            action = ModelDownloadService.ACTION_START
        }
        runCatching {
            ContextCompat.startForegroundService(context, intent)
        }.onFailure {
            runCatching { context.startService(intent) }
        }
    }

    fun cancelDownload(context: Context) {
        cancelRequested.set(true)
        val intent = Intent(context, ModelDownloadService::class.java).apply {
            action = ModelDownloadService.ACTION_CANCEL
        }
        runCatching { context.startService(intent) }
    }
}

class ModelDownloadService : Service() {

    companion object {
        const val ACTION_START = "com.aragao.vab.action.START_MODEL_DOWNLOAD"
        const val ACTION_CANCEL = "com.aragao.vab.action.CANCEL_MODEL_DOWNLOAD"
        const val CHANNEL_ID = "vab_model_download"
        private const val PROGRESS_NOTIFICATION_ID = 1042
        private const val DONE_NOTIFICATION_ID = 1043
        private const val MAX_REDIRECTS = 8
        private const val MIN_VALID_BYTES = 100_000_000L
    }

    private val serviceScope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private var activeJob: Job? = null

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        when (intent?.action) {
            ACTION_CANCEL -> {
                ModelDownloadCoordinator.cancelRequested.set(true)
                activeJob?.cancel()
                ModelDownloadCoordinator.updateState {
                    it.copy(
                        status = ModelDownloadStatus.CANCELLED,
                        speedBytesPerSec = 0L,
                        errorMessage = null
                    )
                }
                stopForeground(STOP_FOREGROUND_REMOVE)
                stopSelf()
                return START_NOT_STICKY
            }
            ACTION_START, null -> {
                ensureChannel()
                if (activeJob?.isActive == true) {
                    return START_NOT_STICKY
                }
                val initialNotif = buildProgressNotification(
                    percent = ModelDownloadCoordinator.state.value.progressPercent,
                    subtitle = "Conectando ao servidor..."
                )
                startForegroundCompat(initialNotif)
                ModelDownloadCoordinator.cancelRequested.set(false)
                activeJob = serviceScope.launch {
                    runDownloadLoop()
                }
            }
        }
        return START_NOT_STICKY
    }

    override fun onDestroy() {
        activeJob?.cancel()
        serviceScope.cancel()
        super.onDestroy()
    }

    private fun startForegroundCompat(notification: Notification) {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
            startForeground(
                PROGRESS_NOTIFICATION_ID,
                notification,
                ServiceInfo.FOREGROUND_SERVICE_TYPE_DATA_SYNC
            )
        } else {
            startForeground(PROGRESS_NOTIFICATION_ID, notification)
        }
    }

    private fun ensureChannel() {
        val nm = getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager
        nm.createNotificationChannel(
            NotificationChannel(
                CHANNEL_ID,
                "Download da IA offline",
                NotificationManager.IMPORTANCE_LOW
            ).apply {
                description = "Mostra o progresso em porcentagem do download do modelo local Qwen3 1.7B."
                setSound(null, null)
                enableVibration(false)
            }
        )
    }

    private fun openPendingIntent(): PendingIntent = PendingIntent.getActivity(
        this,
        42,
        Intent(this, MainActivity::class.java).apply {
            flags = Intent.FLAG_ACTIVITY_SINGLE_TOP or Intent.FLAG_ACTIVITY_CLEAR_TOP
        },
        PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT
    )

    private fun cancelPendingIntent(): PendingIntent = PendingIntent.getService(
        this,
        43,
        Intent(this, ModelDownloadService::class.java).apply { action = ACTION_CANCEL },
        PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT
    )

    private fun buildProgressNotification(percent: Int, subtitle: String): Notification {
        val clamped = percent.coerceIn(0, 100)
        return NotificationCompat.Builder(this, CHANNEL_ID)
            .setSmallIcon(R.drawable.ic_vab_notification)
            .setColor(MonoBuddyEngine.COLOR_DEEP_CYAN)
            .setContentTitle("Baixando IA offline • $clamped%")
            .setContentText(subtitle)
            .setSubText("Qwen3 1.7B (Q4)")
            .setOngoing(true)
            .setOnlyAlertOnce(true)
            .setProgress(100, clamped, clamped == 0 && subtitle.startsWith("Conectando"))
            .setContentIntent(openPendingIntent())
            .addAction(0, "Cancelar", cancelPendingIntent())
            .build()
    }

    private fun postCompletionNotification(title: String, body: String) {
        val nm = getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager
        val notif = NotificationCompat.Builder(this, CHANNEL_ID)
            .setSmallIcon(R.drawable.ic_vab_notification)
            .setColor(MonoBuddyEngine.COLOR_DEEP_CYAN)
            .setContentTitle(title)
            .setContentText(body)
            .setAutoCancel(true)
            .setContentIntent(openPendingIntent())
            .build()
        runCatching { nm.notify(DONE_NOTIFICATION_ID, notif) }
    }

    private fun updateNotification(percent: Int, subtitle: String) {
        val nm = getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager
        runCatching {
            nm.notify(PROGRESS_NOTIFICATION_ID, buildProgressNotification(percent, subtitle))
        }
    }

    private suspend fun runDownloadLoop() {
        val modelsDir = File(filesDir, "models").apply { mkdirs() }
        val finalFile = File(modelsDir, ModelManager.DEFAULT_QWEN_FILENAME)
        val partFile = File(modelsDir, "${ModelManager.DEFAULT_QWEN_FILENAME}.part")

        if (finalFile.isFile && finalFile.length() >= MIN_VALID_BYTES) {
            ModelDownloadCoordinator.syncInstalledState(true, finalFile.length())
            (application as? VabApplication)?.onOfflineModelReady(finalFile)
            stopForeground(STOP_FOREGROUND_REMOVE)
            stopSelf()
            return
        }

        val existingPartBytes = if (partFile.isFile) partFile.length() else 0L
        ModelDownloadCoordinator.updateState {
            it.copy(
                status = ModelDownloadStatus.DOWNLOADING,
                downloadedBytes = existingPartBytes,
                totalBytes = ModelManager.DEFAULT_QWEN_EXPECTED_BYTES,
                progressPercent = ((existingPartBytes * 100L) / ModelManager.DEFAULT_QWEN_EXPECTED_BYTES)
                    .toInt().coerceIn(0, 99),
                speedBytesPerSec = 0L,
                errorMessage = null
            )
        }

        var conn: HttpURLConnection? = null
        try {
            val (openedConn, resumeOffset) = openWithRedirects(
                initialUrl = ModelManager.DEFAULT_QWEN_DOWNLOAD_URL,
                resumeFromBytes = existingPartBytes
            )
            conn = openedConn
            val code = conn.responseCode
            val isPartial = code == HttpURLConnection.HTTP_PARTIAL && resumeOffset > 0L
            if (code != HttpURLConnection.HTTP_OK && !isPartial) {
                throw IOException("Servidor retornou HTTP $code")
            }

            val contentLength = conn.contentLengthLong
            val totalBytes = when {
                isPartial && contentLength > 0L -> resumeOffset + contentLength
                !isPartial && contentLength > 0L -> contentLength
                else -> ModelManager.DEFAULT_QWEN_EXPECTED_BYTES
            }
            var downloaded = if (isPartial) resumeOffset else 0L
            val append = isPartial

            ModelDownloadCoordinator.updateState {
                it.copy(
                    status = ModelDownloadStatus.DOWNLOADING,
                    downloadedBytes = downloaded,
                    totalBytes = totalBytes,
                    progressPercent = ((downloaded * 100L) / totalBytes.coerceAtLeast(1L)).toInt().coerceIn(0, 99),
                    errorMessage = null
                )
            }

            var lastNotifTimeMs = 0L
            var lastNotifPercent = -1
            var speedWindowStartMs = System.currentTimeMillis()
            var speedWindowBytes = 0L
            var currentSpeed = 0L

            conn.inputStream.use { input ->
                FileOutputStream(partFile, append).use { output ->
                    val buffer = ByteArray(128 * 1024)
                    while (true) {
                        if (ModelDownloadCoordinator.cancelRequested.get()) {
                            throw InterruptedException("Download cancelado")
                        }
                        val read = input.read(buffer)
                        if (read < 0) break
                        if (read == 0) continue

                        output.write(buffer, 0, read)
                        downloaded += read
                        speedWindowBytes += read

                        val nowMs = System.currentTimeMillis()
                        val elapsedMs = nowMs - speedWindowStartMs
                        if (elapsedMs >= 900L) {
                            currentSpeed = (speedWindowBytes * 1000L) / elapsedMs.coerceAtLeast(1L)
                            speedWindowStartMs = nowMs
                            speedWindowBytes = 0L
                        }

                        val percent = ((downloaded * 100L) / totalBytes.coerceAtLeast(1L)).toInt().coerceIn(0, 99)
                        if (percent != lastNotifPercent || nowMs - lastNotifTimeMs >= 650L) {
                            lastNotifPercent = percent
                            lastNotifTimeMs = nowMs
                            val nextState = ModelDownloadState(
                                status = ModelDownloadStatus.DOWNLOADING,
                                progressPercent = percent,
                                downloadedBytes = downloaded,
                                totalBytes = totalBytes,
                                speedBytesPerSec = currentSpeed
                            )
                            ModelDownloadCoordinator.updateState { nextState }
                            val speedSuffix = nextState.formattedSpeed().takeIf { it.isNotBlank() }?.let { " • $it" }.orEmpty()
                            updateNotification(
                                percent = percent,
                                subtitle = "${nextState.formattedProgress()}$speedSuffix"
                            )
                        }
                    }
                    output.flush()
                }
            }

            if (ModelDownloadCoordinator.cancelRequested.get()) {
                ModelDownloadCoordinator.updateState {
                    it.copy(status = ModelDownloadStatus.CANCELLED, speedBytesPerSec = 0L)
                }
                stopForeground(STOP_FOREGROUND_REMOVE)
                stopSelf()
                return
            }

            if (!partFile.exists() || partFile.length() < MIN_VALID_BYTES) {
                throw IOException("Arquivo baixado incompleto (${partFile.length()} bytes).")
            }

            if (finalFile.exists()) {
                finalFile.delete()
            }
            if (!partFile.renameTo(finalFile)) {
                partFile.copyTo(finalFile, overwrite = true)
                partFile.delete()
            }

            // Limpa eventuais restos do modelo 3B antigo para economizar ~1,6 GB no aparelho
            runCatching { File(modelsDir, ModelManager.LEGACY_QWEN_3B_FILENAME).delete() }
            runCatching { File(modelsDir, "${ModelManager.LEGACY_QWEN_3B_FILENAME}.part").delete() }

            val finalSize = finalFile.length()
            ModelDownloadCoordinator.updateState {
                ModelDownloadState(
                    status = ModelDownloadStatus.COMPLETED,
                    progressPercent = 100,
                    downloadedBytes = finalSize,
                    totalBytes = finalSize,
                    speedBytesPerSec = 0L
                )
            }

            (application as? VabApplication)?.onOfflineModelReady(finalFile)
            stopForeground(STOP_FOREGROUND_REMOVE)
            postCompletionNotification(
                title = "IA offline Qwen3 1.7B pronta!",
                body = "Suas tarefas agora são organizadas 100% offline com raciocínio completo."
            )
            stopSelf()
        } catch (_: InterruptedException) {
            ModelDownloadCoordinator.updateState {
                it.copy(status = ModelDownloadStatus.CANCELLED, speedBytesPerSec = 0L, errorMessage = null)
            }
            stopForeground(STOP_FOREGROUND_REMOVE)
            stopSelf()
        } catch (t: Throwable) {
            if (ModelDownloadCoordinator.cancelRequested.get()) {
                ModelDownloadCoordinator.updateState {
                    it.copy(status = ModelDownloadStatus.CANCELLED, speedBytesPerSec = 0L, errorMessage = null)
                }
            } else {
                val msg = t.message?.take(140) ?: "Falha na conexão ao baixar o modelo."
                ModelDownloadCoordinator.updateState {
                    it.copy(
                        status = ModelDownloadStatus.ERROR,
                        speedBytesPerSec = 0L,
                        errorMessage = msg
                    )
                }
                postCompletionNotification(
                    title = "Download da IA pausado",
                    body = "Toque no VAB para continuar de onde parou ($msg)"
                )
            }
            stopForeground(STOP_FOREGROUND_REMOVE)
            stopSelf()
        } finally {
            runCatching { conn?.disconnect() }
        }
    }

    private fun openWithRedirects(
        initialUrl: String,
        resumeFromBytes: Long
    ): Pair<HttpURLConnection, Long> {
        var currentUrl = initialUrl
        var redirects = 0
        while (redirects <= MAX_REDIRECTS) {
            val conn = (URL(currentUrl).openConnection() as HttpURLConnection).apply {
                instanceFollowRedirects = false
                requestMethod = "GET"
                connectTimeout = 20_000
                readTimeout = 45_000
                setRequestProperty("User-Agent", "VAB-Android/1.0")
                if (resumeFromBytes > 0L) {
                    setRequestProperty("Range", "bytes=$resumeFromBytes-")
                }
            }
            val code = conn.responseCode
            if (code in listOf(
                    HttpURLConnection.HTTP_MOVED_PERM,
                    HttpURLConnection.HTTP_MOVED_TEMP,
                    HttpURLConnection.HTTP_SEE_OTHER,
                    307,
                    308
                )
            ) {
                val location = conn.getHeaderField("Location")
                    ?: throw IOException("Redirecionamento sem cabeçalho Location")
                val resolved = URL(URL(currentUrl), location).toString()
                conn.disconnect()
                currentUrl = resolved
                redirects++
                continue
            }
            // Se o arquivo parcial já passou do tamanho real (HTTP 416), reinicia limpo
            if (code == 416 && resumeFromBytes > 0L) {
                conn.disconnect()
                return openWithRedirects(initialUrl, 0L)
            }
            return conn to resumeFromBytes
        }
        throw IOException("Muitos redirecionamentos ao baixar modelo")
    }
}
