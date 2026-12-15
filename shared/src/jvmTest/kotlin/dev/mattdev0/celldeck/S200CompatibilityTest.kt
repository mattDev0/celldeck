package dev.mattdev0.celldeck

import dev.mattdev0.celldeck.crypto.Base64Codec
import dev.mattdev0.celldeck.domain.CellDeckRepository
import dev.mattdev0.celldeck.domain.ConnectionStatus
import dev.mattdev0.celldeck.domain.ProfilePersistence
import dev.mattdev0.celldeck.domain.RouterIdentityProbe
import dev.mattdev0.celldeck.domain.SpeedEstimator
import dev.mattdev0.celldeck.domain.SpeedSample
import dev.mattdev0.celldeck.model.ConnectionInterface
import dev.mattdev0.celldeck.model.NeighbourCell
import dev.mattdev0.celldeck.model.NetworkModes
import dev.mattdev0.celldeck.model.RouterCommands
import dev.mattdev0.celldeck.model.RouterModel
import dev.mattdev0.celldeck.model.RouterProfile
import dev.mattdev0.celldeck.model.WifiState
import dev.mattdev0.celldeck.net.HttpResponse
import dev.mattdev0.celldeck.net.RouterAuthException
import dev.mattdev0.celldeck.net.RouterHttpTransport
import dev.mattdev0.celldeck.net.RouterNetworkException
import dev.mattdev0.celldeck.net.ZltProtocol
import dev.mattdev0.celldeck.net.intOrNull
import dev.mattdev0.celldeck.net.str
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.async
import kotlinx.coroutines.test.runTest
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.jsonObject
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertIs
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

class S200CompatibilityTest {
    @Test
    fun olderModelsKeepTheirCommandMapAndS200CanBeSerialized() {
        val legacy = RouterCommands(
            signal = 205, traffic = 18, system = 207, clients = 402,
            wifiClients24 = 224, wifiClients5 = 225, neighbours = 342,
        )
        for (model in listOf(RouterModel.X17U, RouterModel.X17M, RouterModel.X20, RouterModel.GENERIC_ZLT)) {
            assertEquals(legacy, model.commands)
        }
        assertFalse(RouterModel.S200.usesFlowWindowSpeed)
        assertEquals(listOf("E", "2", "4", "40", "20", "6"), NetworkModes.optionsFor(RouterModel.S200).map { it.code })
        val s200Current = NetworkModes.optionsFor(RouterModel.S200, "1E")
        assertEquals(listOf("1E", "E", "2", "4", "40", "20", "6"), s200Current.map { it.code })
        assertEquals("Current mode", s200Current.first().shortLabel)
        assertEquals(NetworkModes.labelFor("6"), s200Current.last().label)
        assertEquals(NetworkModes.optionsFor(RouterModel.X17U), NetworkModes.optionsFor(RouterModel.X17U, "1E"))
        assertEquals(RouterModel.S200, RouterModel.detect("Darbox 5G S200"))
        assertEquals(RouterModel.GENERIC_ZLT, RouterModel.detect("S2000"))
        val saved = profile()
        assertEquals(saved, Json.decodeFromString<RouterProfile>(Json.encodeToString(saved)))
    }

    @Test
    fun identityFallsBackTo1008WithoutCredentialsAndUpgradesGenericProfile() = runTest {
        val transport = FixtureRouterTransport()
        val original = profile(RouterModel.GENERIC_ZLT)
        val persistence = ProfileStorage(original)
        val repository = CellDeckRepository(transport, persistence, backgroundScope, nowMs = { 1_000L })

        repository.initialize()

        assertNull(repository.mismatch.value)
        assertEquals(original.copy(model = RouterModel.S200), repository.activeProfile.value)
        assertEquals(repository.activeProfile.value, persistence.profile)
        assertEquals(setOf(80, 113, 1008), transport.commands.toSet())
        assertEquals(3, transport.commands.size)
        assertFalse(transport.sentAuthentication)
    }

    @Test
    fun genericUpgradeCannotOverwriteAnotherProfileSelection() = runTest {
        val generic = profile(RouterModel.GENERIC_ZLT)
        val other = profile().copy(id = "fixture-other", host = "192.0.2.253")
        val upgradeStarted = CompletableDeferred<Unit>()
        val finishUpgrade = CompletableDeferred<Unit>()
        val persistedIds = mutableListOf<String?>()
        val storage = object : ProfilePersistence {
            override suspend fun loadProfiles() = listOf(generic, other) to generic.id

            override suspend fun saveProfiles(profiles: List<RouterProfile>, activeId: String?) {
                if (activeId == generic.id) {
                    upgradeStarted.complete(Unit)
                    finishUpgrade.await()
                }
                persistedIds += activeId
            }
        }
        val repository = CellDeckRepository(FixtureRouterTransport(), storage, backgroundScope, nowMs = { 1_000L })
        val initialize = async { repository.initialize() }
        upgradeStarted.await()
        val selectionStarted = CompletableDeferred<Unit>()
        val selection = async {
            selectionStarted.complete(Unit)
            repository.selectProfile(other.id)
        }
        selectionStarted.await()
        finishUpgrade.complete(Unit)
        initialize.await()
        selection.await()

        assertEquals(listOf<String?>(generic.id, other.id), persistedIds.toList())
        assertEquals(other, repository.activeProfile.value)
        assertEquals(RouterModel.S200, repository.profiles.value.first { it.id == generic.id }.model)
    }

    @Test
    fun authenticationErrorsDoNotIdentifyAnotherRouter() = runTest {
        val transport = FixtureRouterTransport()
        transport.responses[1008] = """{"cmd":1008,"success":false,"message":"NO_AUTH","board_type":"ZLT X17U"}"""
        val original = profile()
        val repository = CellDeckRepository(transport, ProfileStorage(original), backgroundScope, nowMs = { 1_000L })

        repository.initialize()

        assertTrue(RouterIdentityProbe(transport).probe(original.host).isFailure)
        assertNull(repository.mismatch.value)
        assertEquals(original, repository.activeProfile.value)
        assertFalse(transport.sentAuthentication)
    }

