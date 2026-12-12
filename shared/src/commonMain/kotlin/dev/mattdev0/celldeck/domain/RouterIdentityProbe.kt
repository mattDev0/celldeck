package dev.mattdev0.celldeck.domain

import dev.mattdev0.celldeck.model.RouterProbeResult
import dev.mattdev0.celldeck.net.JsonSanitizer
import dev.mattdev0.celldeck.net.RouterHttpTransport
import dev.mattdev0.celldeck.net.ZltProtocol
import dev.mattdev0.celldeck.net.boolOrNull
import dev.mattdev0.celldeck.net.str
import kotlinx.coroutines.async
import kotlinx.coroutines.coroutineScope
import kotlinx.serialization.json.JsonObject

/**
 * Queries unauthenticated `cmd 80` and `cmd 113` for the model, operator and serial number
 * without risking a password lockout. Falls back to `cmd 1008` when `cmd 80` reports NO_AUTH.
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
            val identity = if (ZltProtocol.isNoAuth(obj80)) {
                readIdentity(url, 1008)?.takeIf { it.isIdentityResponse() && it.str("board_type").isNotBlank() }
                    ?: error("Router identity unavailable at $host")
            } else {
                obj80.takeIf { it.isIdentityResponse() } ?: error("Router identity unavailable at $host")
            }
            ZltProtocol.parseProbeResult(host = host, cmd80 = identity, cmd113 = obj113)
        }
    }

    private suspend fun readIdentity(url: String, cmd: Int) =
        transport.post(url, ZltProtocol.buildRequest(cmd, "GET", sessionId = ""), timeoutMs = 5_000L)
            .takeIf { it.statusCode in 200..299 }?.let { JsonSanitizer.parseObjectOrNull(it.body) }

    private fun JsonObject.isIdentityResponse(): Boolean =
        boolOrNull("success") != false && !ZltProtocol.isNoAuth(this)
}
