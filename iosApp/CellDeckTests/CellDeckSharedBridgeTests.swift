import XCTest
@testable import CellDeck
import CellDeckShared

private final class MockIosTransport: RouterHttpTransport {
    var currentMode = "C"

    func post(url: String, body: String, timeoutMs: Int64) async throws -> HttpResponse {
        guard let data = body.data(using: .utf8),
              let json = try? JSONSerialization.jsonObject(with: data) as? [String: Any],
              let cmd = json["cmd"] as? Int else {
            return HttpResponse(statusCode: 400, body: "{}")
        }
        let method = (json["method"] as? String) ?? "GET"
        switch cmd {
        case 80:
            return HttpResponse(
                statusCode: 200,
                body: #"{"success":true,"cmd":80,"board_type":"ZLT X17U","real_device":"ZLT X17U","idu_dev_type":"ZLT W154R PLUS","PLMN":"62130","device_sn":"SN123","web_logo_path":"logo_mtn.png"}"#
            )
        case 113:
            return HttpResponse(
                statusCode: 200,
                body: #"{"success":true,"cmd":113,"network_type_str":"5G(NSA)","signal_lvl":"5","network_operator":"MTN-NG","fake_version":"4.2.3","board_type":"ZLT X17U"}"#
            )
        case 232:
            return HttpResponse(statusCode: 200, body: #"{"success":true,"cmd":232,"buffer":"3","token":"TOK"}"#)
        case 100:
            return HttpResponse(statusCode: 200, body: #"{"success":true,"cmd":100,"sessionId":"SID1","AUTH":"AUTH"}"#)
        case 233:
            return HttpResponse(statusCode: 200, body: #"{"success":true,"cmd":233,"token":"WT1"}"#)
        case 205:
            return HttpResponse(statusCode: 200, body: #"{"success":true,"cmd":205,"RSRP":"-59","RSRP_5G":"-80","currentband":"3+7","currentband_5g":"78","network_type_str":"5G(NSA)","network_operator":"MTN-NG","signal_lvl":"5"}"#)
        case 402:
            return HttpResponse(statusCode: 200, body: #"{"success":true,"cmd":402,"lanIp":"192.168.0.1","wan_ip":"10.1.1.1","dhcp_list_info":[]}"#)
        case 218:
            if method == "POST" {
                if let m = json["networkMode"] as? String { currentMode = m }
                return HttpResponse(statusCode: 200, body: #"{"success":true,"cmd":218,"message":"0"}"#)
            }
            return HttpResponse(statusCode: 200, body: "{\"success\":true,\"cmd\":218,\"networkMode\":\"\(currentMode)\",\"dialMode\":\"1\"}")
        case 160:
            return HttpResponse(statusCode: 200, body: #"{"success":false,"cmd":160,"message":"LIMITED_ACCESS"}"#)
        case 161:
            return HttpResponse(statusCode: 200, body: "")
        default:
            return HttpResponse(statusCode: 200, body: "{\"success\":true,\"cmd\":\(cmd)}")
        }
    }
}

private final class MockIosPersistence: IosProfilePersistence {
    var snapshot = SavedProfilesSnapshot(profiles: [], activeId: nil)
    func loadProfiles() async throws -> SavedProfilesSnapshot { snapshot }
    func saveProfiles(profiles: [RouterProfile], activeId: String?) async throws {
        snapshot = SavedProfilesSnapshot(profiles: profiles, activeId: activeId)
    }
}

final class CellDeckSharedBridgeTests: XCTestCase {
    func testSharedKmpCryptoAndNetworkModes() {
        XCTAssertEqual(Base64Codec.shared.decodeToString(encoded: "SUNISUdPLTVHSFo="), "ICHIGO-5GHZ")
        XCTAssertEqual(RouterModel.companion.detectFrom(boardType: "ZLT X17U", realDevice: nil), .x17u)
        let x17uModes = NetworkModes.shared.optionsFor(model: .x17u).map { $0.code }
        XCTAssertEqual(x17uModes, ["E", "C", "4", "6"])
        let x20Modes = NetworkModes.shared.optionsFor(model: .x20).map { $0.code }
        XCTAssertEqual(x20Modes, ["1E", "C", "10", "4", "6"])
    }

    func testValidationAndDefaultsAreVisibleToSwift() {
        XCTAssertNil(InputRules.shared.ssidError(ssid: "Home 5G"))
        XCTAssertNotNil(InputRules.shared.ssidError(ssid: "   "))
        XCTAssertNil(InputRules.shared.wifiPasswordError(authType: "2", password: "12345678"))
        XCTAssertNotNil(InputRules.shared.wifiPasswordError(authType: "2", password: "short"))
        let badPci = CellLockEntry(band: "", freq: "1300", pci: "504")
        XCTAssertNotNil(InputRules.shared.cellLockError(isNr: false, enabled: true, entries: [badPci]))
        XCTAssertEqual(CellDeckDefaults.shared.dashboard.wanIp, "")
        XCTAssertEqual(ConnectionStatus.authError.label, "Login failed")
    }

    func testInitializeReportsWhetherARouterIsActive() async throws {
        let persistence = MockIosPersistence()
        let fresh = CellDeckIosBridge(transport: MockIosTransport(), persistence: persistence)
        let freshHasRouter = try await fresh.initialize()
        fresh.dispose()
        XCTAssertFalse(freshHasRouter.boolValue)

        let profile = RouterProfile(
            id: "1", name: "MTN X17U", host: "192.168.0.1",
            username: "admin", password: "admin", model: .x17u,
            deviceSn: "SN123", operatorName: "MTN-NG", iduModel: "ZLT W154R PLUS"
        )
        persistence.snapshot = SavedProfilesSnapshot(profiles: [profile], activeId: "1")
        let restored = CellDeckIosBridge(transport: MockIosTransport(), persistence: persistence)
        defer { restored.dispose() }
        let restoredHasRouter = try await restored.initialize()
        XCTAssertTrue(restoredHasRouter.boolValue)
    }

    func testBridgeProbeAndNetworkModeSwitch() async throws {
        let transport = MockIosTransport()
        let persistence = MockIosPersistence()
        let bridge = CellDeckIosBridge(transport: transport, persistence: persistence)
        defer { bridge.dispose() }

        let probeOut = try await bridge.probeHost(host: "192.168.0.1")
        XCTAssertEqual(probeOut.probe?.model, .x17u)
        XCTAssertEqual(probeOut.probe?.operatorName, "MTN-NG")

        let profile = RouterProfile(
            id: "1",
            name: "MTN X17U",
            host: "192.168.0.1",
            username: "admin",
            password: "admin",
            model: .x17u,
            deviceSn: "SN123",
            operatorName: "MTN-NG",
            iduModel: "ZLT W154R PLUS"
        )
        let saveOut = try await bridge.saveAndSelectProfile(profile: profile, verifyLogin: true)
        XCTAssertTrue(saveOut.ok)

        let modeOut = try await bridge.setNetworkMode(modeCode: "4")
        XCTAssertTrue(modeOut.ok)
        XCTAssertEqual(transport.currentMode, "4")
    }

    func testCmd402WithInvalidUtf8BytesParsesCleanly() async throws {
        // Mirrors live ZLT X17U cmd 402 response containing uninitialized bytes 0xC0 0xF5 0x9C
        var bytes = Array(#"{"success":true,"cmd":402,"lanIp":"192.168.0.1","wan_ip":"10.107.105.233","dhcp_list_info":[{"mac":"1a:1c:9e:1d:f1:c1","ip":"192.168.0.175","hostname":"Pixel-6","interface":"wlan",""#.utf8)
        bytes.append(contentsOf: [0xC0, 0xF5, 0x9C])
        bytes.append(contentsOf: Array(#"q}":""}]}"#.utf8))
        let decoded402 = String(decoding: Data(bytes), as: UTF8.self)

        final class BadUtf8Transport: RouterHttpTransport {
            let payload402: String
            init(_ payload402: String) { self.payload402 = payload402 }
            func post(url: String, body: String, timeoutMs: Int64) async throws -> HttpResponse {
                guard let data = body.data(using: .utf8),
                      let json = try? JSONSerialization.jsonObject(with: data) as? [String: Any],
                      let cmd = json["cmd"] as? Int else {
                    return HttpResponse(statusCode: 400, body: "{}")
                }
                switch cmd {
                case 232: return HttpResponse(statusCode: 200, body: #"{"success":true,"cmd":232,"buffer":"3","token":"TOK"}"#)
                case 100: return HttpResponse(statusCode: 200, body: #"{"success":true,"cmd":100,"sessionId":"SID1","AUTH":"AUTH"}"#)
                case 205: return HttpResponse(statusCode: 200, body: #"{"success":true,"cmd":205,"RSRP":"-59","RSRP_5G":"-80","currentband":"3+7","currentband_5g":"78","network_type_str":"5G(NSA)","network_operator":"MTN-NG"}"#)
                case 402: return HttpResponse(statusCode: 200, body: payload402)
                case 160: return HttpResponse(statusCode: 200, body: #"{"success":false,"cmd":160,"message":"LIMITED_ACCESS"}"#)
                case 161: return HttpResponse(statusCode: 200, body: "")
                default: return HttpResponse(statusCode: 200, body: "{\"success\":true,\"cmd\":\(cmd)}")
                }
            }
        }

        let bridge = CellDeckIosBridge(transport: BadUtf8Transport(decoded402), persistence: MockIosPersistence())
        defer { bridge.dispose() }

        let profile = RouterProfile(
            id: "1", name: "MTN X17U", host: "192.168.0.1",
            username: "admin", password: "admin", model: .x17u,
            deviceSn: "SN123", operatorName: "MTN-NG", iduModel: "ZLT W154R PLUS"
        )
        let saveOut = try await bridge.saveAndSelectProfile(profile: profile, verifyLogin: true)
        XCTAssertTrue(saveOut.ok)

        var lastWanIp = ""
        let dashExp = expectation(description: "Dashboard receives WAN IP from sanitized cmd 402")
        let dashSub = bridge.observeDashboard { state in
            if !state.wanIp.isEmpty && lastWanIp.isEmpty {
                lastWanIp = state.wanIp
                dashExp.fulfill()
            }
        }
        defer { dashSub.close() }

        var firstDevice = ""
        let devExp = expectation(description: "Devices receives Pixel-6 from sanitized cmd 402")
        let devSub = bridge.observeDevices { list in
            if let host = list.first?.hostname, firstDevice.isEmpty {
                firstDevice = host
                devExp.fulfill()
            }
        }
        defer { devSub.close() }

        await fulfillment(of: [dashExp, devExp], timeout: 3.0)
        XCTAssertEqual(lastWanIp, "10.107.105.233")
        XCTAssertEqual(firstDevice, "Pixel-6")
    }
}
