package dev.mattdev0.celldeck

import dev.mattdev0.celldeck.crypto.Base64Codec
import dev.mattdev0.celldeck.crypto.Md5
import dev.mattdev0.celldeck.crypto.Sha256
import dev.mattdev0.celldeck.domain.BandLockCodec
import dev.mattdev0.celldeck.domain.ClientMerger
import dev.mattdev0.celldeck.domain.InputRules
import dev.mattdev0.celldeck.domain.PingTraceParser
import dev.mattdev0.celldeck.domain.SmsCodec
import dev.mattdev0.celldeck.domain.WifiQrFormatter
import dev.mattdev0.celldeck.model.BandLockState
import dev.mattdev0.celldeck.model.CellLockEntry
import dev.mattdev0.celldeck.model.ConnectionInterface
import dev.mattdev0.celldeck.model.RouterModel
import dev.mattdev0.celldeck.model.WifiBandConfig
import dev.mattdev0.celldeck.net.DhcpClientRecord
import dev.mattdev0.celldeck.net.JsonSanitizer
import dev.mattdev0.celldeck.net.WifiClientRecord
import dev.mattdev0.celldeck.net.ZltProtocol
import kotlinx.serialization.json.jsonObject
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

class CryptoAndProtocolTest {

    @Test
    fun sha256AndMd5MatchStandardVectors() {
        assertEquals(
            "ba7816bf8f01cfea414140de5dae2223b00361a396177a9cb410ff61f20015ad",
            Sha256.hex("abc"),
        )
        assertEquals(
            "900150983cd24fb0d6963f7d28e17f72",
            Md5.hex("abc"),
        )
    }

    @Test
    fun base64DecodesLiveX17uSsidsAndRoundTrips() {
        assertEquals("MTN-2.4G-8514B5", Base64Codec.decodeToString("TVROLTIuNEctODUxNEI1"))
        assertEquals("ICHIGO-5GHZ", Base64Codec.decodeToString("SUNISUdPLTVHSFo="))
        assertEquals("SUNISUdPLTVHSFo=", Base64Codec.encode("ICHIGO-5GHZ"))
        assertEquals("Hello; World!", Base64Codec.decodeToString(Base64Codec.encode("Hello; World!")))
    }

    @Test
    fun jsonSanitizerHandlesRawControlCharsInsideStrings() {
        val raw = "{\"success\":true,\"hostname\":\"Pixel\u0007-6\nTest\",\"cmd\":402}"
        val obj = JsonSanitizer.parseObjectOrNull(raw)
        assertNotNull(obj)
        assertTrue(obj["hostname"].toString().contains("Pixel-6"))

        // Lossy UTF-8 replacement characters in garbage key inside cmd 402 dhcp_list_info
        val cmd402 = """{"success":true,"cmd":402,"wan_ip":"10.107.105.233","dhcp_list_info":[{"mac":"1a:1c:9e:1d:f1:c1","ip":"192.168.0.175","hostname":"Pixel-6","interface":"wlan","\uFFFD\uFFFDq}":""}]}"""
        val obj402 = JsonSanitizer.parseObjectOrNull(cmd402)
        assertNotNull(obj402)
        val parsed402 = ZltProtocol.parseCmd402(obj402)
        assertEquals("10.107.105.233", parsed402.wanIp)
        assertEquals(1, parsed402.dhcpClients.size)
    }

    @Test
    fun routerModelDetectsX17uBeforeGenericX17() {
        assertEquals(RouterModel.X17U, RouterModel.detect("ZLT X17U", "ZLT X17U"))
        assertEquals(RouterModel.X20, RouterModel.detect("ZLT X20", null))
        assertEquals(RouterModel.X17M, RouterModel.detect("ZLT X17M", null))
        assertEquals(RouterModel.GENERIC_ZLT, RouterModel.detect("ZLT S12", null))
    }

