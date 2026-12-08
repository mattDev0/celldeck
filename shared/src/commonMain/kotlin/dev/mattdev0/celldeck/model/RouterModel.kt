package dev.mattdev0.celldeck.model

import kotlinx.serialization.Serializable

/**
 * Supported ZLT / Tozed router models with known protocol differences.
 */
@Serializable
enum class RouterModel(
    val displayName: String,
    val defaultUsername: String,
    val usesNumericDiagUrl: Boolean,
    val usesFlowWindowSpeed: Boolean,
) {
    X17U(
        displayName = "ZLT X17U",
        defaultUsername = "admin",
        usesNumericDiagUrl = true,
        usesFlowWindowSpeed = false,
    ),
    X20(
        displayName = "ZLT X20",
        defaultUsername = "root",
        usesNumericDiagUrl = true,
        usesFlowWindowSpeed = true,
    ),
    X17M(
        displayName = "ZLT X17M",
        defaultUsername = "root",
        usesNumericDiagUrl = false,
        usesFlowWindowSpeed = false,
    ),
    GENERIC_ZLT(
        displayName = "ZLT Router",
        defaultUsername = "admin",
        usesNumericDiagUrl = true,
        usesFlowWindowSpeed = false,
    );

    companion object {
        /**
         * Detects router model from unauthenticated cmd 80/113 fields.
         * Checks X17U before generic X17/X17M so "ZLT X17U" is never misclassified.
         */
        fun detect(vararg candidates: String?): RouterModel {
            val combined = candidates
                .filterNotNull()
                .joinToString(" ") { it.trim().uppercase() }
            return when {
                "X17U" in combined -> X17U
                "X20" in combined -> X20
                "X17M" in combined || "X17" in combined -> X17M
                else -> GENERIC_ZLT
            }
        }

        fun detectFrom(boardType: String?, realDevice: String? = null): RouterModel =
            detect(boardType, realDevice)
    }
}
