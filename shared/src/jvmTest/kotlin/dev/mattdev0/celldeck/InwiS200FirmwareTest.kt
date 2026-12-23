package dev.mattdev0.celldeck

import dev.mattdev0.celldeck.crypto.Base64Codec
import dev.mattdev0.celldeck.crypto.Sha256
import dev.mattdev0.celldeck.domain.BandLockCodec
import dev.mattdev0.celldeck.domain.CellDeckRepository
import dev.mattdev0.celldeck.domain.ConnectionStatus
import dev.mattdev0.celldeck.domain.ProfilePersistence
import dev.mattdev0.celldeck.domain.RouterIdentityProbe
import dev.mattdev0.celldeck.model.CellLockEntry
import dev.mattdev0.celldeck.model.CommandIds
import dev.mattdev0.celldeck.model.NetworkModes
import dev.mattdev0.celldeck.model.RouterModel
import dev.mattdev0.celldeck.model.RouterProfile
import dev.mattdev0.celldeck.net.HttpResponse
import dev.mattdev0.celldeck.net.RouterHttpTransport
import dev.mattdev0.celldeck.net.ZltProtocol
import dev.mattdev0.celldeck.net.str
import kotlinx.coroutines.test.runTest
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.jsonObject
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

/**
 * Inwi ZLT S200 firmware 8.x names every http.cgi command by UUID and answers a numeric command as
 * unknown (`cmd: -1`, `NO_AUTH`). The data behind the UUIDs has the Orange S200 shapes, so this
 * reuses the S200 fixtures.
 */
class InwiS200FirmwareTest {

    @Test
    fun probeRecognisesUuidFirmwareWithoutLoggingIn() = runTest {
        val transport = InwiFirmwareTransport()

        val probe = RouterIdentityProbe(transport).probe(HOST).getOrThrow()

        assertEquals(RouterModel.S200_V8, probe.model)
        assertEquals("ZLT S200 (firmware 8)", probe.boardType)
        assertEquals("8.1.15.1", probe.firmwareVersion)
        assertEquals("5G(NSA)", probe.networkType)
        assertFalse(transport.sentCredentials)
    }

    @Test
    fun genericProfileUpgradesAndHomeLoadsOverUuidCommands() = runTest {
        val transport = InwiFirmwareTransport()
        val storage = Storage(profile(RouterModel.GENERIC_ZLT))
        val repository = CellDeckRepository(transport, storage, backgroundScope, nowMs = { 1_000L })

        repository.initialize()
        assertEquals(RouterModel.S200_V8, repository.activeProfile.value?.model)
        assertEquals(RouterModel.S200_V8, storage.profile.model)

        transport.requests.clear()
        repository.refreshHome()

        assertEquals(ConnectionStatus.CONNECTED, repository.connectionStatus.value, repository.statusMessage.value)
        assertEquals("5G(NSA)", repository.dashboard.value.networkType)
        assertEquals("n28", repository.dashboard.value.nrBand)

        // Every request names its command by a UUID from the table; nothing numeric goes out.
        assertTrue(transport.requests.all { it["cmd"] is JsonPrimitive && (it["cmd"] as JsonPrimitive).isString })
        assertTrue(transport.requests.all { it.str("cmd") in transport.knownIds })

        // The login carries the challenge token like the web UI, and reads use the router's session ID.
        val login = transport.requests.single { it.str("cmd") == ids(100, "POST") }
        assertEquals(InwiFirmwareTransport.CHALLENGE, login.str("token"))
        assertEquals(Sha256.hex(InwiFirmwareTransport.CHALLENGE + PASSWORD), login.str("passwd"))
        assertFalse("isAutoUpgrade" in login)
        val signalRead = transport.requests.last { it.str("cmd") == ids(1002, "GET") }
        assertEquals(InwiFirmwareTransport.ROUTER_SID, signalRead.str("sessionId"))
    }

