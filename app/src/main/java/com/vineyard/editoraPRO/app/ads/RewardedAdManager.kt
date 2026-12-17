package com.vineyard.editoraPRO.app.ads

import android.app.Activity
import android.content.Context
import android.os.Handler
import android.os.Looper
import com.google.android.gms.ads.AdError
import com.google.android.gms.ads.AdRequest
import com.google.android.gms.ads.FullScreenContentCallback
import com.google.android.gms.ads.LoadAdError
import com.google.android.gms.ads.rewarded.RewardedAd
import com.google.android.gms.ads.rewarded.RewardedAdLoadCallback
import com.vineyard.editoraPRO.app.security.NativeBridge
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow

/**
 * Manages loading, caching, and showing AdMob Rewarded Video Ads
 * for unlocking 3 clean (watermark-free) exports.
 */
class RewardedAdManager(private val context: Context) {

    private val appContext = context.applicationContext
    private val mainHandler = Handler(Looper.getMainLooper())

    private var rewardedAd: RewardedAd? = null

    private val _isAdReady = MutableStateFlow(false)
    val isAdReady: StateFlow<Boolean> = _isAdReady.asStateFlow()

    private val _isAdLoading = MutableStateFlow(false)
    val isAdLoading: StateFlow<Boolean> = _isAdLoading.asStateFlow()

    /**
     * Preloads a Rewarded Ad in the background so it is instantly ready when needed.
     */
    fun preloadAd() {
        if (_isAdReady.value || _isAdLoading.value) return

        _isAdLoading.value = true
        val adUnitId = resolveRewardedAdUnitId()

        mainHandler.post {
            val adRequest = AdRequest.Builder().build()
            RewardedAd.load(
                appContext,
                adUnitId,
                adRequest,
                object : RewardedAdLoadCallback() {
                    override fun onAdLoaded(ad: RewardedAd) {
                        rewardedAd = ad
                        _isAdReady.value = true
                        _isAdLoading.value = false
                    }

                    override fun onAdFailedToLoad(loadAdError: LoadAdError) {
                        rewardedAd = null
                        _isAdReady.value = false
                        _isAdLoading.value = false
                    }
                }
            )
        }
    }

    /**
     * Displays the loaded rewarded ad.
     *
     * @param activity Hosting Activity required by AdMob to show full-screen content.
     * @param onRewardEarned Invoked if the user completed the full video reward.
     * @param onAdClosedWithoutReward Invoked if the user dismissed the ad early.
     * @param onAdFailedToShow Invoked if the ad could not be shown or was not ready.
     */
    fun showAd(
        activity: Activity,
        onRewardEarned: (Int) -> Unit,
        onAdClosedWithoutReward: () -> Unit,
        onAdFailedToShow: (String) -> Unit
    ) {
        val ad = rewardedAd
        if (ad == null || !_isAdReady.value) {
            preloadAd()
            onAdFailedToShow("Ad is still loading. Please try again in a few seconds.")
            return
        }

        var rewardEarned = false
        var earnedAmount = 3 // Matches the 3 Clean Exports configuration

        ad.fullScreenContentCallback = object : FullScreenContentCallback() {
            override fun onAdShowedFullScreenContent() {
                _isAdReady.value = false
            }

            override fun onAdDismissedFullScreenContent() {
                rewardedAd = null
                _isAdReady.value = false
                // Auto-preload the next ad so user never waits for future exports
                preloadAd()

                if (rewardEarned) {
                    onRewardEarned(earnedAmount)
                } else {
                    onAdClosedWithoutReward()
                }
            }

            override fun onAdFailedToShowFullScreenContent(adError: AdError) {
                rewardedAd = null
                _isAdReady.value = false
                preloadAd()
                onAdFailedToShow(adError.message)
            }
        }

        ad.show(activity) { rewardItem ->
            rewardEarned = true
            earnedAmount = if (rewardItem.amount > 0) rewardItem.amount else 3
        }
    }

    private fun resolveRewardedAdUnitId(): String {
        val fromNative = runCatching { NativeBridge.getAdMobRewardedUnitId() }.getOrDefault("")
        return if (fromNative.isNotBlank()) fromNative else FALLBACK_REWARDED_AD_UNIT_ID
    }

    companion object {
        // Fallback matching your exact AdMob Console Rewarded Ad Unit ID
        private const val FALLBACK_REWARDED_AD_UNIT_ID = "ca-app-pub-2223803405403727/1409311129"
    }
}