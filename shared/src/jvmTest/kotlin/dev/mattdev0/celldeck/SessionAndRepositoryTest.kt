package dev.mattdev0.celldeck

import dev.mattdev0.celldeck.crypto.Sha256
import dev.mattdev0.celldeck.domain.CellDeckRepository
import dev.mattdev0.celldeck.domain.ConnectionStatus
import dev.mattdev0.celldeck.domain.ProfilePersistence
import dev.mattdev0.celldeck.domain.RouterIdentityProbe
import dev.mattdev0.celldeck.domain.RouterSession
import dev.mattdev0.celldeck.domain.SpeedEstimator
import dev.mattdev0.celldeck.model.BandLockState
import dev.mattdev0.celldeck.model.CellLockEntry
import dev.mattdev0.celldeck.model.DashboardState
import dev.mattdev0.celldeck.model.NetworkModes
import dev.mattdev0.celldeck.model.RouterModel
import dev.mattdev0.celldeck.model.RouterProfile
import dev.mattdev0.celldeck.model.WifiBandConfig
import dev.mattdev0.celldeck.net.HttpResponse
import dev.mattdev0.celldeck.net.JsonSanitizer
import dev.mattdev0.celldeck.net.RouterAuthException
import dev.mattdev0.celldeck.net.RouterHttpTransport
import dev.mattdev0.celldeck.net.intOrNull
import dev.mattdev0.celldeck.net.str
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.test.runTest
import kotlinx.coroutines.withTimeout
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertIs
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

private class FakeRouterTransport : RouterHttpTransport {
    var currentModelBoard = "ZLT X17U"
    var currentDeviceSn = "X17U860480087376532"
    var currentPlmn = "62130"
    var expectedUser = "admin"
    var expectedPass = "admin"
    var loginAttempts = 0
    /** When set, cmd 100 answers with this body instead of checking the credentials. */
    var loginRejectionBody: String? = null
    var writeTokensIssued = 0
    var failNextWithNoAuth = false
    var rejectWrites = false
    var currentNetworkMode = "C"
    var rxBytes = 20_000_000L
    var txBytes = 5_000_000L
    var cmd18Supported = true
    val requestedCmds = mutableListOf<Int>()
    val recordedPosts = mutableListOf<Pair<Int, String>>()

    private var activeSid = "VALID_SID_123"
    private var lastWriteToken = "WRITE_TOK_1"