    @Test
    fun signalReadsNeighbourCellsFrom1009() = runTest {
        val repository = connectedRepository(InwiFirmwareTransport())

        repository.refreshSignal()

        assertEquals(listOf("4G LTE", "4G LTE", "5G NR"), repository.signal.value.neighbours.map { it.rat })
    }

    @Test
    fun rebootUsesItsUuidWithAFreshWriteToken() = runTest {
        val transport = InwiFirmwareTransport()
        val repository = connectedRepository(transport)

        assertTrue(repository.rebootRouter().isSuccess)

        val reboot = transport.requests.single { it.str("cmd") == ids(6, "POST") }
        assertEquals("POST", reboot.str("method"))
        assertEquals(InwiFirmwareTransport.WRITE_TOKEN, reboot.str("token"))
        assertEquals("2", reboot.str("rebootType"))
        assertEquals(InwiFirmwareTransport.ROUTER_SID, reboot.str("sessionId"))
    }

    @Test
    fun mobileDataSwitchMatchesTheWebUi() = runTest {
        val transport = InwiFirmwareTransport()
        val repository = connectedRepository(transport)
        repository.refreshHome()
        assertTrue(repository.dashboard.value.mobileDataEnabled)

        repository.toggleMobileData(false).getOrThrow()

        val off = transport.requests.single { it.str("cmd") == ids(222, "POST") }
        assertEquals("0", off.str("dialMode"))
        assertEquals(InwiFirmwareTransport.WRITE_TOKEN, off.str("token"))
        assertFalse(repository.dashboard.value.mobileDataEnabled)

        repository.toggleMobileData(true).getOrThrow()

        assertEquals("1", transport.requests.last { it.str("cmd") == ids(222, "POST") }.str("dialMode"))
        assertTrue(repository.dashboard.value.mobileDataEnabled)
    }

    @Test
    fun smsReadsMarksSendsAndDeletesLikeTheWebUi() = runTest {
        val transport = InwiFirmwareTransport()
        val repository = connectedRepository(transport)

        val sms = repository.refreshSms().getOrThrow()

        assertNull(sms.unavailableReason)
        assertEquals(listOf(4, 3), sms.inbox.map { it.index })
        assertEquals("Solde: 20 DH, à bientôt", sms.inbox.first().body)
        assertEquals("Inwi", sms.inbox.first().phoneNumber)
        assertEquals(1, sms.unreadCount)
        assertEquals("Merci", sms.outbox.single().body)

        repository.markSmsRead(4).getOrThrow()
        assertEquals(JsonPrimitive("4"), transport.requests.last { it.str("cmd") == ids(12, "POST") && it.str("method") == "POST" }["index"])
        assertEquals(0, repository.sms.value.unreadCount)

        repository.sendSms("0600000000", "Déjà payé").getOrThrow()
        val sent = transport.requests.single { it.str("cmd") == ids(13, "POST") }
        assertEquals("0600000000", sent.str("phoneNo"))
        assertEquals("Déjà payé", Base64Codec.decodeToString(sent.str("content")))
        assertEquals(InwiFirmwareTransport.WRITE_TOKEN, sent.str("token"))

        repository.deleteSms(index = 3, isOutbox = false).getOrThrow()
        repository.deleteSms(index = null, isOutbox = true, deleteAll = true).getOrThrow()
        val deletes = transport.requests.filter { it.str("cmd") == ids(14, "POST") }
        assertEquals(listOf(JsonPrimitive("3"), JsonPrimitive("DELETE ALL")), deletes.map { it["index"] })
        assertEquals(listOf("0", "1"), deletes.map { it.str("subcmd") })
        assertEquals(listOf(4), repository.sms.value.inbox.map { it.index })
        assertTrue(repository.sms.value.outbox.isEmpty())
    }

    @Test
    fun smsTabSaysUnsupportedInsteadOfAnEmptyInbox() = runTest {
        val transport = InwiFirmwareTransport().apply { smsSupported = false }
        val repository = connectedRepository(transport)
        val bannerBefore = repository.actionBanner.value

        val sms = repository.refreshSms().getOrThrow()

        assertEquals("SMS isn't supported on this router's firmware yet.", sms.unavailableReason)
        assertEquals(sms, repository.sms.value)
        assertEquals(bannerBefore, repository.actionBanner.value)
    }