    @Test
    fun oneHomeRefreshUsesOne1002ForDashboardSignalAndTraffic() = runTest {
        val transport = FixtureRouterTransport()
        val repository = CellDeckRepository(transport, ProfileStorage(profile()), backgroundScope, nowMs = { 1_000L })
        repository.initialize()
        transport.commands.clear()

        repository.refreshHome()

        val dashboard = repository.dashboard.value
        assertEquals(ConnectionStatus.CONNECTED, repository.connectionStatus.value)
        assertEquals("5G(NSA)", dashboard.networkType)
        assertEquals("1E", dashboard.networkModeCode)
        assertEquals("Automatic", dashboard.networkModeLabel)
        assertEquals("Orange", dashboard.operatorName)
        assertEquals("n28", dashboard.nrBand)
        assertEquals(-91, repository.signal.value.nr.rsrpDbm)
        assertEquals("2.1.13", dashboard.deviceInfo.firmwareVersion)
        assertEquals("7.823.910A", dashboard.deviceInfo.hardwareVersion)
        assertEquals("1000 Mbps", dashboard.deviceInfo.linkSpeedMbps)
        assertEquals("192.0.2.1", dashboard.wanIp)
        assertEquals("192.0.2.254", dashboard.lanIp)
        assertEquals(1_000_000L, dashboard.sessionRxBytes)
        assertEquals(250_000L, dashboard.sessionTxBytes)
        assertTrue(dashboard.mobileDataEnabled)
        assertTrue(dashboard.wifi24Enabled)
        assertFalse(dashboard.wifi5Enabled)
        assertEquals("", dashboard.wifi24Ssid)
        assertEquals("", dashboard.wifi5Ssid)
        val devices = repository.devices.value.associateBy { it.hostname }
        assertEquals(4, dashboard.connectedCount)
        assertEquals(setOf("s200-test-lan", "s200-test-wifi", "s200-test-24", "s200-test-5"), devices.keys)
        assertEquals(ConnectionInterface.LAN, devices.getValue("s200-test-lan").iface)
        assertEquals(ConnectionInterface.UNKNOWN, devices.getValue("s200-test-wifi").iface)
        assertEquals(ConnectionInterface.WIFI_24G, devices.getValue("s200-test-24").iface)
        assertEquals(-58, devices.getValue("s200-test-24").rssiDbm)
        assertEquals(ConnectionInterface.WIFI_5G, devices.getValue("s200-test-5").iface)
        assertEquals(-53, devices.getValue("s200-test-5").rssiDbm)
        assertEquals(1, transport.commands.count { it == 1002 })
        assertTrue(transport.commands.containsAll(listOf(1000, 1001, 1005, 1021, 256)))
        assertTrue(transport.commands.none { it in setOf(18, 205, 207, 218, 222, 224, 225, 402) })
    }

    @Test
    fun emptySignalFieldsKeepTheReadWifiNamesAndUseWanStatus() = runTest {
        val transport = FixtureRouterTransport().apply {
            responses[1002] = JsonObject(parse(fixture("signal-1002-nsa")) - "wan_ip").toString()
            responses[1005] = """{"cmd":1005,"success":true,"wan_ip":"192.0.2.2"}"""
        }
        val repository = CellDeckRepository(transport, ProfileStorage(profile()), backgroundScope, nowMs = { 1_000L })
        repository.initialize()
        val wifi = repository.refreshWifi().getOrThrow()
        repository.refreshHome()
        repository.refreshHome()

        assertEquals("192.0.2.2", repository.dashboard.value.wanIp)
        assertEquals(wifi.band(false).ssid, repository.dashboard.value.wifi24Ssid)
        assertEquals(wifi.band(true).ssid, repository.dashboard.value.wifi5Ssid)

        transport.responses[1002] = JsonObject(parse(fixture("signal-1002-nsa")) + ("wan_ip" to JsonPrimitive("invalid"))).toString()
        repository.refreshHome()
        assertEquals("192.0.2.2", repository.dashboard.value.wanIp)

        transport.responses[1002] = JsonObject(parse(fixture("signal-1002-nsa")) + ("wan_ip" to JsonPrimitive(""))).toString()
        repository.refreshHome()
        assertEquals("", repository.dashboard.value.wanIp)
    }

    @Test
    fun s200GatewayProbeDistinguishesReplacedRouterAndTransportFailure() = runTest {
        val transport = FixtureRouterTransport()
        val original = profile()
        val repository = CellDeckRepository(transport, ProfileStorage(original), backgroundScope, nowMs = { 1_000L })
        repository.initialize()
        transport.identityUnavailable = true
        repository.checkGatewayMismatch(original.host)
        assertNull(repository.mismatch.value)
        transport.identityUnavailable = false
        transport.responses[80] = """{"success":true,"cmd":80,"board_type":"ZLT X17U"}"""
        repository.checkGatewayMismatch(original.host)
        assertEquals(RouterModel.X17U, repository.mismatch.value?.detectedProbe?.model)
        assertEquals(ConnectionStatus.MISMATCH_BLOCKED, repository.connectionStatus.value)
        assertFalse(transport.sentAuthentication)
    }

    @Test
    fun emptyWifiTableLeavesTheDhcpClientVisibleWithAnUnknownBand() = runTest {
        val transport = FixtureRouterTransport()
        transport.responses[1000] = JsonObject(
            parse(fixture("clients-1000")) + ("wlan5g_wifi_info" to JsonPrimitive("")),
        ).toString()
        val repository = CellDeckRepository(transport, ProfileStorage(profile()), backgroundScope, nowMs = { 1_000L })
        repository.initialize()

        repository.refreshHome()

        val device = repository.devices.value.single { it.hostname == "s200-test-5" }
        assertEquals(ConnectionInterface.UNKNOWN, device.iface)
        assertNull(device.rssiDbm)
        assertEquals(4, repository.devices.value.size)
    }

