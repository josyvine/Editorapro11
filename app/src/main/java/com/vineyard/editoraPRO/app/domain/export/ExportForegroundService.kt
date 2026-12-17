package com.vineyard.editoraPRO.app.domain.export

import android.Manifest
import android.annotation.SuppressLint
import android.app.Notification
import android.app.PendingIntent
import android.app.Service
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.content.pm.ServiceInfo
import android.os.Build
import android.os.IBinder
import android.os.PowerManager
import android.os.SystemClock
import androidx.core.app.NotificationCompat
import androidx.core.app.NotificationManagerCompat
import androidx.core.content.ContextCompat
import com.vineyard.editoraPRO.app.EditoraApp
import com.vineyard.editoraPRO.app.MainActivity
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlin.math.abs
import kotlin.math.roundToInt

/**
 * Background Foreground Service keeping video export, still image export, and smooth
 * preview proxy generation running reliably while minimized or switching apps.
 * Displays live frame/ETA progress notifications with a direct Stop action and holds
 * a PARTIAL_WAKE_LOCK during active rendering to prevent device deep sleep.
 */
class ExportForegroundService : Service() {

    private val serviceScope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
    private var collectorJob: Job? = null
    private var wakeLock: PowerManager.WakeLock? = null
    private var lastNotificationUpdateMs: Long = 0L
    private var lastNotifiedProgressPct: Int = -1
    private var sawRunningState: Boolean = false

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        val action = intent?.action
        val app = application as? EditoraApp
        val coordinator = app?.exportCoordinator

        if (action == ACTION_STOP) {
            coordinator?.cancelActiveTask("Export stopped from notification.")
            stopForegroundAndSelf()
            return START_NOT_STICKY
        }

        val initialTitle = intent?.getStringExtra(EXTRA_TITLE)
            ?.takeIf { it.isNotBlank() }
            ?: coordinator?.state?.value?.title?.takeIf { it.isNotBlank() }
            ?: "editoraPRO Processing"

        val initialState = coordinator?.state?.value ?: ExportCoordinatorState(
            isRunning = true,
            title = initialTitle,
            statusText = "Preparing background task..."
        )

        acquireWakeLock()
        val initialNotification = buildProgressNotification(initialState)
        promoteToForeground(initialNotification)

        if (collectorJob == null && coordinator != null) {
            collectorJob = serviceScope.launch {
                coordinator.state.collectLatest { st ->
                    if (st.isRunning) {
                        sawRunningState = true
                        val now = SystemClock.elapsedRealtime()
                        val pct = (st.progress * 100f).roundToInt().coerceIn(0, 100)
                        val isMilestone = pct == 0 || pct == 100 || abs(pct - lastNotifiedProgressPct) >= 5
                        val isThrottledInterval = (now - lastNotificationUpdateMs) >= 500L
                        val shouldUpdate = isMilestone || isThrottledInterval

                        if (shouldUpdate) {
                            lastNotificationUpdateMs = now
                            lastNotifiedProgressPct = pct
                            val notification = buildProgressNotification(st)
                            withContext(Dispatchers.IO) {
                                postNotification(ONGOING_NOTIFICATION_ID, notification)
                            }
                        }
                    } else if (sawRunningState) {
                        stopForegroundAndSelf()
                    }
                }
            }
        }

