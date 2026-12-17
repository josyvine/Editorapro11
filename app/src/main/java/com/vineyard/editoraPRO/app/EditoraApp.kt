package com.vineyard.editoraPRO.app

import android.app.Application
import android.app.NotificationChannel
import android.app.NotificationManager
import android.os.Build
import coil.ImageLoader
import coil.ImageLoaderFactory
import coil.decode.VideoFrameDecoder
import com.vineyard.editoraPRO.app.data.local.CrashReportManager
import com.vineyard.editoraPRO.app.data.local.PreferencesManager
import com.vineyard.editoraPRO.app.data.local.QrScriptRepository
import com.vineyard.editoraPRO.app.data.remote.GeminiClient
import com.vineyard.editoraPRO.app.domain.engine.GlShaderRunner
import com.vineyard.editoraPRO.app.domain.engine.QuickJsRunner
import com.vineyard.editoraPRO.app.domain.export.ExportExecutionCoordinator
import com.vineyard.editoraPRO.app.domain.export.ImageExporter
import com.vineyard.editoraPRO.app.domain.export.VideoExporter
import com.vineyard.editoraPRO.app.domain.qa.VisualQaManager
import com.vineyard.editoraPRO.app.domain.vision.SmartSegmenter
import com.vineyard.editoraPRO.app.domain.vision.SubjectTrackerAnalyzer
import com.vineyard.editoraPRO.app.security.SecurityGuard

class EditoraApp : Application(), ImageLoaderFactory {

    val isSecurityTampered: Boolean by lazy {
        SecurityGuard.isTamperedOrDebuggedInRelease(this)
    }

    val preferencesManager: PreferencesManager by lazy {
        PreferencesManager(this)
    }

    val crashReportManager: CrashReportManager by lazy {
        CrashReportManager(this)
    }

    val geminiClient: GeminiClient by lazy {
        GeminiClient()
    }

    val exportCoordinator: ExportExecutionCoordinator by lazy {
        ExportExecutionCoordinator(this)
    }

    val qrScriptRepository: QrScriptRepository by lazy {
        QrScriptRepository(this)
    }

    override fun onCreate() {
        super.onCreate()
        crashReportManager.install()
        createExportNotificationChannel()
        // Evaluate integrity check cleanly at startup
        isSecurityTampered
    }

    private fun createExportNotificationChannel() {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            val channel = NotificationChannel(
                EXPORT_NOTIFICATION_CHANNEL_ID,
                "Export & Render Tasks",
                NotificationManager.IMPORTANCE_LOW
            ).apply {
                description = "Shows live progress for video export, image export, and smooth preview proxy generation"
                setShowBadge(false)
            }
            val manager = getSystemService(NotificationManager::class.java)
            manager?.createNotificationChannel(channel)
        }
    }

    override fun newImageLoader(): ImageLoader {
        return ImageLoader.Builder(this)
            .components {
                add(VideoFrameDecoder.Factory())
            }
            .crossfade(true)
            .build()
    }

    companion object {
        const val EXPORT_NOTIFICATION_CHANNEL_ID = "editorapro_export_channel"
    }
}

class StudioServiceContainer(
    private val app: EditoraApp,
    onLog: (String) -> Unit
) {
    val smartSegmenter = SmartSegmenter(app, onLog = onLog)
    val subjectTrackerAnalyzer = SubjectTrackerAnalyzer(app, smartSegmenter, onLog = onLog)
    val glShaderRunner = GlShaderRunner()
    val quickJsRunner = QuickJsRunner(smartSegmenter, glShaderRunner, onLog = onLog)
    val videoExporter = VideoExporter(app)
    val imageExporter = ImageExporter(app)
    val visualQaManager = VisualQaManager(app.geminiClient, quickJsRunner, videoExporter)

    fun release() {
        quickJsRunner.release()
        glShaderRunner.release()
        smartSegmenter.release()
    }
}