    override suspend fun post(url: String, body: String, timeoutMs: Long): HttpResponse {
        val obj = JsonSanitizer.parseObjectOrNull(body)!!
        val cmd = obj.intOrNull("cmd") ?: -1
        requestedCmds += cmd
        val method = obj.str("method")
        val sid = obj.str("sessionId")
        recordedPosts.add(cmd to body)

        if (cmd == 80) {
            return ok(
                """{"success":true,"cmd":80,"board_type":"$currentModelBoard","real_device":"$currentModelBoard","idu_dev_type":"ZLT W154R PLUS","PLMN":"$currentPlmn","device_sn":"$currentDeviceSn","web_logo_path":"logo_mtn.png"}""",
            )
        }
        if (cmd == 113) {
            return ok(
                """{"success":true,"cmd":113,"network_type_str":"5G(NSA)","signal_lvl":"5","sim_status":"1","data_switch":"1","network_operator":"MTN-NG","fake_version":"4.2.3","board_type":"$currentModelBoard"}""",
            )
        }
        if (cmd == 232) {
            return ok("""{"success":true,"cmd":232,"buffer":"3","token":"CHALLENGE_TOK","netx_login_time":"100"}""")
        }
        if (cmd == 100) {
            loginAttempts++
            loginRejectionBody?.let { return ok(it) }
            val user = obj.str("username")
            val passHash = obj.str("passwd")
            val expectedHash = Sha256.hex("CHALLENGE_TOK$expectedPass")
            return if (user == expectedUser && passHash == expectedHash) {
                activeSid = sid.ifBlank { "VALID_SID_123" }
                ok("""{"success":true,"cmd":100,"sessionId":"$activeSid","user_level":"3","AUTH":"AUTH"}""")
            } else {
                ok("""{"success":true,"cmd":100,"login_fail":"fail","login_fail2":"fail","login_times":"3","login_time":"300"}""")
            }
        }
        if (cmd == 101) {
            return ok("""{"success":true,"cmd":101}""")
        }

        if (sid != activeSid || failNextWithNoAuth) {
            failNextWithNoAuth = false
            return ok("""{"success":false,"cmd":$cmd,"message":"NO_AUTH"}""")
        }

        if (rejectWrites && method == "POST" && cmd != 233) {
            // Some firmware sends "success" as a string; it must still count as a failure.
            return ok("""{"success":"false","cmd":$cmd,"message":"BUSY"}""")
        }

        if (cmd == 233) {
            writeTokensIssued++
            lastWriteToken = "WRITE_TOK_$writeTokensIssued"
            return ok("""{"success":true,"cmd":233,"token":"$lastWriteToken"}""")
        }

        return when (cmd) {
            205 -> ok(
                """{"success":true,"cmd":205,"RSRP":"-59","RSRP_5G":"-80","SINR":"3","SINR_5G":"4","currentband":"3+7","currentband_5g":"78","bandwidth":"10+20","bandwidth_5g":"100","network_type_str":"5G(NSA)","network_operator":"MTN-NG","signal_lvl":"5","flow_dl":"100.0","flow_ul":"20.0","mon_total_flow":"27826.35","onlineDuration":"0-3-23-34"}""",
            )
            402 -> ok(
                """{"success":true,"cmd":402,"lanIp":"192.168.0.1","wan_ip":"10.107.105.233","ssid24":"MTN-2.4G","ssid58":"ICHIGO-5GHZ","wifi24gSwitch":"1","wifi58gSwitch":"1","dhcp_list_info":[{"mac":"1a:1c:9e:1d:f1:c1","ip":"192.168.0.175","hostname":"Pixel-6","interface":"wlan"}]}""",
            )
            207 -> ok(
                """{"success":true,"cmd":207,"uptime":"12278","cpu_usage":"4.57","device_temperature":"45","memory":"167264 kB, 14200 kB","memoryFree":"14172 kB","board_type":"$currentModelBoard","idu_dev_type":"ZLT W154R PLUS","real_fwversion":"4.2.3","idu_firmware_version":"1.2.9"}""",
            )
            18 -> if (cmd18Supported) {
                ok("""{"success":true,"cmd":18,"rxBytes":"$rxBytes","txBytes":"$txBytes","uptime":"12279"}""")
            } else {
                // Live X17U firmware rejects cmd 18 like this.
                ok("""{"success":false,"cmd":18,"message":"Parameters of the CMD can't identify"}""")
            }
            133 -> ok("""{"success":true,"cmd":133,"wan_rx_bytes":"$rxBytes","wan_tx_bytes":"$txBytes","netWanRxRate":""}""")
            218 -> {
                if (method == "POST") {
                    assertEquals(lastWriteToken, obj.str("token"))
                    currentNetworkMode = obj.str("networkMode").ifBlank { currentNetworkMode }
                    ok("""{"success":true,"cmd":218,"message":"0"}""")
                } else {
                    ok("""{"success":true,"cmd":218,"networkMode":"$currentNetworkMode","flightMode":"0","dialMode":"1"}""")
                }
            }
            222 -> {
                if (method == "POST") {
                    assertEquals(lastWriteToken, obj.str("token"))
                }
                ok("""{"success":true,"cmd":222,"data_switch":"1","dialMode":"1","message":"0"}""")
            }
            224 -> ok("""{"success":true,"cmd":224,"wlan24g_wifi_info":[]}""")
            225 -> ok("""{"success":true,"cmd":225,"wlan5g_wifi_info":[{"mac":"1A:1C:9E:1D:F1:C1","rssi":"-58","txrate":"7","rxrate":"0","ssid":"ICHIGO-5GHZ"}]}""")
            160 -> ok("""{"success":false,"cmd":160,"message":"LIMITED_ACCESS"}""")
            161 -> HttpResponse(200, "") // Matches live X17U empty response!
            6 -> {
                assertEquals(lastWriteToken, obj.str("token"))
                ok("""{"success":true,"cmd":6}""")
            }
            else -> ok("""{"success":true,"cmd":$cmd}""")
        }
    }

    private fun ok(body: String) = HttpResponse(200, body)
}

private class InMemoryPersistence(
    initial: List<RouterProfile> = emptyList(),
    initialActive: String? = null,
) : ProfilePersistence {
    var savedProfiles = initial
    var savedActiveId = initialActive

    override suspend fun loadProfiles(): Pair<List<RouterProfile>, String?> =
        savedProfiles to savedActiveId

    override suspend fun saveProfiles(profiles: List<RouterProfile>, activeId: String?) {
        savedProfiles = profiles
        savedActiveId = activeId
    }
}