    @Test
    fun homeClearsServingNrMeasurementsOnLteAndLeavesNeighbourUpdatesToSignal() = runTest {
        val transport = FixtureRouterTransport()
        var now = 1_000L
        val repository = CellDeckRepository(transport, ProfileStorage(profile()), backgroundScope, nowMs = { now })
        repository.initialize()
        repository.refreshHome()
        repository.refreshSignal()
        assertTrue(1004 in transport.commands)
        assertFalse(342 in transport.commands)
        assertEquals(
            listOf(
                NeighbourCell("4G LTE", "123", -94, "1300"),
                NeighbourCell("4G LTE", "124", -103, "2850"),
                NeighbourCell("5G NR", "321", -97, "155000"),
            ),
            repository.signal.value.neighbours,
        )

        transport.responses[1002] = fixture("signal-1002-lte")
        now += 2_000L
        repository.refreshHome()

        assertEquals("4G", repository.dashboard.value.networkType)
        assertNull(repository.dashboard.value.nrRsrpDbm)
        assertFalse(repository.signal.value.nr.hasData)
        assertEquals(listOf("4G LTE", "4G LTE", "5G NR"), repository.signal.value.neighbours.map { it.rat })
        transport.responses[1004] = """{"cmd":1004,"success":true,"lte_info":"1300,123,-94,-12,5","nr_info":""}"""
        repository.refreshSignal()
        assertEquals(listOf("4G LTE"), repository.signal.value.neighbours.map { it.rat })
        assertEquals(2.0, repository.dashboard.value.downMbps, 0.001)
        assertEquals(0.5, repository.dashboard.value.upMbps, 0.001)
        transport.responses[1002] = fixture("signal-1002-lte-advanced")
        repository.refreshHome()
        assertEquals("4G+", repository.dashboard.value.networkType)
    }

    @Test
    fun counterResetsMissingReadingsAndOutOfOrderSamplesDoNotSpikeSpeed() {
        val estimator = SpeedEstimator()
        fun sample(time: Long, rx: Long?, tx: Long?) = estimator.update(RouterModel.S200, time, rx, tx, 99.0, 99.0)

        assertEquals(SpeedSample(0.0, 0.0), sample(1_000, 1_000_000, 250_000))
        assertEquals(SpeedSample(2.0, 0.5), sample(3_000, 1_500_000, 375_000))
        assertEquals(SpeedSample(0.0, 0.0), sample(5_000, 0, 0))
        assertEquals(SpeedSample(0.0, 0.0), sample(4_000, 1_500_000, 375_000))
        assertEquals(SpeedSample(2.0, 0.5), sample(7_000, 500_000, 125_000))
        assertEquals(SpeedSample(0.0, 0.0), sample(9_000, null, 250_000))
        assertEquals(SpeedSample(0.0, 0.0), sample(11_000, 2_000_000, 375_000))
        assertEquals(SpeedSample(2.0, 0.5), sample(13_000, 2_500_000, 500_000))
    }

    @Test
    fun legacyAliasesStillHavePriorityAndMissingCountersAreNull() {
        val counters = ZltProtocol.parseCmd18(parse("""{"rxBytes":"0","wan_rx_bytes":"50","wan_tx_bytes":"-1"}"""))
        assertEquals(0L, counters.rxBytes)
        assertNull(counters.txBytes)
        assertNull(ZltProtocol.parseCmd18(parse("{}")).rxBytes)
        val hardware = ZltProtocol.parseCmd207(parse(
            """{"real_fwversion":"legacy","version":"2.1.13","negotiatton_speed":"100","eth_negotiation_rate":"1000"}""",
        )).hardwareInfo
        assertEquals("legacy", hardware.firmwareVersion)
        assertEquals("100", hardware.linkSpeedMbps)
        assertEquals("fixture-eid", ZltProtocol.parseCmd207(parse("""{"EID":"fixture-eid"}""")).hardwareInfo.eid)
        assertEquals("legacy-eid", ZltProtocol.parseCmd207(parse("""{"eid":"legacy-eid","EID":"fixture-eid"}""")).hardwareInfo.eid)
    }

    @Test
    fun lockProbeSeparatesUnsupportedFromTemporaryRejection() = runTest {
        val transport = FixtureRouterTransport()
        transport.responses[160] = """{"cmd":160,"success":false,"message":"BUSY"}"""
        val repository = CellDeckRepository(transport, ProfileStorage(profile()), backgroundScope, nowMs = { 1_000L })
        repository.initialize()

        repository.refreshHome()
        assertFalse(repository.capabilities.value.cellLockProbed)

        transport.responses[160] = """{"cmd":160,"success":false,"message":"Parameters of the CMD can't identify"}"""
        repository.refreshHome()
        assertTrue(repository.capabilities.value.cellLockProbed)
        assertFalse(repository.capabilities.value.cellLockSupported)
    }

    @Test
    fun networkModeAndRebootUseNativeS200PayloadsOnFakeTransport() = runTest {
        val transport = FixtureRouterTransport()
        val repository = CellDeckRepository(transport, ProfileStorage(profile()), backgroundScope, nowMs = { 1_000L })
        repository.initialize()

        assertTrue(repository.setNetworkMode("40").isSuccess)
        assertEquals("40", repository.dashboard.value.networkModeCode)
        assertEquals("4G TDD Only", repository.dashboard.value.networkModeLabel)
        assertTrue(repository.setNetworkMode("E").isSuccess)
        assertEquals("E", repository.dashboard.value.networkModeCode)
        assertTrue(repository.rebootRouter().isSuccess)

        assertEquals(listOf(256 to "40", 256 to "E", 6 to "2"), transport.writeArguments)
        assertFalse(218 in transport.commands)
    }

    @Test
    fun separateWifiBandsReadAndSaveBothBroadcastValues() = runTest {
        val transport = FixtureRouterTransport()
        val repository = CellDeckRepository(transport, ProfileStorage(profile()), backgroundScope, nowMs = { 1_000L })
        repository.initialize()
        val wifi = repository.refreshWifi().getOrThrow()
        val band24 = assertNotNull(wifi.band24)
        val band5 = assertNotNull(wifi.band5)
        assertTrue(band24.broadcastSsid)
        assertFalse(band5.broadcastSsid)

        repository.saveWifiConfig(band24.copy(broadcastSsid = false)).getOrThrow()
        repository.saveWifiConfig(band5.copy(broadcastSsid = true)).getOrThrow()
        assertEquals(false, repository.wifi.value.band24?.broadcastSsid)
        assertEquals(true, repository.wifi.value.band5?.broadcastSsid)
        repository.saveWifiConfig(band24).getOrThrow()
        repository.saveWifiConfig(band5).getOrThrow()
        assertEquals(true, repository.wifi.value.band24?.broadcastSsid)
        assertEquals(false, repository.wifi.value.band5?.broadcastSsid)

        val writes = transport.wifiWrites
        assertEquals(listOf(2, 211, 2, 211), writes.map { it.intOrNull("cmd") })
        assertTrue(writes.all { it["subcmd"] == JsonPrimitive(0) })
        assertEquals(listOf("0", "1", "1", "0").map(::JsonPrimitive), writes.map { it["broadcast"] })
        assertEquals(listOf(JsonPrimitive("0"), null, JsonPrimitive("0"), null), writes.map { it["wifiSames"] })
        assertTrue(writes.none { "wifiwmm" in it })
    }