    @Test
    fun homeShowsMobileDataAndNetworkModeFromTheRouter() = runTest {
        val repository = connectedRepository(InwiFirmwareTransport())

        assertTrue(repository.dashboard.value.mobileDataEnabled)
        assertEquals("1E", repository.dashboard.value.networkModeCode)
        assertEquals("Automatic", repository.dashboard.value.networkModeLabel)
    }

    @Test
    fun networkModeSaveMatchesTheWebUi() = runTest {
        val transport = InwiFirmwareTransport()
        val repository = connectedRepository(transport)

        assertTrue(repository.setNetworkMode("4").isSuccess)

        val save = transport.requests.single { it.str("method") == "POST" && it.str("cmd") == ids(256, "POST") }
        assertEquals("4", save.str("networkMode"))
        assertEquals("1", save.str("redCap"))
        assertEquals("0", save.str("mode5g"))
        assertEquals(InwiFirmwareTransport.WRITE_TOKEN, save.str("token"))
        assertEquals("4", transport.networkMode)
        assertEquals("4", repository.dashboard.value.networkModeCode)
    }

    @Test
    fun networkModeOptionsUseTheRoutersOwnAutoCode() {
        val base = NetworkModes.optionsFor(RouterModel.S200_V8)
        assertEquals(listOf("1E", "C", "4", "2"), base.map { it.code })
        assertEquals(listOf("E", "C", "4", "2"), NetworkModes.optionsFor(RouterModel.S200_V8, "E").map { it.code })
        assertEquals(base, NetworkModes.optionsFor(RouterModel.S200_V8, "4"))
        assertEquals(base, NetworkModes.optionsFor(RouterModel.S200_V8, ""))
    }

    @Test
    fun signalShowsBandAndCellLock() = runTest {
        val repository = connectedRepository(InwiFirmwareTransport())

        repository.refreshSignal()

        assertTrue(repository.capabilities.value.cellLockSupported)
        assertTrue(repository.capabilities.value.bandLockSupported)
        val bands = assertNotNull(repository.bandLock.value)
        assertEquals(listOf(1, 3, 7, 20, 28, 38), bands.supported4gBands)
        assertEquals(listOf(1, 28, 78), bands.supported5gBands)
        assertFalse(bands.band4gEnabled || bands.band5gEnabled)
        assertTrue(bands.locked4gBands.isEmpty() && bands.locked5gBands.isEmpty())
        val lock = assertNotNull(repository.cellLock.value)
        assertFalse(lock.lteLockEnabled)
        assertEquals("Unlocked", lock.lteStatus)
        assertEquals("1300" to "120", lock.currentLteFreq to lock.currentLtePci)
        assertEquals(CellLockEntry("78", "633984", "500"), CellLockEntry(lock.currentNrBand, lock.currentNrFreq, lock.currentNrPci))
    }

    @Test
    fun bandLockMatchesTheWebUi() = runTest {
        val transport = InwiFirmwareTransport()
        val repository = connectedRepository(transport)
        repository.refreshSignal()
        val bands = assertNotNull(repository.bandLock.value)

        repository.saveBandLock(
            bands.copy(band4gEnabled = true, locked4gBands = setOf(3, 20), band5gEnabled = true, locked5gBands = setOf(78)),
        ).getOrThrow()

        val lock = transport.bandLockSaves.single()
        assertEquals("1", lock.str("band4gRadio"))
        assertEquals("80004", lock.str("lock4gBand"))
        assertEquals("1", lock.str("band5gRadio"))
        assertEquals("20000000000000000000", lock.str("lock5gBand"))
        val locked = assertNotNull(repository.bandLock.value)
        assertEquals(setOf(3, 20) to setOf(78), locked.locked4gBands to locked.locked5gBands)
        assertTrue(locked.band4gEnabled && locked.band5gEnabled)

        repository.saveBandLock(locked.copy(band4gEnabled = false, band5gEnabled = false)).getOrThrow()

        assertEquals("0" to "0", transport.bandLockSaves.last().let { it.str("band4gRadio") to it.str("band5gRadio") })
        assertFalse(repository.bandLock.value!!.band4gEnabled || repository.bandLock.value!!.band5gEnabled)
        assertTrue(transport.requests.none { it.str("cmd") == ids(6, "POST") })
    }

