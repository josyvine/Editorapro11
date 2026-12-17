package com.vineyard.editoraPRO.app.security

object NativeBridge {

    private var loaded = false

    init {
        try {
            System.loadLibrary("editorapro_native")
            loaded = true
        } catch (_: UnsatisfiedLinkError) {
            loaded = false
        }
    }

    private external fun nativeGetContactEndpoint(): String
    private external fun nativeGetAdMobBannerUnitId(): String
    private external fun nativeGetAdMobRewardedUnitId(): String

    fun getContactEndpoint(): String {
        return if (loaded) {
            try {
                nativeGetContactEndpoint()
            } catch (_: UnsatisfiedLinkError) {
                ""
            }
        } else {
            ""
        }
    }

    fun getAdMobBannerUnitId(): String {
        return if (loaded) {
            try {
                nativeGetAdMobBannerUnitId()
            } catch (_: UnsatisfiedLinkError) {
                ""
            }
        } else {
            ""
        }
    }

    fun getAdMobRewardedUnitId(): String {
        return if (loaded) {
            try {
                nativeGetAdMobRewardedUnitId()
            } catch (_: UnsatisfiedLinkError) {
                ""
            }
        } else {
            ""
        }
    }
}