    @Test
    fun sharedBroadcastUsesTheConfiguredPrimaryBandFromEitherTab() = runTest {
        for (primary24 in listOf(true, false)) {
            val transport = FixtureRouterTransport().apply {
                sharedSsid = true
                primaryWifi24 = primary24
            }
            val repository = CellDeckRepository(transport, ProfileStorage(profile()), backgroundScope, nowMs = { 1_000L })
            repository.initialize()
            val state = repository.refreshWifi().getOrThrow()
            val secondary = assertNotNull(if (primary24) state.band5 else state.band24)
            val original = secondary.broadcastSsid
            assertEquals(original, state.band24?.broadcastSsid)
            assertEquals(original, state.band5?.broadcastSsid)

            repository.saveWifiConfig(secondary.copy(broadcastSsid = !original)).getOrThrow()
            assertEquals(!original, repository.wifi.value.band24?.broadcastSsid)
            assertEquals(!original, repository.wifi.value.band5?.broadcastSsid)
            val primary = assertNotNull(if (primary24) repository.wifi.value.band24 else repository.wifi.value.band5)
            repository.saveWifiConfig(primary.copy(broadcastSsid = original)).getOrThrow()
            assertEquals(original, repository.wifi.value.band24?.broadcastSsid)
            assertEquals(original, repository.wifi.value.band5?.broadcastSsid)

            val primaryCmd = if (primary24) 2 else 211
            val writes = transport.wifiWrites
            assertEquals(listOf(primaryCmd, primaryCmd), writes.map { it.intOrNull("cmd") })
            assertTrue(writes.all { it["wifiSames"] == JsonPrimitive("1") && "wifiwmm" !in it })
            assertEquals(primary.ssid, Base64Codec.decodeOrOriginal(writes.first().str("ssid")))
        }
    }

    @Test
    fun sharedNameAndPasswordCanBeChangedFromEitherTab() = runTest {
        for (primary24 in listOf(true, false)) {
            val transport = FixtureRouterTransport().apply {
                sharedSsid = true
                primaryWifi24 = primary24
            }
            val repository = CellDeckRepository(transport, ProfileStorage(profile()), backgroundScope, nowMs = { 1_000L })
            repository.initialize()
            var state = repository.refreshWifi().getOrThrow()
            for (is5GHz in listOf(false, true)) {
                val tab = state.band(is5GHz)
                val password = " fixture-password-$is5GHz "
                repository.saveWifiConfig(tab.copy(password = password)).getOrThrow()
                state = repository.wifi.value
                assertEquals(password, state.band(false).password)
                assertEquals(password, state.band(true).password)
                assertEquals(tab.ssid, state.band(is5GHz).ssid)
                assertEquals(tab.broadcastSsid, state.band(is5GHz).broadcastSsid)
                val name = "fixture-renamed-$is5GHz"
                repository.saveWifiConfig(state.band(is5GHz).copy(ssid = name)).getOrThrow()
                state = repository.refreshWifi().getOrThrow()
                assertEquals(name, state.band(false).ssid)
                assertEquals(name, state.band(true).ssid)
                assertEquals(password, state.band(is5GHz).password)
            }
            val owner = if (primary24) 2 else 211
            assertEquals(List(4) { owner }, transport.wifiWrites.map { it.intOrNull("cmd") })
        }
    }

    @Test
    fun sharedEditFromSecondaryTabPreservesEachRadioWhenTheirStatesDiffer() = runTest {
        for (ownerIs5GHz in listOf(false, true)) {
            val ownerCommand = if (ownerIs5GHz) 211 else 2
            val secondaryCommand = if (ownerIs5GHz) 2 else 211
            for (ownerEnabled in listOf(true, false)) {
                val transport = FixtureRouterTransport().apply {
                    sharedSsid = true
                    primaryWifi24 = !ownerIs5GHz
                    setWifiRadioEnabled(ownerCommand, ownerEnabled)
                    setWifiRadioEnabled(secondaryCommand, !ownerEnabled)
                }
                val repository = CellDeckRepository(transport, ProfileStorage(profile()), backgroundScope, nowMs = { 1_000L })
                repository.initialize()
                val before = repository.refreshWifi().getOrThrow()
                val owner = before.band(ownerIs5GHz)
                val secondary = before.band(!ownerIs5GHz)
                assertEquals(ownerEnabled, owner.enabled)
                assertEquals(!ownerEnabled, secondary.enabled)
                val newName = "fixture-shared-rename"

                repository.saveWifiConfig(secondary.copy(ssid = newName)).getOrThrow()

                val payload = transport.wifiWrites.single()
                assertEquals(ownerCommand, payload.intOrNull("cmd"))
                assertEquals(JsonPrimitive(0), payload["subcmd"])
                assertEquals(if (ownerEnabled) "1" else "0", payload.str("wifiOpen"))
                assertEquals("1", payload.str("wifiSames"))
                assertEquals(Base64Codec.encode(newName), payload.str("ssid"))
                val after = repository.wifi.value
                assertEquals(owner.copy(ssid = newName), after.band(ownerIs5GHz))
                assertEquals(secondary.copy(ssid = newName), after.band(!ownerIs5GHz))
            }
        }
    }