    @Test
    fun lockingAndUnlockingA4gCellMatchesTheWebUi() = runTest {
        val transport = InwiFirmwareTransport()
        val repository = connectedRepository(transport)
        repository.refreshSignal()

        repository.saveCellLock(isNr = false, enabled = true, entries = listOf(CellLockEntry(freq = "1300", pci = "120"))).getOrThrow()

        val lock = transport.cellLockSaves.single()
        assertEquals("0", lock.str("subcmd"))
        assertEquals("1", lock.str("lte_lock_sw"))
        assertEquals("1300", lock.str("lte_lock_freq"))
        assertEquals("120", lock.str("lte_lock_pci"))
        assertEquals("3", lock.str("bandValue"))
        assertEquals(InwiFirmwareTransport.WRITE_TOKEN, lock.str("token"))
        assertTrue(lock.keys.none { it.startsWith("nr_") })
        assertEquals("Locked", repository.cellLock.value?.lteStatus)
        assertEquals("Cell lock applied", repository.actionBanner.value)

        repository.saveCellLock(isNr = false, enabled = false, entries = emptyList()).getOrThrow()

        val unlock = transport.cellLockSaves.last()
        assertEquals("0", unlock.str("lte_lock_sw"))
        for (field in listOf("lte_lock_freq", "lte_lock_pci", "bandValue")) {
            assertEquals(JsonPrimitive(""), unlock[field], field)
        }
        assertEquals("Unlocked", repository.cellLock.value?.lteStatus)
        assertTrue(transport.requests.none { it.str("cmd") == ids(6, "POST") })
    }

    @Test
    fun lockingA5gCellSendsItsSubcarrierSpacingWhenKnown() = runTest {
        val transport = InwiFirmwareTransport()
        val repository = connectedRepository(transport)
        repository.refreshSignal()

        repository.saveCellLock(isNr = true, enabled = true, entries = listOf(CellLockEntry("n78", "633984", "500"))).getOrThrow()
        repository.saveCellLock(isNr = true, enabled = true, entries = listOf(CellLockEntry("28", "154570", "7"))).getOrThrow()

        val (current, typed) = transport.cellLockSaves
        assertEquals("1", current.str("subcmd"))
        assertEquals("1", current.str("nr_lock_sw"))
        assertEquals("78", current.str("nr_lock_cell_band"))
        assertEquals("633984", current.str("nr_lock_freq"))
        assertEquals("500", current.str("nr_lock_pci"))
        assertEquals("1", current.str("nr_lock_scs"))
        assertTrue(current.keys.none { it.startsWith("lte_") })
        assertEquals("28", typed.str("nr_lock_cell_band"))
        assertEquals(JsonPrimitive(""), typed["nr_lock_scs"])
    }

    @Test
    fun cellLockRebootsOnlyWhenTheRouterNeedsIt() = runTest {
        val transport = InwiFirmwareTransport().apply { lockNeedsReboot = true }
        val repository = connectedRepository(transport)
        repository.refreshSignal()
        val entry = listOf(CellLockEntry(freq = "1300", pci = "120"))

        repository.saveCellLock(isNr = false, enabled = true, entries = entry).getOrThrow()

        val writes = transport.requests.filter { it.str("method") == "POST" }.map { it.str("cmd") }
        assertEquals(listOf(ids(160, "POST"), ids(6, "POST")), writes.takeLast(2))
        assertEquals("Router is rebooting...", repository.actionBanner.value)

        repository.refreshSignal()
        transport.rejectReboot = true
        val failed = repository.saveCellLock(isNr = false, enabled = false, entries = emptyList())

        assertTrue(failed.isFailure)
        assertEquals(
            "Couldn't apply cell lock: the lock was saved, but the router didn't restart (BUSY). Reboot it to apply the lock",
            repository.actionBanner.value,
        )
    }