        return START_NOT_STICKY
    }

    override fun onTimeout(startId: Int, fgsType: Int) {
        val coordinator = (application as? EditoraApp)?.exportCoordinator
        coordinator?.cancelActiveTask("Foreground media processing time limit reached.")
        stopForegroundAndSelf()
    }

    override fun onDestroy() {
        collectorJob?.cancel()
        collectorJob = null
        releaseWakeLock()
        serviceScope.cancel()
        super.onDestroy()
    }

    private fun promoteToForeground(notification: Notification) {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.UPSIDE_DOWN_CAKE) {
            startForeground(
                ONGOING_NOTIFICATION_ID,
                notification,
                ServiceInfo.FOREGROUND_SERVICE_TYPE_MEDIA_PROCESSING
            )
        } else {
            startForeground(ONGOING_NOTIFICATION_ID, notification)
        }
    }

    private fun stopForegroundAndSelf() {
        releaseWakeLock()
        NotificationManagerCompat.from(this).cancel(ONGOING_NOTIFICATION_ID)
        stopForeground(STOP_FOREGROUND_REMOVE)
        stopSelf()
    }

    private fun buildProgressNotification(state: ExportCoordinatorState): Notification {
        val pct = (state.progress * 100f).roundToInt().coerceIn(0, 100)
        val indeterminate = state.progress <= 0.01f

        val contentLine = buildString {
            if (state.frameText.isNotBlank()) {
                append(state.frameText)
            } else {
                append(state.statusText.ifBlank { "Rendering..." })
            }
            if (state.etaText.isNotBlank()) {
                append(" • ")
                append(state.etaText)
            }
        }

        val stopIntent = Intent(this, ExportForegroundService::class.java).apply {
            action = ACTION_STOP
        }
        val stopPendingIntent = PendingIntent.getService(
            this,
            REQUEST_CODE_STOP,
            stopIntent,
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        )

        return NotificationCompat.Builder(this, EditoraApp.EXPORT_NOTIFICATION_CHANNEL_ID)
            .setSmallIcon(android.R.drawable.ic_media_play)
            .setContentTitle(state.title.ifBlank { "editoraPRO Export" })
            .setContentText(contentLine)
            .setSubText(if (!indeterminate) "$pct%" else null)
            .setStyle(NotificationCompat.BigTextStyle().bigText("$contentLine\n${state.statusText}"))
            .setProgress(100, pct, indeterminate)
            .setOngoing(true)
            .setOnlyAlertOnce(true)
            .setSilent(true)
            .setPriority(NotificationCompat.PRIORITY_LOW)
            .setCategory(NotificationCompat.CATEGORY_PROGRESS)
            .setContentIntent(createOpenAppPendingIntent(this))
            .addAction(
                android.R.drawable.ic_menu_close_clear_cancel,
                "Stop",
                stopPendingIntent
            )
            .build()
    }

    @SuppressLint("MissingPermission")
    private fun postNotification(id: Int, notification: Notification) {
        if (hasNotificationPermission(this)) {
            runCatching {
                NotificationManagerCompat.from(this).notify(id, notification)
            }
        }
    }

    @SuppressLint("WakelockTimeout")
    private fun acquireWakeLock() {
        if (wakeLock?.isHeld == true) return
        val pm = getSystemService(Context.POWER_SERVICE) as? PowerManager ?: return
        wakeLock = pm.newWakeLock(PowerManager.PARTIAL_WAKE_LOCK, "editoraPRO:ExportWakeLock").apply {
            setReferenceCounted(false)
            acquire(60L * 60L * 1000L) // Safe 1-hour guard
        }
    }

    private fun releaseWakeLock() {
        runCatching {
            if (wakeLock?.isHeld == true) {
                wakeLock?.release()
            }
        }
        wakeLock = null
    }

    companion object {
        private const val ONGOING_NOTIFICATION_ID = 1001
        private const val COMPLETION_NOTIFICATION_ID = 1002
        private const val REQUEST_CODE_OPEN_APP = 2001
        private const val REQUEST_CODE_STOP = 2002
        private const val ACTION_STOP = "com.vineyard.editoraPRO.app.action.STOP_EXPORT"
        private const val EXTRA_TITLE = "extra_export_title"

        fun start(context: Context, title: String) {
            val appCtx = context.applicationContext
            val intent = Intent(appCtx, ExportForegroundService::class.java).apply {
                putExtra(EXTRA_TITLE, title)
            }
            runCatching {
                ContextCompat.startForegroundService(appCtx, intent)
            }
        }

        fun stop(context: Context) {
            val appCtx = context.applicationContext
            NotificationManagerCompat.from(appCtx).cancel(ONGOING_NOTIFICATION_ID)
            runCatching {
                appCtx.stopService(Intent(appCtx, ExportForegroundService::class.java))
            }
        }

        fun stopIfIdle(context: Context) {
            val coordinator = (context.applicationContext as? EditoraApp)?.exportCoordinator
            if (coordinator?.isTaskActive() != true) {
                stop(context)
            }
        }

        @SuppressLint("MissingPermission")
        fun notifyCompletedAndStop(
            context: Context,
            title: String,
            message: String,
            isError: Boolean
        ) {
            val appCtx = context.applicationContext
            stop(appCtx)
            if (!hasNotificationPermission(appCtx)) return

            val notification = NotificationCompat.Builder(appCtx, EditoraApp.EXPORT_NOTIFICATION_CHANNEL_ID)
                .setSmallIcon(
                    if (isError) android.R.drawable.stat_notify_error
                    else android.R.drawable.stat_sys_download_done
                )
                .setContentTitle(if (isError) "Export Failed" else "Export Complete")
                .setContentText(message.ifBlank { title })
                .setAutoCancel(true)
                .setPriority(NotificationCompat.PRIORITY_DEFAULT)
                .setContentIntent(createOpenAppPendingIntent(appCtx))
                .build()

            runCatching {
                NotificationManagerCompat.from(appCtx).notify(COMPLETION_NOTIFICATION_ID, notification)
            }
        }

        private fun createOpenAppPendingIntent(context: Context): PendingIntent {
            val openIntent = Intent(context, MainActivity::class.java).apply {
                flags = Intent.FLAG_ACTIVITY_SINGLE_TOP or Intent.FLAG_ACTIVITY_CLEAR_TOP
                putExtra(MainActivity.EXTRA_FROM_EXPORT_NOTIFICATION, true)
            }
            return PendingIntent.getActivity(
                context,
                REQUEST_CODE_OPEN_APP,
                openIntent,
                PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
            )
        }

        private fun hasNotificationPermission(context: Context): Boolean {
            return if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
                ContextCompat.checkSelfPermission(
                    context,
                    Manifest.permission.POST_NOTIFICATIONS
                ) == PackageManager.PERMISSION_GRANTED
            } else {
                true
            }
        }
    }
}