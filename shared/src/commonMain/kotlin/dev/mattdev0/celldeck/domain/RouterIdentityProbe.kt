package dev.mattdev0.celldeck.domain

import dev.mattdev0.celldeck.model.CommandIds
import dev.mattdev0.celldeck.model.RouterModel
import dev.mattdev0.celldeck.model.RouterProbeResult
import dev.mattdev0.celldeck.net.JsonSanitizer
import dev.mattdev0.celldeck.net.RouterHttpTransport
import dev.mattdev0.celldeck.net.ZltProtocol
import dev.mattdev0.celldeck.net.boolOrNull
import dev.mattdev0.celldeck.net.intOrNull
import dev.mattdev0.celldeck.net.str
import kotlinx.coroutines.async
import kotlinx.coroutines.coroutineScope
import kotlinx.serialization.json.JsonObject

/**
 * Queries unauthenticated `cmd 80` and `cmd 113` for the model, operator and serial number
 * without risking a password lockout. Falls back to `cmd 1008` when `cmd 80` reports NO_AUTH,
 * and to the UUID-named commands of firmware 8.x when the router doesn't know the numbers.
 */
class RouterIdentityProbe(
    private val transport: RouterHttpTransport,
) {
    suspend fun probe(host: String): Result<RouterProbeResult> = runCatchingCancellable {
        val url = ZltProtocol.endpointUrl(host)
        coroutineScope {
            val d80 = async { readIdentity(url, 80) }
            val d113 = async { runCatchingCancellable { readIdentity(url, 113) }.getOrNull() }

            val obj80 = d80.await() ?: error("No ZLT router answered at $host")
            val obj113 = d113.await()?.takeIf { it.isIdentityResponse() }
            if (obj80.isUnknownCommand()) return@coroutineScope probeUuidFirmware(url, host)
            val identity = if (ZltProtocol.isNoAuth(obj80)) {
                val obj1008 = readIdentity(url, 1008)
                if (obj1008?.isUnknownCommand() == true) return@coroutineScope probeUuidFirmware(url, host)
                obj1008?.takeIf { it.isIdentityResponse() && it.str("board_type").isNotBlank() }
                    ?: error("Router identity unavailable at $host")
            } else {
                obj80.takeIf { it.isIdentityResponse() } ?: error("Router identity unavailable at $host")
            }
            ZltProtocol.parseProbeResult(host = host, cmd80 = identity, cmd113 = obj113)
        }
    }

    /**
     * Firmware 8.x (Inwi ZLT S200) answers numeric commands as unknown and names them by UUID. Its
     * pre-login init and status reads stand in for cmd 1008 and 113; the login challenge (cmd 232),
     * which the login page always reads, confirms the firmware when neither carries anything.
     */
    private suspend fun probeUuidFirmware(url: String, host: String): RouterProbeResult {
        val ids = CommandIds.INWI_S200_V8
        val init = runCatchingCancellable { readIdentity(url, 1008, ids.idFor(1008, "GET")) }.getOrNull()
            ?.takeIf { it.isIdentityResponse() }
        val status = runCatchingCancellable { readIdentity(url, 113, ids.idFor(113, "GET")) }.getOrNull()
            ?.takeIf { it.isIdentityResponse() }
        if (init == null && status == null) {
            val challenge = readIdentity(url, 232, ids.idFor(232, "GET"))
            if (challenge == null || challenge.intOrNull("cmd") != 232 || challenge.boolOrNull("success") == false) {
                error("Router identity unavailable at $host")
            }
        }
        val parsed = ZltProtocol.parseProbeResult(host = host, cmd80 = init ?: JsonObject(emptyMap()), cmd113 = status)
        val model = RouterModel.S200_V8
        return parsed.copy(
            model = model,
            boardType = parsed.boardType.takeUnless { it == parsed.model.displayName } ?: model.displayName,
        )
    }

    private suspend fun readIdentity(url: String, cmd: Int, commandId: String? = null) =
        transport.post(url, ZltProtocol.buildRequest(cmd, "GET", sessionId = "", commandId = commandId), timeoutMs = 5_000L)
            .takeIf { it.statusCode in 200..299 }?.let { JsonSanitizer.parseObjectOrNull(it.body) }

    private fun JsonObject.isIdentityResponse(): Boolean =
        boolOrNull("success") != false && !ZltProtocol.isNoAuth(this)

    /** How firmware 8.x answers a command number it doesn't know. */
    private fun JsonObject.isUnknownCommand(): Boolean = intOrNull("cmd") == -1
}