    @Test
    fun rejectedCellLockIsReportedAndNeverReboots() = runTest {
        val transport = InwiFirmwareTransport().apply { lockNeedsReboot = true; rejectCellLock = true }
        val repository = connectedRepository(transport)
        repository.refreshSignal()

        val result = repository.saveCellLock(isNr = false, enabled = true, entries = listOf(CellLockEntry(freq = "1300", pci = "120")))

        assertTrue(result.isFailure)
        assertEquals("Couldn't apply cell lock: BUSY", repository.actionBanner.value)
        assertTrue(transport.requests.none { it.str("cmd") == ids(6, "POST") })
    }

    @Test
    fun cellLockListsStayAlignedWhenACellHasNoPci() {
        val reply = """{"cmd":160,"success":true,"lte_lock_sw":"1","lte_lock_freq":"1300,2850","lte_lock_pci":",77","bandValue":"3,7"}"""

        val state = BandLockCodec.parseCmd160(Json.parseToJsonElement(reply).jsonObject)

        assertEquals(listOf(CellLockEntry(freq = "1300", pci = ""), CellLockEntry(freq = "2850", pci = "77")), state.lteEntries)
        assertEquals(mapOf("1300/" to "3", "2850/77" to "7"), state.lteBandByCell)
    }

    @Test
    fun currentCellIsTheMainOneWhenCarriersAreAggregated() = runTest {
        val transport = InwiFirmwareTransport().apply { aggregated = true }
        val repository = connectedRepository(transport)
        repository.refreshSignal()

        val lock = assertNotNull(repository.cellLock.value)
        val lte = CellLockEntry(freq = lock.currentLteFreq, pci = lock.currentLtePci)
        val nr = CellLockEntry(lock.currentNrBand, lock.currentNrFreq, lock.currentNrPci)
        assertEquals(CellLockEntry(freq = "1650", pci = "321"), lte)
        assertEquals(CellLockEntry("78", "649920", "45"), nr)

        repository.saveCellLock(isNr = false, enabled = true, entries = listOf(lte)).getOrThrow()
        repository.saveCellLock(isNr = true, enabled = true, entries = listOf(nr)).getOrThrow()

        val (lteSave, nrSave) = transport.cellLockSaves
        assertEquals("1650", lteSave.str("lte_lock_freq"))
        assertEquals("3", lteSave.str("bandValue"))
        assertEquals("649920", nrSave.str("nr_lock_freq"))
        assertEquals(JsonPrimitive(""), nrSave["nr_lock_scs"])
        assertTrue(transport.requests.none { it.str("cmd") == ids(6, "POST") })
    }

    @Test
    fun everyAggregatedCellKeepsItsOwnBandAndSpacing() {
        val reply = """{"cmd":160,"success":true,"FREQ":"1650+1506+200","PCI":"321+321+321","current_band":"3+3+1",""" +
            """"FREQ_5G":"649920+156510","PCI_5G":"45+17","current_scs_5g":"1+0"}"""

        val state = BandLockCodec.parseCmd160(Json.parseToJsonElement(reply).jsonObject)

        assertEquals(mapOf("1650/321" to "3", "1506/321" to "3", "200/321" to "1"), state.lteBandByCell)
        assertEquals(mapOf("649920/45" to "1", "156510/17" to "0"), state.nrScsByCell)
    }

    @Test
    fun otherRoutersKeepTheirCellLockFields() {
        val lte = BandLockCodec.buildCmd160Payload(false, true, listOf(CellLockEntry(freq = "1300", pci = "120")))
        val nr = BandLockCodec.buildCmd160Payload(true, true, listOf(CellLockEntry("78", "633984", "500")))

        assertEquals(setOf("lte_lock_sw", "lte_lock_freq", "lte_lock_pci"), lte.keys)
        assertEquals(setOf("nr_lock_sw", "nr_lock_cell_band", "nr_lock_freq", "nr_lock_pci"), nr.keys)
    }