    @Test
    fun combinedEditSavesSharedFieldsAndOnlyTogglesTheSelectedRadio() = runTest {
        for (primary24 in listOf(true, false)) {
            for (is5GHz in listOf(false, true)) {
                val transport = FixtureRouterTransport().apply {
                    sharedSsid = true
                    primaryWifi24 = primary24
                }
                val repository = CellDeckRepository(transport, ProfileStorage(profile()), backgroundScope, nowMs = { 1_000L })
                repository.initialize()
                val tab = repository.refreshWifi().getOrThrow().band(is5GHz)
                val edited = tab.copy(
                    enabled = false, ssid = "fixture-combined", password = "synthetic-new-value",
                    broadcastSsid = !tab.broadcastSsid, authType = "4",
                )

                repository.saveWifiConfig(edited).getOrThrow()

                val active = repository.wifi.value
                assertEquals(edited.ssid, active.band(false).ssid)
                assertEquals(edited.password, active.band(true).password)
                assertEquals(edited.broadcastSsid, active.band(!is5GHz).broadcastSsid)
                assertEquals("4", active.band(is5GHz).authType)
                assertFalse(active.band(is5GHz).enabled)
                assertTrue(active.band(!is5GHz).enabled)
                val owner = if (primary24) 2 else 211
                val selected = if (is5GHz) 211 else 2
                if (owner != selected) {
                    assertEquals(listOf(owner, selected), transport.wifiWrites.map { it.intOrNull("cmd") })
                    assertEquals("1", transport.wifiWrites.first().str("wifiOpen"))
                    assertFalse("wifiSames" in transport.wifiWrites.last())
                    val radioPayload = transport.wifiWrites.last()
                    assertEquals("fixture-radio-$selected", Base64Codec.decodeOrOriginal(radioPayload.str("ssid")))
                    assertTrue(radioPayload.str("key") == "synthetic-radio-$selected")
                    assertEquals("2", radioPayload.str("authenticationType"))
                } else {
                    val payload = transport.wifiWrites.single()
                    assertEquals(owner, payload.intOrNull("cmd"))
                    assertEquals("0", payload.str("wifiOpen"))
                    assertEquals("1", payload.str("wifiSames"))
                    assertTrue(payload.str("key") == edited.password)
                }
            }
        }
    }

    @Test
    fun separateWifiKeepsTheOtherBandAndMergesAnUneditedValueFromTheRouter() = runTest {
        val transport = FixtureRouterTransport()
        val repository = CellDeckRepository(transport, ProfileStorage(profile()), backgroundScope, nowMs = { 1_000L })
        repository.initialize()
        val old = repository.refreshWifi().getOrThrow()
        val draft = old.band(true).copy(password = "synthetic-new-value", broadcastSsid = true, enabled = false)
        transport.renameWifiOutsideApp(211, "fixture-external-name")

        repository.saveWifiConfig(draft).getOrThrow()

        assertEquals(old.band24, repository.wifi.value.band24)
        assertEquals(draft.copy(ssid = "fixture-external-name"), repository.wifi.value.band5)
        assertEquals(211, transport.wifiWrites.single().intOrNull("cmd"))
    }

    @Test
    fun radioOnlyChangeKeepsItsOwnStoredCredentialsWhileNamesAreShared() = runTest {
        val transport = FixtureRouterTransport().apply { sharedSsid = true }
        val repository = CellDeckRepository(transport, ProfileStorage(profile()), backgroundScope, nowMs = { 1_000L })
        repository.initialize()
        val state = repository.refreshWifi().getOrThrow()

        repository.saveWifiConfig(state.band(true).copy(enabled = false)).getOrThrow()

        val payload = transport.wifiWrites.single()
        assertEquals(211, payload.intOrNull("cmd"))
        assertFalse("wifiSames" in payload)
        assertEquals("fixture-radio-211", Base64Codec.decodeOrOriginal(payload.str("ssid")))
        assertTrue(payload.str("key") == "synthetic-radio-211")
        assertEquals("0", payload.str("broadcast"))
        assertEquals(state.band24, repository.wifi.value.band24)
        assertEquals(state.band(true).copy(enabled = false), repository.wifi.value.band5)
    }

    @Test
    fun capturedWifiShapePreservesPlainNameEvenWhenItLooksLikeBase64() = runTest {
        val transport = FixtureRouterTransport().apply { useWifiCapture() }
        val repository = CellDeckRepository(transport, ProfileStorage(profile()), backgroundScope, nowMs = { 1_000L })
        repository.initialize()
        val state = repository.refreshWifi().getOrThrow()
        assertEquals("VGVzdA==", state.band(true).ssid)
        assertTrue(state.band(true).broadcastSsid)
        assertTrue(state.band(true).password == "synthetic-shared-wifi")

        repository.saveWifiConfig(state.band(true).copy(enabled = false)).getOrThrow()

        val radio = transport.wifiWrites.single()
        assertEquals("VkdWemRBPT0=", radio.str("ssid"))
        assertTrue(radio.str("key") == "synthetic-radio-5")
        assertEquals("0", radio.str("broadcast"))
        assertEquals(state.band(false), repository.wifi.value.band24)
    }

    @Test
    fun missingOrUnsupportedAuthenticationBlocksWritesWithoutGuessing() = runTest {
        val transport = FixtureRouterTransport()
        val repository = CellDeckRepository(transport, ProfileStorage(profile()), backgroundScope, nowMs = { 1_000L })
        repository.initialize()
        val state = repository.refreshWifi().getOrThrow()
        for (auth in listOf("", "UNKNOWN")) {
            transport.setWifiAuth(211, auth)
            val failure = repository.saveWifiConfig(state.band(true).copy(broadcastSsid = true)).exceptionOrNull()
            assertTrue(failure?.message.orEmpty().contains("authentication"))
        }
        transport.sharedSsid = true
        val shared = repository.refreshWifi().getOrThrow()
        val error = repository.saveWifiConfig(shared.band(true).copy(enabled = false)).exceptionOrNull()
        assertTrue(error?.message.orEmpty().contains("authentication"))
        assertTrue(transport.wifiWrites.isEmpty())
    }

    @Test
    fun explicitOpenWifiAllowsBroadcastChangeButRejectsPasswordEdit() = runTest {
        val transport = FixtureRouterTransport().apply { setWifiAuth(2, "0") }
        val repository = CellDeckRepository(transport, ProfileStorage(profile()), backgroundScope, nowMs = { 1_000L })
        repository.initialize()
        val open = repository.refreshWifi().getOrThrow().band(false)
        assertEquals("0", open.authType)
        assertTrue(open.password.isEmpty())
        assertTrue(repository.saveWifiConfig(open.copy(password = "synthetic-new-value")).isFailure)
        assertTrue(transport.wifiWrites.isEmpty())

        repository.saveWifiConfig(open.copy(broadcastSsid = false)).getOrThrow()

        assertEquals("0", transport.wifiWrites.single().str("authenticationType"))
        assertFalse(repository.wifi.value.band(false).broadcastSsid)
    }

