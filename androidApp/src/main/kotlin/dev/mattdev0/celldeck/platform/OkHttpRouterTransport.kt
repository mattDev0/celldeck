package dev.mattdev0.celldeck.platform

import android.net.Network
import dev.mattdev0.celldeck.net.HttpResponse
import dev.mattdev0.celldeck.net.RouterHttpTransport
import dev.mattdev0.celldeck.net.RouterNetworkException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import java.io.IOException
import java.net.ConnectException
import java.net.NoRouteToHostException
import java.net.SocketTimeoutException
import java.net.UnknownHostException
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicReference
import javax.net.SocketFactory

class OkHttpRouterTransport : RouterHttpTransport {
    private val wifiNetworkRef = AtomicReference<Network?>(null)

    private val baseClient = OkHttpClient.Builder()
        .connectTimeout(5, TimeUnit.SECONDS)
        .readTimeout(10, TimeUnit.SECONDS)
        .writeTimeout(10, TimeUnit.SECONDS)
        .retryOnConnectionFailure(true)
        .build()

    fun setWifiNetwork(network: Network?) {
        wifiNetworkRef.set(network)
    }

    override suspend fun post(url: String, body: String, timeoutMs: Long): HttpResponse =
        withContext(Dispatchers.IO) {
            val network = wifiNetworkRef.get()
            val client = baseClient.newBuilder()
                .callTimeout(timeoutMs, TimeUnit.MILLISECONDS)
                .readTimeout(timeoutMs, TimeUnit.MILLISECONDS)
                .socketFactory(network?.socketFactory ?: SocketFactory.getDefault())
                .build()

            val request = Request.Builder()
                .url(url)
                .post(body.toRequestBody(JSON_MEDIA_TYPE))
                .header("Content-Type", "application/json")
                .build()

            try {
                client.newCall(request).execute().use { response ->
                    HttpResponse(statusCode = response.code, body = response.body.string())
                }
            } catch (e: IOException) {
                throw RouterNetworkException(friendlyMessage(e, request.url.host), e)
            }
        }

    private fun friendlyMessage(e: IOException, host: String): String = when (e) {
        is SocketTimeoutException -> "Router at $host timed out"
        is ConnectException, is NoRouteToHostException -> "Can't reach the router at $host. Are you on its Wi-Fi?"
        is UnknownHostException -> "Unknown router address $host"
        else -> e.message ?: "Network error talking to the router"
    }

    companion object {
        private val JSON_MEDIA_TYPE = "application/json; charset=utf-8".toMediaType()
    }
}