    @Test
    fun wifiSettingsReadOverUuidsButSavingIsUnsupported() = runTest {
        val transport = InwiFirmwareTransport()
        val repository = connectedRepository(transport)

        val wifi = repository.refreshWifi().getOrThrow()
        val band24 = assertNotNull(wifi.band24)
        transport.requests.clear()

        val save = repository.saveWifiConfig(band24.copy(ssid = "Renamed"))

        assertTrue(save.isFailure)
        assertTrue(transport.requests.none { it.str("method") == "POST" })
    }

    private suspend fun kotlinx.coroutines.test.TestScope.connectedRepository(
        transport: InwiFirmwareTransport,
    ): CellDeckRepository {
        val repository = CellDeckRepository(transport, Storage(profile(RouterModel.S200_V8)), backgroundScope, nowMs = { 1_000L })
        repository.initialize()
        repository.refreshHome()
        assertEquals(ConnectionStatus.CONNECTED, repository.connectionStatus.value, repository.statusMessage.value)
        return repository
    }

    private fun profile(model: RouterModel) = RouterProfile(
        id = "inwi-fixture", name = "Inwi fixture", host = HOST,
        username = "admin", password = PASSWORD, model = model,
    )

    private companion object {
        const val HOST = "192.0.2.1"
        const val PASSWORD = "fixture-password"
        fun ids(cmd: Int, method: String) = checkNotNull(CommandIds.INWI_S200_V8.idFor(cmd, method))
    }
}

private class Storage(var profile: RouterProfile) : ProfilePersistence {
    override suspend fun loadProfiles() = listOf(profile) to profile.id

    override suspend fun saveProfiles(profiles: List<RouterProfile>, activeId: String?) {
        profile = profiles.single { it.id == activeId }
    }
}

/** Behaves like Inwi S200 firmware 8.x as captured from its web UI. */
private class InwiFirmwareTransport : RouterHttpTransport {
    val requests = mutableListOf<JsonObject>()
    var numericRequests = 0
        private set
    var sentCredentials = false
        private set

    private val reads = listOf(104, 232, 233, 113, 1000, 1001, 1002, 1003, 1005, 1008, 1009, 133, 2, 211, 256, 417, 168, 204, 160, 161, 12)
        .associateBy { checkNotNull(CommandIds.INWI_S200_V8.idFor(it, "GET")) }
    private val writes = listOf(100, 101, 6, 256, 168, 160, 161, 222, 12, 13, 14)
        .associateBy { checkNotNull(CommandIds.INWI_S200_V8.idFor(it, "POST")) }
    val knownIds = reads.keys + writes.keys
    private var activeSid = ""
    var networkMode = "1E"
        private set
    private var dialMode = "1"
    var smsSupported = true
    private val inbox = mutableMapOf(4 to "4 0 Inwi 2026-12-22 18:05:10 Solde: 20 DH, à bientôt", 3 to "3 1 0611111111 2026-12-21 09:00:00 Salut")
    private val outbox = mutableMapOf(1 to "1 1 0611111111 2026-12-21 09:02:00 Merci")
    var lockNeedsReboot = false

    /** Answers in the format a real router (firmware 8.1.23) uses with carrier aggregation. */
    var aggregated = false
    var rejectCellLock = false
    var rejectReboot = false
    val cellLockSaves = mutableListOf<JsonObject>()
    val bandLockSaves = mutableListOf<JsonObject>()

