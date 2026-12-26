package dev.mattdev0.celldeck.model

data class RouterCommands(
    val signal: Int = 205,
    val traffic: Int? = 18,
    /** Used once [traffic] is rejected as unknown, as the X17U does with cmd 18. Same WAN byte counters. */
    val trafficFallback: Int? = 133,
    val system: Int = 207,
    val clients: Int = 402,
    val wifiClients24: Int? = 224,
    val wifiClients5: Int? = 225,
    val neighbours: Int = 342,
    val networkMode: Int = 218,
    val mobileDataStatus: Int = 222,
    val wifiStatus: Int? = null,
    val wifiConfigStatus: Int? = null,
    val wifiReadyStatus: Int? = null,
)

/**
 * Firmware that names its http.cgi commands by UUID instead of number (Inwi ZLT S200 firmware 8.x).
 * It answers a numeric command as unknown (`cmd: -1`, `NO_AUTH`). The UUIDs come from the router's
 * web UI, which uses separate tables for reads (GET) and writes (POST). A command missing from the
 * table is reported as unsupported without contacting the router.
 */
class CommandIds(
    private val reads: Map<Int, String>,
    private val writes: Map<Int, String>,
) {
    fun idFor(cmd: Int, method: String): String? =
        if (method.equals("POST", ignoreCase = true)) writes[cmd] else reads[cmd]

    companion object {
        val INWI_S200_V8 = CommandIds(
            reads = mapOf(
                104 to "835e31b3-a45a-4504-80df-586bf8a509aa",
                232 to "3830c61a-620d-47da-ae47-33d8401401c4",
                // The web UI reads its write token here after login and after every write.
                233 to "f3b70f2f-8721-48c4-87ec-22d8c92dd3c9",
                // Pre-login status (network type, firmware), the equivalent of cmd 113.
                113 to "7c6906a3-f7de-4795-a17e-ef032ffacda4",
                1000 to "5332f5ee-5be9-4843-b85f-1b251aa5f4ff",
                1001 to "ece6b6d4-61c7-4dad-af23-c8249c75c58c",
                1002 to "89af35c9-b448-4fc7-a477-828a3e9467f8",
                1003 to "55f29f9b-20cd-4d72-ab20-63ba0b4d2a7a",
                1005 to "2ee26212-96cc-45d3-8f0d-808e4cde884a",
                // Pre-login init info, the equivalent of cmd 1008.
                1008 to "9f2861ee-baf8-4038-bab6-774ad4e930b0",
                // Neighbour cells (`lte_info` / `nr_info`), the equivalent of the Orange S200's cmd 1004.
                1009 to "f3e328b1-c743-4aaf-be88-fdb5e32d7e51",
                133 to "7069e628-4d58-4922-b2ab-9227a0c69107",
                // Per-band Wi-Fi settings, read with subcmd 0 like the Orange S200's cmd 2 and 211.
                2 to "79e44d29-789a-47d5-ab6a-692f43841fc9",
                211 to "bd9f2e03-1fc4-4b7c-bcda-8bfb6550aa88",
                256 to "371dce21-2ba8-48e3-befe-79337182358f",
                // `wifiStatus` "1" once the radios are up, like the Orange S200's cmd 417.
                417 to "d4c25573-520b-49b4-af04-a7912ad3ad86",
                // Ping and traceroute: status (subcmd 2) and result file (cmd 204, subcmd 168).
                168 to "f2007b46-fd24-41b3-bf8f-4732e087af4f",
                204 to "2a492ffa-dabe-4027-9bab-a83c5f8ca425",
                // Physical cell lock, saved with subcmd 0 (4G) or 1 (5G).
                160 to "8fc99762-df1c-4f3d-880a-52d37ec11ec0",
                // Band lock, with the same fields as the numeric firmwares.
                161 to "829f5046-ffa1-4ed2-8a4c-4a4ac530d8c5",
                // SMS inbox (subcmd 0) and sent messages (subcmd 1).
                12 to "ee71744e-50b4-4d2a-9c2d-0c4c7b968fc5",
            ),
            writes = mapOf(
                100 to "d2aa9843-494b-4947-9621-a46ec652ecd9",
                101 to "677d89ca-2e5c-4481-81e3-cb6965ae77da",
                6 to "7a9cfe11-78bb-43aa-8041-4bcb0b839565",
                256 to "371dce21-2ba8-48e3-befe-79337182358f",
                168 to "f2007b46-fd24-41b3-bf8f-4732e087af4f",
                160 to "8fc99762-df1c-4f3d-880a-52d37ec11ec0",
                161 to "829f5046-ffa1-4ed2-8a4c-4a4ac530d8c5",
                // Mobile data switch (`dialMode`).
                222 to "b34603f7-3f07-4469-be4b-a7d0f386203a",
                // SMS: mark as read, send and delete.
                12 to "ee71744e-50b4-4d2a-9c2d-0c4c7b968fc5",
                13 to "807b5715-0d22-4ee5-a564-60fe4b823543",
                14 to "00ed1003-91d6-4877-aa38-22b1c99eaeca",
                // Per-band Wi-Fi settings (subcmd 0): 2.4 GHz and 5 GHz.
                2 to "79e44d29-789a-47d5-ab6a-692f43841fc9",
                211 to "bd9f2e03-1fc4-4b7c-bcda-8bfb6550aa88",
            ),
        )
    }
}