class SessionAndRepositoryTest {

    @Test
    fun identityProbeDetectsX17uWithoutLogin() = runTest {
        val transport = FakeRouterTransport()
        val probe = RouterIdentityProbe(transport).probe("192.168.0.1").getOrThrow()
        assertEquals(RouterModel.X17U, probe.model)
        assertEquals("MTN-NG", probe.operatorName)
        assertEquals("ZLT W154R PLUS", probe.iduModel)
        assertEquals(0, transport.loginAttempts)
    }

    @Test
    fun sessionPreventsLockoutRetrySpamAndRecoversFromNoAuth() = runTest {
        val transport = FakeRouterTransport()
        var now = 1_000L
        val session = RouterSession(transport, nowMs = { now })

        val badProfile = RouterProfile("1", "Bad", "192.168.0.1", "admin", "wrong")
        val firstFail = runCatching { session.getJson(badProfile, 205) }.exceptionOrNull()
        assertTrue(firstFail is RouterAuthException)
        assertEquals(1, transport.loginAttempts)
        assertTrue(session.currentCooldownRemainingSeconds(badProfile) >= 300)

        // Second attempt during cooldown must NOT hit cmd 100 again!
        now += 10_000L
        val secondFail = runCatching { session.getJson(badProfile, 205) }.exceptionOrNull()
        assertTrue(secondFail is RouterAuthException)
        assertEquals(1, transport.loginAttempts)

        // Good credentials work immediately and inject cmd 233 write token on POST.
        val goodProfile = RouterProfile("1", "X17U", "192.168.0.1", "admin", "admin", RouterModel.X17U)
        val resp = session.postJsonWithToken(goodProfile, 222, extra = buildJsonObject { put("dialMode", "1") }.toMap())
        assertEquals("0", resp.str("message"))
        assertEquals(1, transport.writeTokensIssued)

        // NO_AUTH triggers single automatic re-login and succeeds.
        transport.failNextWithNoAuth = true
        val recovered = session.getJson(goodProfile, 205)
        assertEquals("5G(NSA)", recovered.str("network_type_str"))
    }

    @Test
    fun speedEstimatorHandlesByteDeltaAndFlowWindow() {
        val est = SpeedEstimator(windowMs = 10_000L)
        // X17U uses cmd 18 byte deltas: 10 MB in 2 seconds = 40 Mbps
        est.update(RouterModel.X17U, 1_000L, 1_000_000L, 500_000L, null, null)
        val s1 = est.update(RouterModel.X17U, 3_000L, 11_000_000L, 1_500_000L, null, null)
        assertEquals(40.0, s1.downMbps, 0.01)
        assertEquals(4.0, s1.upMbps, 0.01)

        // X20 uses 10s sliding flow_dl/flow_ul window
        est.reset()
        est.update(RouterModel.X20, 0L, 0L, 0L, 100.0, 10.0)
        val s2 = est.update(RouterModel.X20, 5_000L, 0L, 0L, 125.0, 15.0)
        assertEquals(40.0, s2.downMbps, 0.01)
        assertEquals(8.0, s2.upMbps, 0.01)
    }

    @Test
    fun x17uHomeShowsLiveSpeedAndSessionTotalsFromByteCounters() = runTest {
        val transport = FakeRouterTransport()
        val x17u = RouterProfile(
            id = "x17u",
            name = "MTN X17U",
            host = "192.168.0.1",
            username = "admin",
            password = "admin",
            model = RouterModel.X17U,
            deviceSn = "X17U860480087376532",
            operatorName = "MTN-NG",
        )
        var now = 5_000L
        val scope = CoroutineScope(SupervisorJob() + Dispatchers.Unconfined)
        val repo = CellDeckRepository(transport, InMemoryPersistence(listOf(x17u), "x17u"), scope, nowMs = { now })
        repo.initialize()
        repo.refreshHome()
        assertEquals(20_000_000L, repo.dashboard.value.sessionRxBytes)

        transport.rxBytes += 3_000_000L
        transport.txBytes += 750_000L
        now += 3_000L
        repo.refreshHome()

        assertEquals(8.0, repo.dashboard.value.downMbps, 0.01)
        assertEquals(2.0, repo.dashboard.value.upMbps, 0.01)
        assertEquals(23_000_000L, repo.dashboard.value.sessionRxBytes)
        assertEquals(5_750_000L, repo.dashboard.value.sessionTxBytes)
        assertEquals(27826.35, repo.dashboard.value.monthlyTotalMb!!, 0.01)
    }