    override suspend fun post(url: String, body: String, timeoutMs: Long): HttpResponse {
        val request = Json.parseToJsonElement(body).jsonObject
        val cmdField = request["cmd"] as JsonPrimitive
        if (!cmdField.isString) {
            numericRequests++
            return ok("""{"success":false,"cmd":-1,"message":"NO_AUTH"}""")
        }
        requests += request
        sentCredentials = sentCredentials || "passwd" in request || "username" in request
        val method = request.str("method")
        val cmd = (if (method == "POST") writes else reads)[cmdField.content]
            ?: return ok("""{"success":false,"cmd":-1,"message":"NO_AUTH"}""")

        when (cmd) {
            1008 -> return ok("""{"cmd":1008,"success":true,"language":"fr","support_hex_string":"0f","user_login_times_limit":"3"}""")
            113 -> return ok("""{"cmd":113,"success":true,"network_type_str":"5G(NSA)","fake_version":"8.1.15.1","uptime":"120"}""")
            104 -> return ok("""{"cmd":104,"success":false,"message":"NO_AUTH"}""")
            232 -> return ok("""{"cmd":232,"success":true,"buffer":"3","token":"$CHALLENGE","netx_login_time":"0"}""")
            100 -> {
                val accepted = request.str("token") == CHALLENGE &&
                    request.str("passwd") == Sha256.hex(CHALLENGE + "fixture-password")
                if (!accepted) return ok("""{"cmd":100,"success":true,"login_fail":"fail","login_times":"1","login_time":"0"}""")
                activeSid = ROUTER_SID
                return ok("""{"cmd":100,"success":true,"user_level":"3","AUTH":"AUTH","sessionId":"$ROUTER_SID"}""")
            }
        }
        if (request.str("sessionId") != activeSid || activeSid.isEmpty()) {
            return ok("""{"cmd":$cmd,"success":false,"message":"NO_AUTH"}""")
        }
        return when (cmd) {
            233 -> ok("""{"cmd":233,"success":true,"token":"$WRITE_TOKEN"}""")
            101 -> ok("""{"cmd":101,"success":true}""")
            6 -> if (rejectReboot) ok("""{"cmd":6,"success":false,"message":"BUSY"}""")
            else if (request.str("token") == WRITE_TOKEN) ok("""{"cmd":6,"success":true}""")
            else ok("""{"cmd":6,"success":false,"message":"token error"}""")
            1000 -> ok(fixture("clients-1000"))
            1001 -> ok(fixture("system-1001"))
            1002 -> ok(fixture("signal-1002-nsa"))
            1003 -> ok(fixture("wifi-1003"))
            1005 -> ok(fixture("status-1005").replaceFirst("{", """{"dialMode":"$dialMode","""))
            222 -> {
                if (request.str("token") != WRITE_TOKEN) return ok("""{"cmd":222,"success":false,"message":"token error"}""")
                dialMode = request.str("dialMode")
                ok("""{"cmd":222,"success":true}""")
            }
            12 -> when {
                !smsSupported -> ok("""{"cmd":12,"success":false,"message":"Parameters of the CMD can't identify"}""")
                method == "POST" -> ok("""{"cmd":12,"success":true,"message":"0"}""")
                else -> {
                    val box = if (request.str("subcmd") == "1") outbox else inbox
                    val list = box.values.joinToString(",") { Base64Codec.encode(it) }
                    ok("""{"cmd":12,"success":true,"sms_total":"${box.size}","sms_list":"$list","receive_full":"0","send_full":"0"}""")
                }
            }
            13 -> ok("""{"cmd":13,"success":true,"message":"0"}""")
            14 -> {
                val box = if (request.str("subcmd") == "1") outbox else inbox
                if (request.str("index") == "DELETE ALL") box.clear() else box.remove(request.str("index").toInt())
                ok("""{"cmd":14,"success":true,"message":"0"}""")
            }
            417 -> ok("""{"cmd":417,"success":true,"wifiStatus":"1"}""")
            256 -> if (method == "POST") {
                if (request.str("token") != WRITE_TOKEN) return ok("""{"cmd":256,"success":false,"message":"token error"}""")
                networkMode = request.str("networkMode")
                ok("""{"cmd":256,"success":true}""")
            } else {
                ok("""{"cmd":256,"success":true,"networkMode":"$networkMode","redCap":"1","mode5g":"0","nw_5g_prio_sw":"0"}""")
            }
            160 -> if (method == "POST") {
                if (rejectCellLock) return ok("""{"cmd":160,"success":false,"message":"BUSY"}""")
                if (request.str("token") != WRITE_TOKEN) return ok("""{"cmd":160,"success":false,"message":"token error"}""")
                cellLockSaves += request
                ok("""{"cmd":160,"success":true}""")
            } else {
                ok(cellLockReply())
            }
            161 -> if (method == "POST") {
                if (request.str("token") != WRITE_TOKEN) return ok("""{"cmd":161,"success":false,"message":"token error"}""")
                bandLockSaves += request
                ok("""{"cmd":161,"success":true}""")
            } else {
                ok(bandLockReply())
            }
            1009 -> ok(fixture("neighbours-1004"))
            133 -> ok("""{"cmd":133,"success":true}""")
            2 -> ok(fixture("wifi-2"))
            211 -> ok(fixture("wifi-211"))
            else -> ok("""{"cmd":$cmd,"success":false,"message":"NO_AUTH"}""")
        }
    }

