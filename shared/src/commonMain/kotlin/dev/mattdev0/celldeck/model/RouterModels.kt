package dev.mattdev0.celldeck.model

import kotlinx.serialization.Serializable

@Serializable
data class RouterProfile(
    val id: String,
    val name: String,
    val host: String,
    val username: String,
    val password: String,
    val model: RouterModel = RouterModel.GENERIC_ZLT,
    val deviceSn: String = "",
    val operatorName: String = "",
    val iduModel: String = "",
)

@Serializable
data class RouterProbeResult(
    val host: String,
    val boardType: String,
    val iduModel: String,
    val model: RouterModel,
    val operatorName: String,
    val plmn: String,
    val networkType: String,
    val signalLevel: Int,
    val firmwareVersion: String,
    val deviceSn: String,
    val webLogoPath: String,
    val simPresent: Boolean,
    val dataSwitchOn: Boolean,
)

@Serializable
data class RouterCapabilities(
    val bandLockSupported: Boolean = false,
    val cellLockSupported: Boolean = false,
    val bandLockProbed: Boolean = false,
    val cellLockProbed: Boolean = false,
) {
    val anyLockSupported: Boolean
        get() = bandLockSupported || cellLockSupported
}

data class RouterMismatch(
    val expectedProfile: RouterProfile,
    val detectedProbe: RouterProbeResult,
    val reason: String,
)