    @Test
    fun speedFollowsCountersThatOnlyUpdateEveryFewSeconds() {
        // Recorded on a live X17U during a 2 MB/s (16.8 Mbit/s) download: CellDeck polls every
        // ~3.7 s, but the router refreshes wan_rx_bytes only every 7-11 s.
        val trace = listOf(
            0L to 754_802_611L, 2_700L to 754_802_611L, 6_300L to 756_703_453L, 10_000L to 756_703_453L,
            13_700L to 756_703_453L, 17_400L to 771_006_481L, 21_100L to 771_006_481L, 24_700L to 790_725_756L,
            28_400L to 790_725_756L, 32_200L to 790_725_756L, 35_900L to 813_085_483L, 39_600L to 813_085_483L,
            43_300L to 813_085_483L, 47_000L to 834_156_933L,
        )
        val est = SpeedEstimator()
        val readings = trace.map { (t, rx) -> t to est.update(RouterModel.X17U, t, rx, rx / 20, null, null).downMbps }

        val duringDownload = readings.filter { (t, _) -> t >= 17_400L }
        assertTrue(duringDownload.all { (_, mbps) -> mbps in 10.0..25.0 }, "no zeros or spikes: $duringDownload")
        assertEquals(15.2, readings.last().second, 0.1)

        // Traffic stops: the speed is kept for 1.5x the longest recent gap (11.2 s here), then drops to 0.
        assertEquals(15.2, est.update(RouterModel.X17U, 60_000L, 834_156_933L, 834_156_933L / 20, null, null).downMbps, 0.1)
        assertEquals(0.0, est.update(RouterModel.X17U, 64_000L, 834_156_933L, 834_156_933L / 20, null, null).downMbps)
    }

    @Test
    fun x17uFallsBackToCmd133WhenCmd18IsUnknown() = runTest {
        val transport = FakeRouterTransport().apply { cmd18Supported = false }
        val x17u = RouterProfile(
            id = "x17u",
            name = "MTN X17U",
            host = "192.168.0.1",
            username = "admin",
            password = "admin",
            model = RouterModel.X17U,
            deviceSn = "X17U860480087376532",
            operatorName = "MTN-NG",
        )
        var now = 5_000L
        val scope = CoroutineScope(SupervisorJob() + Dispatchers.Unconfined)
        val repo = CellDeckRepository(transport, InMemoryPersistence(listOf(x17u), "x17u"), scope, nowMs = { now })
        repo.initialize()
        repo.refreshHome()
        assertEquals(20_000_000L, repo.dashboard.value.sessionRxBytes)
        val cmd18Requests = transport.requestedCmds.count { it == 18 }

        transport.rxBytes += 3_000_000L
        transport.txBytes += 750_000L
        now += 3_000L
        repo.refreshHome()
        now += 3_000L
        repo.refreshHome()

        assertEquals(cmd18Requests, transport.requestedCmds.count { it == 18 }, "cmd 18 is not retried once rejected")
        // The counters did not move on the last poll, so the last measured speed is kept.
        assertEquals(8.0, repo.dashboard.value.downMbps, 0.01)
        assertEquals(23_000_000L, repo.dashboard.value.sessionRxBytes)
        assertEquals(5_750_000L, repo.dashboard.value.sessionTxBytes)

        transport.rxBytes += 12_000_000L
        transport.txBytes += 1_500_000L
        now += 3_000L
        repo.refreshHome()
        assertEquals(16.0, repo.dashboard.value.downMbps, 0.01)
        assertEquals(2.0, repo.dashboard.value.upMbps, 0.01)
    }