    @Test
    fun bandLockCodecRoundTripsMasksAndDetectsRestricted() {
        // Bands 1, 3, 7 -> bits 0, 2, 6 -> 0b01000101 -> 0x45
        val bands = setOf(1, 3, 7)
        val hex = BandLockCodec.encodeBandMaskHex(bands)
        assertEquals("45", hex)
        assertEquals(bands, BandLockCodec.parseBandMaskHex(hex))

        // Band 78 (5G n78): bit 77 -> nibble 19 (0x2 followed by 19 zeros)
        val n78Hex = BandLockCodec.encodeBandMaskHex(setOf(78))
        assertEquals(setOf(78), BandLockCodec.parseBandMaskHex(n78Hex))

        val restrictedObj = JsonSanitizer.parseObjectOrNull(
            """{"success":false,"cmd":161,"message":"LIMITED_ACCESS"}""",
        )!!
        assertTrue(BandLockCodec.parseCmd161(restrictedObj).restricted)

        val emptyObj = JsonSanitizer.parseObjectOrNull("""{"cmd":161}""")!!
        assertTrue(BandLockCodec.parseCmd161(emptyObj).restricted)
    }

    @Test
    fun smsCodecParsesBase64RecordsWithDollarSpaces() {
        val rawRecord = Base64Codec.encode("12 0 MTN\$Nigeria 2026-12-03 19:45:00 Your balance is NGN 500")
        val obj = JsonSanitizer.parseObjectOrNull(
            """{"success":true,"cmd":12,"sms_total":"1","sms_list":"$rawRecord"}""",
        )!!
        val page = SmsCodec.parseCmd12(obj, isOutbox = false)
        assertEquals(1, page.messages.size)
        val msg = page.messages.first()
        assertEquals(12, msg.index)
        assertFalse(msg.isRead)
        assertEquals("MTN Nigeria", msg.phoneNumber)
        assertEquals("2026-12-03 19:45:00", msg.timestamp)
        assertEquals("Your balance is NGN 500", msg.body)
    }

    @Test
    fun wifiQrFormatterEscapesSpecialCharacters() {
        val cfg = WifiBandConfig(
            is5GHz = true,
            enabled = true,
            ssid = "Home;Net\\5G",
            password = "pass;word",
            broadcastSsid = true,
            authType = "4",
            wifiSames = "0",
            wifiWmm = "1",
        )
        assertEquals("WIFI:T:SAE;S:Home\\;Net\\\\5G;P:pass\\;word;;", WifiQrFormatter.format(cfg))

        val hidden = cfg.copy(ssid = "Say \"hi\"", password = "12345678", broadcastSsid = false, authType = "2")
        assertEquals("WIFI:T:WPA;S:Say \\\"hi\\\";P:12345678;H:true;;", WifiQrFormatter.format(hidden))
    }

    @Test
    fun inputRulesRejectValuesTheRouterWouldBreakOn() {
        assertNull(InputRules.ssidError("Home 5G"))
        assertNotNull(InputRules.ssidError("   "))
        assertNotNull(InputRules.ssidError("x".repeat(33)))

        assertNull(InputRules.wifiPasswordError("2", "12345678"))
        assertNull(InputRules.wifiPasswordError("2", "a".repeat(63)))
        assertNull(InputRules.wifiPasswordError("2", "0123456789abcdef".repeat(4)))
        assertNull(InputRules.wifiPasswordError("0", ""))
        assertNotNull(InputRules.wifiPasswordError("2", "1234567"))
        assertNotNull(InputRules.wifiPasswordError("4", "z".repeat(64)))
        assertNotNull(InputRules.wifiPasswordError("2", "pässwörd123"))

        assertNull(InputRules.bandLockError(BandLockState(band5gEnabled = true, locked5gBands = setOf(78))))
        assertNull(InputRules.bandLockError(BandLockState()))
        assertNotNull(InputRules.bandLockError(BandLockState(band4gEnabled = true)))

        val nrCell = CellLockEntry(band = "n78", freq = "627264", pci = "1007")
        assertNull(InputRules.cellLockError(isNr = true, enabled = true, entries = listOf(nrCell)))
        assertNull(InputRules.cellLockError(isNr = false, enabled = false, entries = emptyList()))
        val badLtePci = CellLockEntry(freq = "1300", pci = "504")
        assertNotNull(InputRules.cellLockError(isNr = false, enabled = true, entries = listOf(badLtePci)))
        val missingBand = CellLockEntry(band = "", freq = "627264", pci = "1")
        assertNotNull(InputRules.cellLockError(isNr = true, enabled = true, entries = listOf(missingBand)))
    }