    @Test
    fun externalSharingChangeRefreshesTheDraftWithoutWriting() = runTest {
        val transport = FixtureRouterTransport()
        val repository = CellDeckRepository(transport, ProfileStorage(profile()), backgroundScope, nowMs = { 1_000L })
        repository.initialize()
        val original = repository.refreshWifi().getOrThrow().band(true)
        transport.sharedSsid = true

        assertTrue(repository.saveWifiConfig(original.copy(ssid = "fixture-new-name")).isFailure)
        assertTrue(transport.wifiWrites.isEmpty())
        assertEquals("1", repository.wifi.value.band(true).wifiSames)
    }

    @Test
    fun combinedSecondaryEditReportsPartialSuccessAndPreservesConfirmedSharedChanges() = runTest {
        val transport = FixtureRouterTransport().apply {
            sharedSsid = true
            rejectWifiWriteCommand = 211
        }
        val repository = CellDeckRepository(transport, ProfileStorage(profile()), backgroundScope, nowMs = { 1_000L })
        repository.initialize()
        val draft = repository.refreshWifi().getOrThrow().band(true).copy(ssid = "fixture-saved", enabled = false)

        val error = repository.saveWifiConfig(draft).exceptionOrNull()

        assertEquals("Shared Wi-Fi settings were saved. BUSY", error?.message)
        assertEquals(listOf(2, 211), transport.wifiWrites.map { it.intOrNull("cmd") })
        assertEquals("fixture-saved", repository.wifi.value.band(true).ssid)
        assertTrue(repository.wifi.value.band(true).enabled)
    }

    @Test
    fun verificationReportsExpiredSessionOrMissingFieldWithoutRetryingTheWrite() = runTest {
        for (auth in listOf(true, false)) {
            val transport = FixtureRouterTransport().apply {
                wifiAuthLostAfterWrite = auth
                wifiFieldMissingAfterWrite = !auth
            }
            val repository = CellDeckRepository(transport, ProfileStorage(profile()), backgroundScope, nowMs = { 1_000L })
            repository.initialize()
            val draft = repository.refreshWifi().getOrThrow().band(false).copy(ssid = "fixture-unverified")

            val failure = repository.saveWifiConfig(draft).exceptionOrNull()

            if (auth) assertIs<RouterAuthException>(failure)
            else assertEquals("The router did not report wifi_switch_5", failure?.message)
            assertEquals(1, transport.wifiWrites.size)
        }
    }

    @Test
    fun profileSwitchDuringWifiWriteStopsReadbackAndTheSecondRadioWrite() = runTest {
        val transport = FixtureRouterTransport().apply { sharedSsid = true }
        val original = profile()
        val other = original.copy(id = "fixture-other", host = "192.0.2.253")
        val storage = object : ProfilePersistence {
            override suspend fun loadProfiles() = listOf(original, other) to original.id
            override suspend fun saveProfiles(profiles: List<RouterProfile>, activeId: String?) = Unit
        }
        val repository = CellDeckRepository(transport, storage, backgroundScope, nowMs = { 1_000L })
        repository.initialize()
        val draft = repository.refreshWifi().getOrThrow().band(true).copy(ssid = "fixture-new", enabled = false)
        transport.afterWifiWrite = { repository.selectProfile(other.id) }

        val result = repository.saveWifiConfig(draft)

        assertEquals("The active router changed", result.exceptionOrNull()?.message)
        assertEquals(other, repository.activeProfile.value)
        assertEquals(WifiState(), repository.wifi.value)
        assertEquals(listOf(2), transport.wifiWrites.map { it.intOrNull("cmd") })
        assertEquals(1, transport.commands.count { it == 417 })
    }

    @Test
    fun wifiSaveReportsAnUnchangedReadbackEvenIfTheRouterAcceptsTheWrite() = runTest {
        val transport = FixtureRouterTransport().apply { acceptWifiWithoutApplying = true }
        val repository = CellDeckRepository(transport, ProfileStorage(profile()), backgroundScope, nowMs = { 1_000L })
        repository.initialize()
        val band = assertNotNull(repository.refreshWifi().getOrThrow().band24)

        assertTrue(repository.saveWifiConfig(band.copy(password = "synthetic-new-value")).isFailure)
        assertEquals(band, repository.wifi.value.band24)
        assertEquals("Couldn't save Wi-Fi: The router did not apply the Wi-Fi changes", repository.actionBanner.value)
        assertEquals(1, transport.wifiWrites.size)
    }

    @Test
    fun delayedReadbackCanConfirmAWriteEvenIfItsAcknowledgementIsLost() = runTest {
        val transport = FixtureRouterTransport().apply {
            wifiReadDelay = 2
            wifiRestartReads = 2
            loseWifiAcknowledgement = true
        }
        val repository = CellDeckRepository(transport, ProfileStorage(profile()), backgroundScope, nowMs = { 1_000L })
        repository.initialize()
        val draft = repository.refreshWifi().getOrThrow().band(true).copy(ssid = "fixture-delayed")

        repository.saveWifiConfig(draft).getOrThrow()

        assertEquals(draft, repository.wifi.value.band5)
        assertEquals(1, transport.wifiWrites.size)
    }

    @Test
    fun unreachableReadbackReportsUnverifiedAndPreservesConfirmedState() = runTest {
        val transport = FixtureRouterTransport().apply { wifiReadsUnavailableAfterWrite = true }
        val repository = CellDeckRepository(transport, ProfileStorage(profile()), backgroundScope, nowMs = { 1_000L })
        repository.initialize()
        val state = repository.refreshWifi().getOrThrow()

        val result = repository.saveWifiConfig(state.band(true).copy(ssid = "fixture-unverified"))

        assertTrue(result.isFailure)
        assertEquals(state, repository.wifi.value)
        assertTrue(repository.actionBanner.value.orEmpty().contains("Could not verify"))
        assertEquals(1, transport.wifiWrites.size)
    }

    @Test
    fun unchangedWifiDraftSucceedsWithoutWriting() = runTest {
        val transport = FixtureRouterTransport()
        val repository = CellDeckRepository(transport, ProfileStorage(profile()), backgroundScope, nowMs = { 1_000L })
        repository.initialize()
        val state = repository.refreshWifi().getOrThrow()

        repository.saveWifiConfig(state.band(true)).getOrThrow()

        assertTrue(transport.wifiWrites.isEmpty())
        assertEquals(state, repository.wifi.value)
    }