    @Test
    fun repositoryHidesLocksWhenRestrictedAndDetectsMismatch() = runTest {
        val transport = FakeRouterTransport()
        val x17u = RouterProfile(
            id = "x17u",
            name = "MTN X17U",
            host = "192.168.0.1",
            username = "admin",
            password = "admin",
            model = RouterModel.X17U,
            deviceSn = "X17U860480087376532",
            operatorName = "MTN-NG",
        )
        val persistence = InMemoryPersistence(listOf(x17u), "x17u")
        val scope = CoroutineScope(SupervisorJob() + Dispatchers.Unconfined)
        val repo = CellDeckRepository(transport, persistence, scope, nowMs = { 5_000L })

        repo.initialize()
        assertNull(repo.mismatch.value)

        repo.refreshHome()
        assertEquals(ConnectionStatus.CONNECTED, repo.connectionStatus.value)
        assertEquals("5G(NSA)", repo.dashboard.value.networkType)
        assertEquals("B3 + B7", repo.dashboard.value.lteBands)
        assertEquals("n78", repo.dashboard.value.nrBand)
        assertEquals(45, repo.dashboard.value.temperatureC)
        assertEquals(1, repo.devices.value.size)

        // Capabilities probed once: X17U admin returns LIMITED_ACCESS on 160 & empty on 161 -> both hidden!
        assertTrue(repo.capabilities.value.bandLockProbed)
        assertTrue(repo.capabilities.value.cellLockProbed)
        assertFalse(repo.capabilities.value.bandLockSupported)
        assertFalse(repo.capabilities.value.cellLockSupported)
        assertFalse(repo.capabilities.value.anyLockSupported)

        // Now simulate Wi-Fi handoff to X20 sharing 192.168.0.1: login must be blocked!
        val attemptsBefore = transport.loginAttempts
        transport.currentModelBoard = "ZLT X20"
        transport.currentDeviceSn = "X20_OTHER_SN"
        repo.onNetworkChanged("192.168.0.1")

        assertNotNull(repo.mismatch.value)
        assertEquals(ConnectionStatus.MISMATCH_BLOCKED, repo.connectionStatus.value)
        repo.refreshHome()
        assertEquals(attemptsBefore, transport.loginAttempts)

        scope.cancel()
    }

    @Test
    fun networkModesAndIosBridgeWorkEndToEnd() = runBlocking {
        assertEquals(listOf("E", "C", "4", "6"), NetworkModes.optionsFor(RouterModel.X17U).map { it.code })
        assertEquals(listOf("1E", "C", "10", "4", "6"), NetworkModes.optionsFor(RouterModel.X20).map { it.code })

        val transport = FakeRouterTransport()
        val x17u = RouterProfile("x17u", "MTN X17U", "192.168.0.1", "admin", "admin", RouterModel.X17U)
        val persistence = object : IosProfilePersistence {
            private var saved = listOf(x17u)
            private var active: String? = "x17u"
            override suspend fun loadProfiles() = SavedProfilesSnapshot(saved, active)
            override suspend fun saveProfiles(profiles: List<RouterProfile>, activeId: String?) {
                saved = profiles
                active = activeId
            }
        }
        val bridge = CellDeckIosBridge(transport, persistence)

        assertTrue(bridge.initialize())
        bridge.refreshHome()

        val dashDeferred = CompletableDeferred<DashboardState>()
        val sub = bridge.observeDashboard { state ->
            if (state.networkModeCode.isNotEmpty() && !dashDeferred.isCompleted) {
                dashDeferred.complete(state)
            }
        }
        val latestDash = withTimeout(3_000L) { dashDeferred.await() }
        assertEquals("C", latestDash.networkModeCode)
        assertEquals("5G NSA Only", latestDash.networkModeLabel)

        val modeRes = bridge.setNetworkMode("4")
        assertTrue(modeRes.ok)
        assertEquals("4", transport.currentNetworkMode)

        val toggleRes = bridge.toggleMobileData(false)
        assertTrue(toggleRes.ok)

        val probeRes = bridge.probeHost("192.168.0.1")
        assertNotNull(probeRes.probe)
        assertEquals(RouterModel.X17U, probeRes.probe.model)

        sub.close()
        bridge.dispose()
    }

    private fun x17uRepo(
        transport: FakeRouterTransport,
        password: String = "admin",
        now: () -> Long = { 5_000L },
    ): Pair<CellDeckRepository, CoroutineScope> {
        val profile = RouterProfile("x17u", "MTN X17U", "192.168.0.1", "admin", password, RouterModel.X17U)
        val scope = CoroutineScope(SupervisorJob() + Dispatchers.Unconfined)
        val repo = CellDeckRepository(transport, InMemoryPersistence(listOf(profile), "x17u"), scope, now)
        return repo to scope
    }

