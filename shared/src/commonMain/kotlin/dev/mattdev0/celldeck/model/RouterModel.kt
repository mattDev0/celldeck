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
    val commands: RouterCommands = RouterCommands(),
    val rebootType: Int = 1,
    /** Set for firmware that names commands by UUID; see [CommandIds]. */
    val commandIds: CommandIds? = null,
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
    S200(
        displayName = "ZLT S200",
        defaultUsername = "admin",
        usesNumericDiagUrl = true,
        usesFlowWindowSpeed = false,
        commands = RouterCommands(
            signal = 1002,
            traffic = null,
            system = 1001,
            clients = 1000,
            wifiClients24 = null,
            wifiClients5 = null,
            neighbours = 1004,
            networkMode = 256,
            mobileDataStatus = 1021,
            wifiStatus = 1005,
            wifiConfigStatus = 1003,
            wifiReadyStatus = 417,
        ),
        rebootType = 2,
    ),

    /**
     * ZLT S200 on Inwi firmware 8.x: the Orange S200's commands, named by UUID. Its loop info (1005)
     * carries `dialMode`. The mobile data switch, band lock, SMS and Wi-Fi writes are not supported yet.
     */
    S200_V8(
        displayName = "ZLT S200 (firmware 8)",
        defaultUsername = "admin",
        usesNumericDiagUrl = true,
        usesFlowWindowSpeed = false,
        commands = RouterCommands(
            signal = 1002,
            traffic = null,
            system = 1001,
            clients = 1000,
            wifiClients24 = null,
            wifiClients5 = null,
            neighbours = 1009,
            networkMode = 256,
            mobileDataStatus = 1005,
            wifiStatus = 1005,
            wifiConfigStatus = 1003,
            wifiReadyStatus = 417,
        ),
        rebootType = 2,
        commandIds = CommandIds.INWI_S200_V8,
    ),
    GENERIC_ZLT(
        displayName = "ZLT Router",
        defaultUsername = "admin",
        usesNumericDiagUrl = true,
        usesFlowWindowSpeed = false,
    );

    companion object {
        private val s200Name = Regex("""\bS200\b""")

        /**
         * Detects the model from unauthenticated cmd 80/113 or cmd 1008 fields.
         * Checks X17U before generic X17/X17M so "ZLT X17U" is never misclassified.
         */
        fun detect(vararg candidates: String?): RouterModel {
            val combined = candidates
                .filterNotNull()
                .joinToString(" ") { it.trim().uppercase() }
            return when {
                s200Name.containsMatchIn(combined) -> S200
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
