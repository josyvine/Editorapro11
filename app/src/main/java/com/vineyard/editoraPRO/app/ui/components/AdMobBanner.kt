package com.vineyard.editoraPRO.app.ui.components

import android.view.ViewGroup
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.wrapContentHeight
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalInspectionMode
import androidx.compose.ui.unit.dp
import androidx.compose.ui.viewinterop.AndroidView
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.compose.LocalLifecycleOwner
import com.google.android.gms.ads.AdRequest
import com.google.android.gms.ads.AdSize
import com.google.android.gms.ads.AdView
import com.vineyard.editoraPRO.app.security.NativeBridge

/**
 * Anchored adaptive AdMob Banner Composable pinned at the bottom footer,
 * matching the Google Play Store compliant lifecycle implementation from fastgit10.
 */
@Composable
fun AdMobBanner(
    modifier: Modifier = Modifier,
    adsInitialized: Boolean = true
) {
    if (LocalInspectionMode.current || !adsInitialized) {
        return
    }

    val context = LocalContext.current
    val configuration = LocalConfiguration.current
    val lifecycleOwner = LocalLifecycleOwner.current

    // Dynamically calculate anchored adaptive banner dimensions for current screen width
    val adWidthDp = configuration.screenWidthDp.coerceAtLeast(320)
    val adSize = remember(adWidthDp) {
        runCatching {
            AdSize.getCurrentOrientationAnchoredAdaptiveBannerAdSize(context, adWidthDp)
        }.getOrDefault(AdSize.BANNER)
    }

    val adUnitId = remember {
        val fromNative = runCatching { NativeBridge.getAdMobBannerUnitId() }.getOrDefault("")
        if (fromNative.isNotBlank()) fromNative else FALLBACK_BANNER_AD_UNIT_ID
    }

    val adView = remember(adSize, adUnitId) {
        runCatching {
            AdView(context).apply {
                layoutParams = ViewGroup.LayoutParams(
                    ViewGroup.LayoutParams.MATCH_PARENT,
                    ViewGroup.LayoutParams.WRAP_CONTENT
                )
                setAdSize(adSize)
                this.adUnitId = adUnitId
            }
        }.getOrNull()
    } ?: return

    LaunchedEffect(adView) {
        runCatching {
            adView.loadAd(AdRequest.Builder().build())
        }
    }

    DisposableEffect(lifecycleOwner, adView) {
        val observer = LifecycleEventObserver { _, event ->
            when (event) {
                Lifecycle.Event.ON_RESUME -> runCatching { adView.resume() }
                Lifecycle.Event.ON_PAUSE -> runCatching { adView.pause() }
                Lifecycle.Event.ON_DESTROY -> runCatching { adView.destroy() }
                else -> Unit
            }
        }
        lifecycleOwner.lifecycle.addObserver(observer)

        onDispose {
            lifecycleOwner.lifecycle.removeObserver(observer)
            runCatching { adView.destroy() }
        }
    }

    Box(
        modifier = modifier
            .fillMaxWidth()
            .wrapContentHeight()
            .heightIn(max = 100.dp)
            .background(Color.Transparent),
        contentAlignment = Alignment.Center
    ) {
        AndroidView(
            factory = { adView },
            modifier = Modifier
                .fillMaxWidth()
                .wrapContentHeight()
                .heightIn(max = 100.dp)
        )
    }
}

private const val FALLBACK_BANNER_AD_UNIT_ID = "ca-app-pub-2223803405403727/2824007137"