    /** A real router's reply (firmware 8.1.23), with the last saved lock. */
    private fun bandLockReply(): String {
        val saved = bandLockSaves.lastOrNull()
        return """{"success":true,"cmd":161,"all_band_5g":"20000000000008000001","lock_band_5g":"20000000000008000001",""" +
            """"all_band_4g":"2008080045","lock_band_4g":"20080800C5","all_band_3g":"81","lock_band_3g":"81","all_band_2g":"",""" +
            """"band_5g_switch":"${saved?.str("band5gRadio") ?: "0"}","band_5g_mask":"${saved?.str("lock5gBand") ?: "0"}",""" +
            """"band_4g_switch":"${saved?.str("band4gRadio") ?: "0"}","band_4g_mask":"${saved?.str("lock4gBand") ?: "0"}",""" +
            """"band_3g_switch":"0","band_3g_mask":"0"}"""
    }

    /** The fields the web UI's cell lock page reads, with the last saved lock for each network. */
    private fun cellLockReply(): String {
        val lte = cellLockSaves.lastOrNull { "lte_lock_sw" in it }
        val nr = cellLockSaves.lastOrNull { "nr_lock_sw" in it }
        val fields = mapOf(
            "lockPhy_num" to if (aggregated) "" else "6",
            "lockPhy_isRest" to if (lockNeedsReboot) "1" else if (aggregated) "" else "0",
            "FREQ" to if (aggregated) "1650+1506+200" else "1300",
            "PCI" to if (aggregated) "321+321+321" else "120",
            "current_band" to if (aggregated) "3+3+1" else "3",
            "FREQ_5G" to if (aggregated) "649920+156510" else "633984",
            "PCI_5G" to if (aggregated) "45+17" else "500",
            "current_band_5g" to if (aggregated) "78+28" else "78",
            "current_scs_5g" to if (aggregated) "" else "1",
            "lock_4g_flag" to (lte?.str("lte_lock_sw") ?: "0"), "lock_5g_flag" to (nr?.str("nr_lock_sw") ?: "0"),
        ) + listOf("lte_lock_sw", "lte_lock_freq", "lte_lock_pci", "bandValue").associateWith { lte?.str(it).orEmpty() } +
            listOf("nr_lock_sw", "nr_lock_cell_band", "nr_lock_freq", "nr_lock_pci", "nr_lock_scs")
                .associateWith { nr?.str(it).orEmpty() }
        return JsonObject(fields.mapValues { JsonPrimitive(it.value) } + ("success" to JsonPrimitive(true)) + ("cmd" to JsonPrimitive(160)))
            .toString()
    }

    private fun ok(body: String) = HttpResponse(200, body)

    private fun fixture(name: String): String =
        checkNotNull(InwiS200FirmwareTest::class.java.getResource("/s200/$name.json")).readText()

    companion object {
        const val CHALLENGE = "0123456789abcdef0123456789abcdef"
        const val ROUTER_SID = "f00dfeedf00dfeedf00dfeedf00dfeedf00dfeedf00dfeedf00dfeedf00dfeed"
        const val WRITE_TOKEN = "write-token-1"
    }
}
