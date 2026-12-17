package com.vineyard.editoraPRO.app

import android.Manifest
import android.content.Intent
import android.content.pm.PackageManager
import android.os.Build
import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.SystemBarStyle
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.activity.result.contract.ActivityResultContracts
import androidx.activity.viewModels
import androidx.compose.runtime.mutableStateOf
import androidx.core.content.ContextCompat
import androidx.lifecycle.lifecycleScope
import com.google.android.gms.ads.MobileAds
import com.vineyard.editoraPRO.app.data.model.MainTab
import com.vineyard.editoraPRO.app.ui.StudioViewModel
import com.vineyard.editoraPRO.app.ui.theme.EditoraTheme
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch

class MainActivity : ComponentActivity() {

    private val studioViewModel: StudioViewModel by viewModels()
    private val isAdsInitialized = mutableStateOf(false)

    private val requestNotificationPermissionLauncher = registerForActivityResult(
        ActivityResultContracts.RequestPermission()
    ) { isGranted ->
        if (isGranted) {
            studioViewModel.appendLog("Notification permission granted for background export updates.")
        } else {
            studioViewModel.appendLog("Notice: Notification permission denied. Background export will continue, but status updates in notification shade are disabled.")
        }
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge(
            statusBarStyle = SystemBarStyle.dark(android.graphics.Color.TRANSPARENT),
            navigationBarStyle = SystemBarStyle.dark(android.graphics.Color.TRANSPARENT)
        )

        checkAndRequestNotificationPermission()
        handleExportNotificationIntent(intent)

        setContent {
            EditoraTheme {
                AppNavigation(
                    viewModel = studioViewModel,
                    adsInitialized = isAdsInitialized.value
                )
            }
        }

        window.decorView.post {
            initMobileAds()
        }
    }

    override fun onResume() {
        super.onResume()
        studioViewModel.refreshBatteryOptimizationStatus()
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        setIntent(intent)
        handleExportNotificationIntent(intent)
    }

    private fun initMobileAds() {
        lifecycleScope.launch(Dispatchers.IO) {
            try {
                MobileAds.initialize(this@MainActivity) {
                    lifecycleScope.launch(Dispatchers.Main) {
                        isAdsInitialized.value = true
                        studioViewModel.preloadRewardedAd()
                    }
                }
            } catch (t: Throwable) {
                lifecycleScope.launch(Dispatchers.Main) {
                    studioViewModel.appendLog("AdMob init notice: ${t.message}")
                }
            }
        }
    }

    private fun checkAndRequestNotificationPermission() {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            val permission = Manifest.permission.POST_NOTIFICATIONS
            if (ContextCompat.checkSelfPermission(this, permission) != PackageManager.PERMISSION_GRANTED) {
                requestNotificationPermissionLauncher.launch(permission)
            }
        }
    }

    private fun handleExportNotificationIntent(targetIntent: Intent?) {
        if (targetIntent?.getBooleanExtra(EXTRA_FROM_EXPORT_NOTIFICATION, false) == true) {
            studioViewModel.setActiveTab(MainTab.STUDIO)
            studioViewModel.setWizardStep(3)
        }
    }

    companion object {
        const val EXTRA_FROM_EXPORT_NOTIFICATION = "extra_from_export_notification"
    }
}