    @Test
    fun legacyWifiSaveStillUsesTheSelectedBandAndBothOptionalFields() = runTest {
        val transport = FixtureRouterTransport().apply {
            responses[80] = """{"cmd":80,"success":true,"board_type":"ZLT X17U"}"""
            for (cmd in listOf(205, 402, 207, 18, 218, 222, 224, 225)) responses[cmd] = """{"cmd":$cmd,"success":true}"""
        }
        val repository = CellDeckRepository(transport, ProfileStorage(profile(RouterModel.X17U)), backgroundScope, nowMs = { 1_000L })
        repository.initialize()
        val band = repository.refreshWifi().getOrThrow().band(true)

        repository.saveWifiConfig(band.copy(broadcastSsid = true)).getOrThrow()

        val payload = transport.wifiWrites.single()
        assertEquals(211, payload.intOrNull("cmd"))
        assertEquals(JsonPrimitive("1"), payload["broadcast"])
        assertEquals(JsonPrimitive("0"), payload["wifiSames"])
        assertEquals(JsonPrimitive("1"), payload["wifiwmm"])
        assertTrue(transport.commands.none { it == 1003 || it == 417 })
    }

    @Test
    fun legacyAcceptedWifiWriteStillSucceedsWhenRefreshDisconnects() = runTest {
        val transport = FixtureRouterTransport().apply {
            responses[80] = """{"cmd":80,"success":true,"board_type":"ZLT X17U"}"""
            responses[205] = """{"cmd":205,"success":true}"""
            wifiReadsUnavailableAfterWrite = true
        }
        val repository = CellDeckRepository(transport, ProfileStorage(profile(RouterModel.X17U)), backgroundScope, nowMs = { 1_000L })
        repository.initialize()
        val original = repository.refreshWifi().getOrThrow()

        assertTrue(repository.saveWifiConfig(original.band(true).copy(broadcastSsid = true)).isSuccess)
        assertEquals(original, repository.wifi.value)
        assertEquals("Couldn't load Wi-Fi settings: Fixture offline", repository.actionBanner.value)
        assertTrue(transport.commands.none { it == 1003 || it == 417 })
    }

    @Test
    fun legacyDashboardStillUses402AndHonoursExplicitClears() = runTest {
        val transport = FixtureRouterTransport().apply {
            responses[80] = """{"cmd":80,"success":true,"board_type":"ZLT X17U"}"""
            responses[205] = """{"cmd":205,"success":true,"wan_ip":"192.0.2.8","wlanSsid_2g":"ignored"}"""
            responses[402] = """{"cmd":402,"success":true,"wan_ip":"192.0.2.7","ssid24":"fixture-legacy"}"""
        }
        val repository = CellDeckRepository(transport, ProfileStorage(profile(RouterModel.X17U)), backgroundScope, nowMs = { 1_000L })
        repository.initialize()
        repository.refreshHome()
        assertEquals("192.0.2.7", repository.dashboard.value.wanIp)
        assertEquals("fixture-legacy", repository.dashboard.value.wifi24Ssid)

        transport.responses[402] = """{"cmd":402,"success":true,"wan_ip":"","ssid24":""}"""
        repository.refreshHome()
        assertEquals("", repository.dashboard.value.wanIp)
        assertEquals("", repository.dashboard.value.wifi24Ssid)
    }

    private fun profile(model: RouterModel = RouterModel.S200) = RouterProfile(
        id = "s200-fixture", name = "S200 fixture", host = "192.0.2.254",
        username = "fixture-user", password = "", model = model,
    )
}

private fun WifiState.band(is5GHz: Boolean) = checkNotNull(if (is5GHz) band5 else band24)

private fun fixture(name: String): String =
    checkNotNull(S200CompatibilityTest::class.java.getResource("/s200/$name.json")).readText()

private fun parse(text: String): JsonObject = Json.parseToJsonElement(text).jsonObject

private class FixtureRouterTransport : RouterHttpTransport {
    val commands = mutableListOf<Int>()
    var sentAuthentication = false
        private set
    val writeArguments = mutableListOf<Pair<Int, String>>()
    val wifiWrites = mutableListOf<JsonObject>()
    var sharedSsid = false
    var primaryWifi24 = true
    var acceptWifiWithoutApplying = false
    var wifiReadDelay = 0
    var wifiRestartReads = 0
    var loseWifiAcknowledgement = false
    var wifiReadsUnavailableAfterWrite = false
    var identityUnavailable = false
    var wifiAuthLostAfterWrite = false
    var wifiFieldMissingAfterWrite = false
    var rejectWifiWriteCommand: Int? = null
    var afterWifiWrite: (suspend () -> Unit)? = null
    private var capturedWifiReads = false
    private data class Radio(val ssid: String, val key: String, val broadcast: String, val auth: String, val enabled: String)
    private val radios = listOf(2, 211).associateWith {
        Radio("fixture-radio-$it", "synthetic-radio-$it", if (it == 2) "1" else "0", "2", "1")
    }.toMutableMap()
    private var pendingRadio: Pair<Int, Radio>? = null

    fun renameWifiOutsideApp(cmd: Int, name: String) {
        radios[cmd] = radios.getValue(cmd).copy(ssid = name)
    }

    fun setWifiAuth(cmd: Int, auth: String) {
        val current = radios.getValue(cmd)
        radios[cmd] = current.copy(auth = auth, key = if (auth == "0") "" else current.key)
    }

    fun setWifiRadioEnabled(cmd: Int, enabled: Boolean) {
        radios[cmd] = radios.getValue(cmd).copy(enabled = if (enabled) "1" else "0")
    }