    @Test
    fun pingTraceParserExtractsSummaryAndCompletion() {
        val out = """
            PING 8.8.8.8 (8.8.8.8): 56 data bytes
            64 bytes from 8.8.8.8: seq=0 ttl=57 time=48.2 ms
            --- 8.8.8.8 ping statistics ---
            4 packets transmitted, 4 packets received, 0% packet loss
            round-trip min/avg/max = 45.100/50.725/55.300 ms
        """.trimIndent()
        assertTrue(PingTraceParser.isPingComplete(out))
        val summary = PingTraceParser.parsePingSummary(out)
        assertNotNull(summary)
        assertEquals(4, summary.transmitted)
        assertEquals(4, summary.received)
        assertEquals(0, summary.lossPercent)
        assertEquals(50.725, summary.avgMs)
    }

    @Test
    fun clientMergerMapsUnknownHostnameAndPreservesZeroMbps() {
        val merged = ClientMerger.merge(
            dhcpClients = listOf(
                DhcpClientRecord("1a:1c:9e:1d:f1:c1", "192.168.0.175", "Pixel-6", "wlan"),
                DhcpClientRecord("de:ca:2d:41:c6:da", "192.168.0.128", "*", "wlan"),
                DhcpClientRecord("aa:bb:cc:dd:ee:ff", "192.168.0.50", "Desktop", "lan"),
            ),
            wifi24Clients = emptyList(),
            wifi5Clients = listOf(
                WifiClientRecord("1A:1C:9E:1D:F1:C1", -52, 7, 12, "ICHIGO-5GHZ"),
                WifiClientRecord("DE:CA:2D:41:C6:DA", -58, 0, 0, "ICHIGO-5GHZ"),
            ),
        )
        assertEquals(3, merged.size)
        val pixel = merged.first { it.hostname == "Pixel-6" }
        assertEquals(ConnectionInterface.WIFI_5G, pixel.iface)
        assertEquals(7, pixel.txRateMbps)

        val unknown = merged.first { it.ip == "192.168.0.128" }
        assertEquals("Unknown Device", unknown.hostname)
        assertEquals(0, unknown.txRateMbps)

        val lan = merged.first { it.hostname == "Desktop" }
        assertEquals(ConnectionInterface.LAN, lan.iface)
    }

    @Test
    fun zltProtocolFormatsBandsAndDurations() {
        assertEquals("B3 + B7", ZltProtocol.formatBands("3+7", "B"))
        assertEquals("n78", ZltProtocol.formatBands("78", "n"))
        assertEquals("3h 23m", ZltProtocol.formatOnlineDuration("0-3-23-34"))
    }

    @Test
    fun wifiSaveKeepsTheRouterSecurityTypeWhenItIsNotReported() {
        val reported = ZltProtocol.parseWifiConfig(
            JsonSanitizer.parseObjectOrNull("""{"ssid":"SG9tZQ==","key":"password1","broadcast":"1"}""")!!,
            is5GHz = false,
        )
        assertEquals("", reported.authType)
        assertNull(InputRules.wifiPasswordError(reported.authType, reported.password))
        assertFalse("authenticationType" in ZltProtocol.buildWifiSaveExtra(reported))
        assertEquals("2", ZltProtocol.buildWifiSaveExtra(reported.copy(authType = "2"))["authenticationType"]?.toString()?.trim('"'))
    }
}
