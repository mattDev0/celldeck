package dev.mattdev0.celldeck.domain

import dev.mattdev0.celldeck.model.RouterProbeResult
import dev.mattdev0.celldeck.net.JsonSanitizer
import dev.mattdev0.celldeck.net.RouterHttpTransport
import dev.mattdev0.celldeck.net.ZltProtocol
import kotlinx.coroutines.async
import kotlinx.coroutines.coroutineScope

/**
 * Queries unauthenticated `cmd 80` and `cmd 113` to identify the router model, operator,
 * and serial number on the current LAN gateway without risking a password lockout.
 */
class RouterIdentityProbe(
    private val transport: RouterHttpTransport,
) {
    suspend fun probe(host: String): Result<RouterProbeResult> = runCatchingCancellable {
        val url = ZltProtocol.endpointUrl(host)
        val req80 = ZltProtocol.buildRequest(cmd = 80, method = "GET", sessionId = "")
        val req113 = ZltProtocol.buildRequest(cmd = 113, method = "GET", sessionId = "")

        coroutineScope {
            val d80 = async { transport.post(url, req80, timeoutMs = 5_000L) }
            val d113 = async { runCatchingCancellable { transport.post(url, req113, timeoutMs = 5_000L) }.getOrNull() }

            val resp80 = d80.await()
            val obj80 = JsonSanitizer.parseObjectOrNull(resp80.body)
                ?: error("No ZLT router answered at $host")
            val obj113 = d113.await()?.let { JsonSanitizer.parseObjectOrNull(it.body) }
            ZltProtocol.parseProbeResult(host = host, cmd80 = obj80, cmd113 = obj113)
        }
    }
}