    fun useWifiCapture() {
        val status = parse(fixture("wifi-1003"))
        val low = parse(fixture("wifi-2"))
        val high = parse(fixture("wifi-211"))
        sharedSsid = true
        capturedWifiReads = true
        radios[2] = Radio(status.str("wifi_ssid_24"), high.str("wifi_key_2"), "1", "2", "1")
        radios[211] = Radio(status.str("wifi_ssid_5"), low.str("wifi_key_5"), "0", "2", "1")
    }
    val responses = mutableMapOf(
        80 to fixture("identity-80-no-auth"),
        113 to fixture("identity-113-no-auth"),
        1008 to fixture("identity-1008"),
        1000 to fixture("clients-1000"),
        1001 to fixture("system-1001"),
        1002 to fixture("signal-1002-nsa"),
        1004 to fixture("neighbours-1004"),
        1005 to fixture("status-1005"),
        1021 to fixture("usage-1021"),
        256 to fixture("network-mode-256"),
        232 to """{"cmd":232,"success":true,"buffer":"3"}""",
        100 to """{"cmd":100,"success":true}""",
        161 to "",
        160 to """{"cmd":160,"success":false,"message":"LIMITED_ACCESS"}""",
    )

    override suspend fun post(url: String, body: String, timeoutMs: Long): HttpResponse {
        val request = parse(body)
        val cmd = checkNotNull(request.intOrNull("cmd"))
        commands += cmd
        if (identityUnavailable && cmd in setOf(80, 113, 1008)) throw RouterNetworkException("Fixture offline")
        sentAuthentication = sentAuthentication || request.str("sessionId").isNotEmpty() ||
            request.keys.any { it in setOf("username", "passwd", "password", "token") }
        if (request.str("method") == "POST" && cmd == 256) {
            val mode = request.str("networkMode")
            writeArguments += cmd to mode
            responses[cmd] = """{"cmd":256,"success":true,"networkMode":"$mode"}"""
        }
        if (request.str("method") == "POST" && cmd == 6) {
            writeArguments += cmd to request.str("rebootType")
            return HttpResponse(200, """{"cmd":6,"success":true}""")
        }
        if (cmd == 233) return HttpResponse(200, """{"cmd":233,"success":true}""")
        if (cmd == 2 || cmd == 211) return wifiResponse(cmd, request)
        if (cmd == 417) {
            if (wifiAuthLostAfterWrite && wifiWrites.isNotEmpty()) {
                return HttpResponse(200, """{"success":false,"message":"NO_AUTH"}""")
            }
            val restarting = wifiWrites.isNotEmpty() && wifiRestartReads > 0
            if (restarting) wifiRestartReads--
            return if (restarting) wifiJson("wifiStatus" to "0") else HttpResponse(200, fixture("wifi-417"))
        }
        if (cmd == 1003) {
            if (capturedWifiReads && wifiWrites.isEmpty()) return HttpResponse(200, fixture("wifi-1003"))
            if (wifiReadsUnavailableAfterWrite && wifiWrites.isNotEmpty()) throw RouterNetworkException("Fixture offline")
            if (wifiFieldMissingAfterWrite && wifiWrites.isNotEmpty()) {
                return HttpResponse(200, JsonObject(parse(fixture("wifi-1003")) - "wifi_switch_5").toString())
            }
            pendingRadio?.let { (target, radio) ->
                if (wifiReadDelay > 0) {
                    wifiReadDelay--
                } else {
                    radios[target] = radio
                    pendingRadio = null
                }
            }
            val preferred = if (primaryWifi24) "1" else "0"
            val (low, high) = listOf(radios.getValue(2), radios.getValue(211))
            return wifiJson(
                "wifiSames" to sharedFlag(), "wlan5g_preferred" to preferred,
                "wifi_ssid_24" to low.ssid, "wifi_ssid_5" to high.ssid,
                "wifi_broadcast_24" to low.broadcast, "wifi_broadcast_5" to high.broadcast,
                "authenticationType_24" to low.auth, "authenticationType_5" to high.auth,
                "wifi_switch_24" to low.enabled, "wifi_switch_5" to high.enabled,
            )
        }
        return HttpResponse(200, responses[cmd] ?: error("Unexpected S200 command $cmd"))
    }

    private suspend fun wifiResponse(cmd: Int, request: JsonObject): HttpResponse {
        val primary = if (primaryWifi24) 2 else 211
        if (request.str("method") == "POST") {
            wifiWrites += JsonObject(request.filterKeys {
                it in setOf("cmd", "subcmd", "ssid", "key", "broadcast", "wifiSames", "wifiwmm", "wifiOpen", "authenticationType")
            })
            if (rejectWifiWriteCommand == cmd) return HttpResponse(200, """{"success":false,"message":"BUSY"}""")
            if (!acceptWifiWithoutApplying) {
                val update = Radio(
                    Base64Codec.decodeOrOriginal(request.str("ssid")),
                    (request.getValue("key") as JsonPrimitive).content,
                    request.str("broadcast"), request.str("authenticationType"), request.str("wifiOpen"),
                )
                if (wifiReadDelay > 0 || wifiRestartReads > 0) pendingRadio = cmd to update
                else radios[cmd] = update
            }
            if (loseWifiAcknowledgement) throw RouterNetworkException("Fixture radio restarted")
            afterWifiWrite?.invoke()
            return HttpResponse(200, """{"success":true}""")
        }
        if (capturedWifiReads && wifiWrites.isEmpty()) return HttpResponse(200, fixture("wifi-$cmd"))
        if (wifiReadsUnavailableAfterWrite && wifiWrites.isNotEmpty()) throw RouterNetworkException("Fixture offline")
        val radio = radios.getValue(cmd)
        val network = radios.getValue(if (sharedSsid) primary else cmd)
        val other = if (cmd == 2) 211 else 2
        return wifiJson(
            "wifiOpen" to radio.enabled, "broadcast" to network.broadcast,
            "ssid" to Base64Codec.encode(network.ssid), "key" to network.key,
            "authenticationType" to network.auth, "wifiSames" to sharedFlag(), "wifiwmm" to "1",
            (if (cmd == 2) "wifi_key_5" else "wifi_key_2") to radios.getValue(other).key,
        )
    }

    private fun sharedFlag() = if (sharedSsid) "1" else "0"

    private fun wifiJson(vararg fields: Pair<String, String>): HttpResponse =
        HttpResponse(200, JsonObject(fields.associate { (key, value) -> key to JsonPrimitive(value) } +
            ("success" to JsonPrimitive(true))).toString())
}

private class ProfileStorage(var profile: RouterProfile) : ProfilePersistence {
    override suspend fun loadProfiles() = listOf(profile) to profile.id

    override suspend fun saveProfiles(profiles: List<RouterProfile>, activeId: String?) {
        profile = profiles.single { it.id == activeId }
    }
}