    @Test
    fun rejectedPasswordPausesAutomaticLoginsUntilRetry() = runTest {
        val transport = FakeRouterTransport()
        var now = 1_000L
        val (repo, scope) = x17uRepo(transport, password = "wrong", now = { now })
        repo.initialize()

        repo.refreshHome()
        assertEquals(1, transport.loginAttempts)
        assertEquals(ConnectionStatus.LOCKOUT_COOLDOWN, repo.connectionStatus.value)

        // Long after the cooldown, polling and other screens must not retry the rejected password.
        now += 3_600_000L
        repo.refreshHome()
        repo.refreshSignal()
        assertEquals(1, transport.loginAttempts)
        assertEquals(ConnectionStatus.AUTH_ERROR, repo.connectionStatus.value)

        // An explicit Retry tries exactly once more.
        repo.retryConnection()
        assertEquals(2, transport.loginAttempts)

        // Saving the corrected password reconnects.
        val fixed = repo.activeProfile.value!!.copy(password = "admin")
        assertTrue(repo.saveAndSelectProfile(fixed).isSuccess)
        assertEquals(ConnectionStatus.CONNECTED, repo.connectionStatus.value)
        scope.cancel()
    }

    @Test
    fun failedActionsReportTheReasonInTheBanner() = runTest {
        val transport = FakeRouterTransport()
        val (repo, scope) = x17uRepo(transport)
        repo.initialize()
        repo.refreshHome()
        transport.rejectWrites = true

        assertTrue(repo.setNetworkMode("4").isFailure)
        assertEquals("Couldn't change network mode: BUSY", repo.actionBanner.value)
        assertEquals("C", transport.currentNetworkMode)

        assertTrue(repo.rebootRouter().isFailure)
        assertEquals("Couldn't reboot the router: BUSY", repo.actionBanner.value)
        scope.cancel()
    }

    @Test
    fun invalidWritesNeverReachTheRouter() = runTest {
        val transport = FakeRouterTransport()
        val (repo, scope) = x17uRepo(transport)
        repo.initialize()
        repo.refreshHome()
        val postsBefore = transport.recordedPosts.size

        val weakWifi = WifiBandConfig(
            is5GHz = true, enabled = true, ssid = "Home", password = "short",
            broadcastSsid = true, authType = "2", wifiSames = "0", wifiWmm = "1",
        )
        assertTrue(repo.saveWifiConfig(weakWifi).isFailure)
        assertTrue(repo.saveBandLock(BandLockState(band5gEnabled = true, supported5gBands = listOf(78))).isFailure)
        assertTrue(
            repo.saveCellLock(isNr = false, enabled = true, entries = listOf(CellLockEntry(freq = "abc", pci = "1")))
                .isFailure,
        )
        assertEquals(postsBefore, transport.recordedPosts.size)
        assertEquals("Couldn't apply cell lock: EARFCN must be a number", repo.actionBanner.value)
        scope.cancel()
    }

    @Test
    fun loginRejectedOnlyBySuccessFalseIsNotTreatedAsSession() = runTest {
        val rejections = listOf(
            """{"success":false,"cmd":100,"message":"NO_AUTH"}""" to "Router rejected login (NO_AUTH)",
            """{"success":"false","cmd":100}""" to "Router rejected login",
        )
        for ((rejection, expectedMessage) in rejections) {
            val transport = FakeRouterTransport().apply { loginRejectionBody = rejection }
            var now = 1_000L
            val session = RouterSession(transport, nowMs = { now })
            val profile = RouterProfile("1", "S200", "192.168.1.1", "admin", "admin", RouterModel.S200)

            val fail = assertIs<RouterAuthException>(runCatching { session.getJson(profile, 1002) }.exceptionOrNull())
            assertEquals(expectedMessage, fail.message)
            assertTrue(fail.credentialsRejected)
            assertEquals(1, transport.loginAttempts)
            assertFalse(1002 in transport.requestedCmds, "no data request may go out without a session")

            // Past the cooldown, background refreshes still must not resend the rejected login.
            now += 120_000L
            assertIs<RouterAuthException>(runCatching { session.getJson(profile, 1002) }.exceptionOrNull())
            assertEquals(1, transport.loginAttempts)

            // Retry logs in again, and a login the router accepts gives a working session.
            transport.loginRejectionBody = null
            session.allowLoginRetry()
            assertEquals("-59", session.getJson(profile, 205).str("RSRP"))
            assertEquals(2, transport.loginAttempts)
        }
    }
}
