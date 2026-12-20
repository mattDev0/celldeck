package dev.mattdev0.celldeck.domain

import dev.mattdev0.celldeck.crypto.Md5
import dev.mattdev0.celldeck.crypto.Sha256
import dev.mattdev0.celldeck.model.RouterProfile
import dev.mattdev0.celldeck.net.JsonSanitizer
import dev.mattdev0.celldeck.net.RouterAuthException
import dev.mattdev0.celldeck.net.RouterHttpTransport
import dev.mattdev0.celldeck.net.RouterNetworkException
import dev.mattdev0.celldeck.net.ZltProtocol
import dev.mattdev0.celldeck.net.boolOrNull
import dev.mattdev0.celldeck.net.intOrNull
import dev.mattdev0.celldeck.net.str
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlin.random.Random

/**
 * Manages authenticated ZLT HTTP CGI sessions with lockout protection and fresh write tokens.
 *
 * After the router rejects a password, automatic logins stop for those credentials until
 * [allowLoginRetry] is called (user taps Retry) or new credentials are verified. Retrying a wrong
 * password in the background would keep the router's admin account locked.
 */
class RouterSession(
    private val transport: RouterHttpTransport,
    private val nowMs: () -> Long,
    var loginBlockReason: (() -> String?)? = null,
) {
    private val authMutex = Mutex()

    private var activeProfileKey: String = ""
    private var sessionId: String = ""
    private var cooldownCredsKey: String = ""
    private var cooldownUntilMs: Long = 0L
    private var rejectedCredsKey: String = ""

    fun currentCooldownRemainingSeconds(profile: RouterProfile): Int {
        val key = credsKey(profile)
        if (key != cooldownCredsKey) return 0
        val remMs = cooldownUntilMs - nowMs()
        return if (remMs > 0L) ((remMs + 999L) / 1000L).toInt() else 0
    }

    fun clearSession() {
        sessionId = ""
        activeProfileKey = ""
    }

    /** Lets the next request log in again after the router rejected the saved credentials. */
    fun allowLoginRetry() {
        rejectedCredsKey = ""
    }

    suspend fun ensureLoggedIn(profile: RouterProfile): String = authMutex.withLock {
        val pKey = credsKey(profile)
        if (activeProfileKey == pKey && sessionId.isNotBlank()) {
            return sessionId
        }
        loginInternal(profile)
    }

    suspend fun verifyCredentials(profile: RouterProfile): Result<String> = runCatchingCancellable {
        authMutex.withLock {
            if (rejectedCredsKey == credsKey(profile)) rejectedCredsKey = ""
            loginInternal(profile)
        }
    }

    suspend fun logout(profile: RouterProfile) {
        val sid = sessionId
        if (sid.isBlank()) return
        runCatchingCancellable {
            val url = ZltProtocol.endpointUrl(profile.host)
            if (profile.isUnknownCommand(101, "POST")) return@runCatchingCancellable
            val body = ZltProtocol.buildRequest(
                cmd = 101,
                method = "POST",
                sessionId = sid,
                commandId = profile.commandId(101, "POST"),
            )
            transport.post(url, body, timeoutMs = 4_000L)
        }.onFailure { /* Best effort: the router expires idle sessions on its own. */ }
        clearSession()
    }

    suspend fun getJson(
        profile: RouterProfile,
        cmd: Int,
        subcmd: Int? = null,
        extra: Map<String, JsonElement> = emptyMap(),
        timeoutMs: Long = 10_000L,
    ): JsonObject = executeJson(profile, cmd, "GET", subcmd, extra, withWriteToken = false, timeoutMs = timeoutMs)

    suspend fun postJsonWithToken(
        profile: RouterProfile,
        cmd: Int,
        subcmd: Int? = null,
        extra: Map<String, JsonElement> = emptyMap(),
        timeoutMs: Long = 10_000L,
    ): JsonObject = executeJson(profile, cmd, "POST", subcmd, extra, withWriteToken = true, timeoutMs = timeoutMs)

    suspend fun getRawText(
        profile: RouterProfile,
        cmd: Int,
        subcmd: Int? = null,
        extra: Map<String, JsonElement> = emptyMap(),
        timeoutMs: Long = 10_000L,
    ): String {
        if (profile.isUnknownCommand(cmd, "GET")) return ZltProtocol.unsupportedResponse(cmd).toString()
        val sid = ensureLoggedIn(profile)
        val url = ZltProtocol.endpointUrl(profile.host)
        val commandId = profile.commandId(cmd, "GET")
        val body = ZltProtocol.buildRequest(cmd, "GET", sid, subcmd = subcmd, extra = extra, commandId = commandId)
        val resp = transport.post(url, body, timeoutMs = timeoutMs)
        val maybeObj = JsonSanitizer.parseObjectOrNull(resp.body)
        if (maybeObj != null && ZltProtocol.isNoAuth(maybeObj)) {
            val freshSid = authMutex.withLock {
                clearSession()
                loginInternal(profile)
            }
            val retryBody = ZltProtocol.buildRequest(
                cmd, "GET", freshSid, subcmd = subcmd, extra = extra, commandId = commandId,
            )
            return transport.post(url, retryBody, timeoutMs = timeoutMs).body
        }
        return resp.body
    }

    private suspend fun executeJson(
        profile: RouterProfile,
        cmd: Int,
        method: String,
        subcmd: Int?,
        extra: Map<String, JsonElement>,
        withWriteToken: Boolean,
        timeoutMs: Long,
    ): JsonObject {
        // Firmware that names commands by UUID: without a known ID the command can't be sent at all.
        if (profile.isUnknownCommand(cmd, method)) return ZltProtocol.unsupportedResponse(cmd)
        val url = ZltProtocol.endpointUrl(profile.host)
        var sid = ensureLoggedIn(profile)

        repeat(2) { attempt ->
            val token = if (withWriteToken) fetchWriteToken(profile, url, sid) else null
            val body = ZltProtocol.buildRequest(
                cmd = cmd,
                method = method,
                sessionId = sid,
                token = token,
                subcmd = subcmd,
                extra = extra,
                commandId = profile.commandId(cmd, method),
            )
            val resp = transport.post(url, body, timeoutMs = timeoutMs)
            val obj = JsonSanitizer.parseObjectOrNull(resp.body)
                ?: throw RouterNetworkException("Malformed JSON for cmd $cmd")

            if (ZltProtocol.isNoAuth(obj) && attempt == 0) {
                sid = authMutex.withLock {
                    clearSession()
                    loginInternal(profile)
                }
                return@repeat
            }
            return obj
        }
        throw RouterAuthException("Session expired for cmd $cmd")
    }

    private suspend fun fetchWriteToken(profile: RouterProfile, url: String, sid: String): String? {
        val req = ZltProtocol.buildRequest(
            cmd = 233,
            method = "GET",
            sessionId = sid,
            commandId = profile.commandId(233, "GET"),
        )
        val resp = runCatchingCancellable { transport.post(url, req, timeoutMs = 5_000L) }.getOrNull() ?: return null
        val obj = JsonSanitizer.parseObjectOrNull(resp.body) ?: return null
        return obj.str("token").takeIf { it.isNotBlank() }
    }

    private suspend fun loginInternal(profile: RouterProfile): String {
        loginBlockReason?.invoke()?.let { reason ->
            throw RouterAuthException(reason)
        }

        val pKey = credsKey(profile)
        val rem = currentCooldownRemainingSeconds(profile)
        if (rem > 0) {
            throw RouterAuthException(
                message = "Login locked for ${rem}s to protect router access",
                lockoutRemainingSeconds = rem,
                credentialsRejected = pKey == rejectedCredsKey,
            )
        }
        if (pKey == rejectedCredsKey) {
            throw RouterAuthException(
                message = "The router rejected the saved password. Tap Retry, or edit the router to fix it.",
                credentialsRejected = true,
            )
        }

        val url = ZltProtocol.endpointUrl(profile.host)
        val lockReq = ZltProtocol.buildRequest(
            cmd = 232,
            method = "GET",
            sessionId = "",
            commandId = profile.commandId(232, "GET"),
        )
        val lockResp = transport.post(url, lockReq, timeoutMs = 6_000L)
        val lockObj = JsonSanitizer.parseObjectOrNull(lockResp.body)
            ?: throw RouterNetworkException("Invalid login challenge from ${profile.host}")

        val token = lockObj.str("token")
        val buffer = lockObj.intOrNull("buffer") ?: 3
        if (token.isBlank() && buffer == 0) {
            val nextTime = lockObj.intOrNull("netx_login_time") ?: 0
            val waitSec = (180 - nextTime).coerceAtLeast(30)
            recordCooldown(pKey, waitSec)
            throw RouterAuthException(
                message = "Router login locked (${waitSec}s remaining)",
                lockoutRemainingSeconds = waitSec,
            )
        }

        val generatedSid = generateSessionId()
        val passwdHash = Sha256.hex(token + profile.password)
        val loginExtra = if (profile.model.commandIds != null) {
            // UUID firmware: the same fields as its web UI, which also sends the challenge token.
            mapOf(
                "username" to JsonPrimitive(profile.username),
                "passwd" to JsonPrimitive(passwdHash),
                "token" to JsonPrimitive(token),
            )
        } else {
            mapOf(
                "username" to JsonPrimitive(profile.username),
                "passwd" to JsonPrimitive(passwdHash),
                "isAutoUpgrade" to JsonPrimitive("1"),
                "isCheckPasswd" to JsonPrimitive("1"),
            )
        }
        val loginReq = ZltProtocol.buildRequest(
            cmd = 100,
            method = "POST",
            sessionId = generatedSid,
            extra = loginExtra,
            commandId = profile.commandId(100, "POST"),
        )
        val loginResp = transport.post(url, loginReq, timeoutMs = 8_000L)
        val loginObj = JsonSanitizer.parseObjectOrNull(loginResp.body)
            ?: throw RouterNetworkException("Invalid login response from ${profile.host}")

        val fail1 = loginObj.str("login_fail")
        val fail2 = loginObj.str("login_fail2")
        if (fail1.equals("fail", ignoreCase = true) || fail2.equals("fail", ignoreCase = true)) {
            val lockSec = (loginObj.intOrNull("login_time") ?: 60)
            val cooldownSec = maxOf(60, lockSec + 5)
            recordCooldown(pKey, cooldownSec)
            rejectedCredsKey = pKey
            clearSession()
            val detail = if (fail2.equals("fail", ignoreCase = true) || lockSec > 0) {
                "Account locked (${lockSec}s). Check username/password."
            } else {
                "Invalid router credentials. Cooldown ${cooldownSec}s active."
            }
            throw RouterAuthException(detail, lockoutRemainingSeconds = cooldownSec, credentialsRejected = true)
        }

        // Some firmware rejects a login with only `success: false` (as a boolean or a string) and no
        // `login_fail` field. Check that before falling back to the generated session ID, or the app
        // would treat the rejection as a login and then report every request as an expired session.
        val auth = loginObj.str("AUTH")
        if (auth.equals("NO_AUTH", ignoreCase = true) || loginObj.boolOrNull("success") == false) {
            recordCooldown(pKey, 60)
            rejectedCredsKey = pKey
            clearSession()
            val routerMessage = loginObj.str("message").takeIf { it.isNotBlank() }
            throw RouterAuthException(
                message = "Router rejected login" + (routerMessage?.let { " ($it)" } ?: ""),
                lockoutRemainingSeconds = 60,
                credentialsRejected = true,
            )
        }
        val returnedSid = loginObj.str("sessionId").ifBlank { generatedSid }

        activeProfileKey = pKey
        sessionId = returnedSid
        rejectedCredsKey = ""
        cooldownCredsKey = ""
        cooldownUntilMs = 0L
        return returnedSid
    }

    private fun recordCooldown(key: String, seconds: Int) {
        cooldownCredsKey = key
        cooldownUntilMs = nowMs() + seconds * 1000L
    }

    private fun generateSessionId(): String {
        val r1 = Random.nextDouble().toString()
        val r2 = Random.nextDouble().toString()
        return Md5.hex(r1) + Md5.hex(r2)
    }

    private fun RouterProfile.commandId(cmd: Int, method: String): String? = model.commandIds?.idFor(cmd, method)

    /** True on UUID firmware when the app knows no ID for this command. */
    private fun RouterProfile.isUnknownCommand(cmd: Int, method: String): Boolean =
        model.commandIds != null && commandId(cmd, method) == null

    private fun credsKey(profile: RouterProfile): String =
        "${profile.host.trim()}|${profile.username}|${profile.password}"
}
