package com.vineyard.editoraPRO.app.domain.export

import android.content.Context
import android.os.Process
import android.os.SystemClock
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import java.util.concurrent.atomic.AtomicLong
import kotlin.math.abs

enum class BackgroundTaskKind {
    VIDEO_EXPORT,
    IMAGE_EXPORT,
    PREVIEW_PROXY
}

data class ExportCoordinatorState(
    val isRunning: Boolean = false,
    val kind: BackgroundTaskKind? = null,
    val title: String = "",
    val statusText: String = "",
    val progress: Float = 0f,
    val frameText: String = "",
    val etaText: String = "",
    val lastTerminalMessage: String? = null,
    val isTerminalError: Boolean = false,
    val taskId: Long = 0L
)

/**
 * Application-scoped coordinator bridging StudioViewModel and ExportForegroundService.
 * Runs video exports, still image exports, and preview proxy builds on a process-level
 * supervised CoroutineScope so tasks keep executing seamlessly when the user minimizes
 * the app or switches to another app, with boosted OS execution priority during active exports.
 */
class ExportExecutionCoordinator(context: Context) {

    private val appContext = context.applicationContext
    private val coordinatorScope = CoroutineScope(SupervisorJob() + Dispatchers.Default)

    private val _state = MutableStateFlow(ExportCoordinatorState())
    val state: StateFlow<ExportCoordinatorState> = _state.asStateFlow()

    private val taskLock = Any()
    private var activeJob: Job? = null
    private var activeKind: BackgroundTaskKind? = null
    private var activeTaskId: Long = 0L

    private val lastReportMs = AtomicLong(0L)
    @Volatile
    private var lastReportedProgress: Float = -1f

    fun isTaskActive(): Boolean = synchronized(taskLock) {
        activeJob?.isActive == true && _state.value.isRunning
    }

    fun launchTask(
        kind: BackgroundTaskKind,
        title: String,
        initialStatus: String,
        initialProgress: Float,
        initialFrameText: String = "",
        initialEtaText: String = "",
        block: suspend CoroutineScope.() -> Unit
    ): Job {
        val currentTaskId: Long
        val previousJob: Job?

        synchronized(taskLock) {
            activeTaskId += 1L
            currentTaskId = activeTaskId
            previousJob = activeJob
            activeKind = kind
        }

        previousJob?.cancel(CancellationException("Replaced by new export task"))
        lastReportMs.set(0L)
        lastReportedProgress = -1f

        _state.value = ExportCoordinatorState(
            isRunning = true,
            kind = kind,
            title = title,
            statusText = initialStatus,
            progress = initialProgress.coerceIn(0f, 1f),
            frameText = initialFrameText,
            etaText = initialEtaText,
            lastTerminalMessage = null,
            isTerminalError = false,
            taskId = currentTaskId
        )

        ExportForegroundService.start(appContext, title)

        val launched = coordinatorScope.launch {
            val originalPriority = Process.getThreadPriority(Process.myTid())
            if (kind == BackgroundTaskKind.VIDEO_EXPORT || kind == BackgroundTaskKind.PREVIEW_PROXY) {
                runCatching {
                    Process.setThreadPriority(Process.THREAD_PRIORITY_DISPLAY)
                }
            }
            try {
                block()
            } finally {
                runCatching {
                    Process.setThreadPriority(originalPriority)
                }
                val isStillCurrent = synchronized(taskLock) {
                    if (activeTaskId == currentTaskId) {
                        activeJob = null
                        activeKind = null
                        true
                    } else {
                        false
                    }
                }
                if (isStillCurrent) {
                    _state.update { cur ->
                        if (cur.taskId == currentTaskId && cur.isRunning) {
                            cur.copy(isRunning = false)
                        } else {
                            cur
                        }
                    }
                    ExportForegroundService.stopIfIdle(appContext)
                }
            }
        }

        synchronized(taskLock) {
            if (activeTaskId == currentTaskId) {
                activeJob = launched
            }
        }
        return launched
    }

    fun reportProgress(
        progress: Float,
        statusText: String? = null,
        frameText: String? = null,
        etaText: String? = null
    ) {
        val clamped = progress.coerceIn(0f, 1f)
        val now = SystemClock.elapsedRealtime()
        val statusChanged = statusText != null && statusText != _state.value.statusText
        val isMilestone = clamped == 0f || clamped >= 1f || abs(clamped - lastReportedProgress) >= 0.02f
        val isTimeElapsed = (now - lastReportMs.get()) >= 200L

        if (statusChanged || isMilestone || isTimeElapsed) {
            lastReportMs.set(now)
            lastReportedProgress = clamped
            _state.update { cur ->
                if (!cur.isRunning) {
                    cur
                } else {
                    cur.copy(
                        progress = clamped,
                        statusText = statusText ?: cur.statusText,
                        frameText = frameText ?: cur.frameText,
                        etaText = etaText ?: cur.etaText
                    )
                }
            }
        }
    }

    fun completeTask(successMessage: String) {
        val completedTitle = _state.value.title
        _state.update { cur ->
            cur.copy(
                isRunning = false,
                progress = 1f,
                statusText = successMessage,
                lastTerminalMessage = successMessage,
                isTerminalError = false
            )
        }
        ExportForegroundService.notifyCompletedAndStop(
            context = appContext,
            title = completedTitle,
            message = successMessage,
            isError = false
        )
    }

    fun failTask(errorMessage: String) {
        val failedTitle = _state.value.title
        _state.update { cur ->
            cur.copy(
                isRunning = false,
                statusText = errorMessage,
                lastTerminalMessage = errorMessage,
                isTerminalError = true
            )
        }
        ExportForegroundService.notifyCompletedAndStop(
            context = appContext,
            title = failedTitle,
            message = errorMessage,
            isError = true
        )
    }

    fun cancelActiveTask(reason: String = "Cancelled by user.") {
        val jobToCancel: Job?
        synchronized(taskLock) {
            jobToCancel = activeJob
            activeJob = null
            activeKind = null
        }
        jobToCancel?.cancel(CancellationException(reason))
        _state.update { cur ->
            if (!cur.isRunning) {
                cur
            } else {
                cur.copy(
                    isRunning = false,
                    progress = 0f,
                    statusText = reason
                )
            }
        }
        ExportForegroundService.stop(appContext)
    }

    fun cancelKind(kind: BackgroundTaskKind) {
        val shouldCancel = synchronized(taskLock) { activeKind == kind }
        if (shouldCancel) {
            cancelActiveTask("Cancelled by user.")
        }
    }
}