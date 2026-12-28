// Standalone macOS test executable. URLProtocol and these stores prevent all real
// Apple traffic and Keychain writes. Compile only with BillingClient.swift.
import Foundation

enum KeychainStore {
    static var values: [String: String] = [:]
    static var failWrites = false
    static func get(_ key: String) -> String? { values[key] }
    @discardableResult static func set(_ value: String, for key: String) -> Bool {
        if failWrites { return false }
        values[key] = value; return true
    }
    @discardableResult static func delete(_ key: String) -> Bool { values[key] = nil; return true }
}
final class SettingsStore {
    static let shared = SettingsStore()
    var serverURLString = "https://billing.test"
}
@MainActor final class EntitlementStore {
    static let shared = EntitlementStore()
    static let proProductID = "jp.sellira.sellerlens.pro.monthly"
    func serverSynchronizationCompleted() {}
    #if DEBUG
    var refreshes = 0
    func refreshEntitlements() async { refreshes += 1 }
    #endif
}
final class BillingProtocol: URLProtocol {
    static var respond: (URLRequest) -> (Int, [String: Any]) = { _ in fatalError("unexpected request") }
    override class func canInit(with request: URLRequest) -> Bool { true }
    override class func canonicalRequest(for request: URLRequest) -> URLRequest { request }
    override func startLoading() {
        let (status, body) = Self.respond(request)
        client?.urlProtocol(self, didReceive: HTTPURLResponse(url: request.url!, statusCode: status, httpVersion: nil, headerFields: nil)!, cacheStoragePolicy: .notAllowed)
        client?.urlProtocol(self, didLoad: try! JSONSerialization.data(withJSONObject: body))
        client?.urlProtocolDidFinishLoading(self)
    }
    override func stopLoading() {}
}
@main struct BillingClientTests {
    @MainActor static func main() async throws {
        let config = URLSessionConfiguration.ephemeral
        config.protocolClasses = [BillingProtocol.self]
        let transport = URLSession(configuration: config)
        let client = BillingClient(session: transport)
        let uuid = "5D1E9D81-986F-42C1-B123-063A874DE102"
        var sessionCalls = 0
        BillingProtocol.respond = { request in
            precondition(request.url!.path == "/api/billing/session")
            sessionCalls += 1
            return (200, ["session": "server-session", "appAccountToken": uuid])
        }
        async let one = client.appAccountToken()
        async let two = client.appAccountToken()
        let pair = try await (one, two)
        precondition(pair.0 == pair.1 && sessionCalls == 1, "session creation must coalesce")
        var verifyCalls = 0
        BillingProtocol.respond = { request in
            precondition(request.url!.path == "/api/billing/verify")
            precondition(request.value(forHTTPHeaderField: "X-Billing-Session") == "server-session")
            verifyCalls += 1
            return (200, ["pro": true, "accessToken": "verified-access", "refreshToken": "refresh", "expiresAt": Date().timeIntervalSince1970 * 1000 + 120000])
        }
        let purchased = try await client.synchronize("storekit-proof")
        precondition(purchased && verifyCalls == 1)
        BillingProtocol.respond = { _ in fatalError("fresh access must not fetch") }
        let headers = try await client.authorization()
        precondition(headers["Authorization"] == "Bearer verified-access")
        precondition(headers["X-Billing-Session"] == "server-session")
        BillingProtocol.respond = { _ in (503, ["error": "billing_unavailable"]) }
        do { _ = try await client.authorization(force: true); fatalError("outage must remain pending") }
        catch is BillingClient.Pending {}
        precondition(!KeychainStore.values.isEmpty, "outage must retain retry credentials")
        var refreshCalls = 0
        BillingProtocol.respond = { request in
            precondition(request.url!.path == "/api/billing/refresh")
            refreshCalls += 1
            return (200, ["pro": false, "accessToken": NSNull(), "refreshToken": "refresh", "expiresAt": 0])
        }
        let revoked = try await client.authorization(force: true)
        precondition(revoked.isEmpty && refreshCalls == 1, "revocation must remove API access")
        BillingProtocol.respond = { _ in (400, ["error": "invalid_purchase", "message": "SECRET-PURCHASE-DATA"]) }
        do { _ = try await client.synchronize("private-proof"); fatalError("invalid proof must fail") }
        catch {
            #if DEBUG
            precondition(error.localizedDescription.contains("HTTP 400"), "verification diagnostics must identify HTTP status")
            precondition(error.localizedDescription.contains("invalid_purchase"))
            #else
            precondition(!error.localizedDescription.contains("HTTP 400"))
            #endif
            precondition(!error.localizedDescription.contains("SECRET-PURCHASE-DATA"))
            precondition(!error.localizedDescription.contains("private-proof"))
        }
        KeychainStore.failWrites = true
        BillingProtocol.respond = { _ in (200, ["pro": true, "accessToken": "new", "refreshToken": "refresh", "expiresAt": 123]) }
        do { _ = try await client.synchronize("proof"); fatalError("Keychain failure must not acknowledge delivery") }
        catch is BillingClient.Pending {}
        KeychainStore.failWrites = false
        #if DEBUG
        try await codeTests(client, uuid: uuid)
        #endif
        print("BillingClient: session coalescing, synchronization, cached access, outage, revocation, persistence failure passed")
    }
}

#if DEBUG
extension BillingClientTests {
    /// 審査用コード(開発ビルド専用)。
    @MainActor static func codeTests(_ client: BillingClient, uuid: String) async throws {
        let key = "billing.credentials.v1.https://billing.test"
        let later = Date().timeIntervalSince1970 * 1000 + 120000
        func reply(_ pro: Bool, _ access: String?) -> (Int, [String: Any]) {
            (200, ["pro": pro, "accessToken": access as Any? ?? NSNull(), "refreshToken": "r-" + (access ?? "none"), "expiresAt": later])
        }
        func stored() -> [String: Any] {
            try! JSONSerialization.jsonObject(with: Data(KeychainStore.values[key]!.utf8)) as! [String: Any]
        }
        func body(_ request: URLRequest) -> [String: String] {
            var data = request.httpBody ?? Data()
            if let stream = request.httpBodyStream {
                stream.open(); defer { stream.close() }
                var buffer = [UInt8](repeating: 0, count: 1024)
                while stream.hasBytesAvailable {
                    let count = stream.read(&buffer, maxLength: buffer.count)
                    if count <= 0 { break }
                    data.append(contentsOf: buffer[0..<count])
                }
            }
            return try! JSONDecoder().decode([String: String].self, from: data)
        }

        // viaCodeの無い以前の保存内容が読める。
        KeychainStore.values = [key: "{\"session\":\"old-session\",\"appAccountToken\":\"\(uuid)\",\"accessToken\":\"old-access\",\"refreshToken\":\"old-refresh\",\"expiresAt\":\(later)}"]
        BillingProtocol.respond = { _ in fatalError("fresh access must not fetch") }
        let old = try await client.authorization()
        precondition(old["Authorization"] == "Bearer old-access" && !client.hasCodeAccess)

        // 失敗の種類。どれもコードの資格は作らない。
        BillingProtocol.respond = { _ in (400, ["error": "invalid_code"]) }
        var result = await client.redeemCode("WRONG")
        precondition(result == .invalidCode && !client.hasCodeAccess)
        BillingProtocol.respond = { _ in (429, ["error": "billing_rate_limited"]) }
        result = await client.redeemCode("WRONG")
        precondition(result == .rateLimited && !client.hasCodeAccess)
        BillingProtocol.respond = { _ in (503, ["error": "billing_unavailable"]) }
        result = await client.redeemCode("WRONG")
        precondition(result == .failed && !client.hasCodeAccess)
        BillingProtocol.respond = { _ in reply(false, nil) }
        result = await client.redeemCode("WRONG")
        precondition(result == .failed && !client.hasCodeAccess)

        // 成功と送信内容。
        BillingProtocol.respond = { request in
            precondition(request.url!.path == "/api/billing/code/redeem" && request.httpMethod == "POST")
            precondition(request.value(forHTTPHeaderField: "X-Billing-Session") == "old-session")
            precondition(body(request) == ["code": "TEST-CODE"])
            return reply(true, "code-access")
        }
        result = await client.redeemCode("TEST-CODE")
        precondition(result == .success && client.hasCodeAccess)
        precondition(!KeychainStore.values.values.contains { $0.contains("TEST-CODE") }, "code must not be stored")

        // 401は新しいセッションで1回だけやり直す。
        var paths: [String] = []
        BillingProtocol.respond = { request in
            paths.append(request.url!.path)
            if request.url!.path == "/api/billing/session" { return (200, ["session": "new-session", "appAccountToken": uuid]) }
            if request.value(forHTTPHeaderField: "X-Billing-Session") == "old-session" { return (401, ["error": "billing_unauthorized"]) }
            return reply(true, "code-access")
        }
        result = await client.redeemCode("TEST-CODE")
        precondition(result == .success && client.hasCodeAccess)
        precondition(paths == ["/api/billing/code/redeem", "/api/billing/session", "/api/billing/code/redeem"])
        var redeemCalls = 0
        BillingProtocol.respond = { request in
            if request.url!.path == "/api/billing/session" { return (200, ["session": "new-session", "appAccountToken": uuid]) }
            redeemCalls += 1
            return (401, ["error": "billing_unauthorized"])
        }
        result = await client.redeemCode("TEST-CODE")
        precondition(result == .failed && redeemCalls == 2 && !client.hasCodeAccess)

        BillingProtocol.respond = { request in
            if request.url!.path == "/api/billing/session" { return (200, ["session": "new-session", "appAccountToken": uuid]) }
            return reply(true, "code-access")
        }
        result = await client.redeemCode("TEST-CODE")
        precondition(result == .success)

        // 期限切れ購入の確認・通信エラーではコードの資格が残る。
        BillingProtocol.respond = { _ in reply(false, nil) }
        let expired = try await client.synchronize("expired-proof")
        precondition(!expired && client.hasCodeAccess && stored()["accessToken"] as? String == "code-access")
        BillingProtocol.respond = { _ in (400, ["error": "invalid_purchase"]) }
        do { _ = try await client.synchronize("bad-proof"); fatalError("invalid proof must fail") }
        catch is BillingClient.Pending {}
        precondition(client.hasCodeAccess)
        BillingProtocol.respond = { _ in (503, ["error": "billing_unavailable"]) }
        do { _ = try await client.authorization(force: true); fatalError("outage must remain pending") }
        catch is BillingClient.Pending {}
        precondition(client.hasCodeAccess)

        // 有効な購入なら置き換わる。
        BillingProtocol.respond = { _ in reply(true, "purchase-access") }
        let active = try await client.synchronize("active-proof")
        precondition(active && !client.hasCodeAccess && stored()["viaCode"] == nil)
        precondition(stored()["accessToken"] as? String == "purchase-access")

        // コードの交換・削除後(purchase_not_found)と401で資格が消え、再評価する。
        for (status, code) in [(400, "purchase_not_found"), (401, "billing_unauthorized")] {
            BillingProtocol.respond = { request in
                if request.url!.path == "/api/billing/session" { return (200, ["session": "new-session", "appAccountToken": uuid]) }
                return reply(true, "code-access")
            }
            result = await client.redeemCode("TEST-CODE")
            precondition(result == .success)
            let before = EntitlementStore.shared.refreshes
            BillingProtocol.respond = { request in
                precondition(request.url!.path == "/api/billing/refresh")
                return (status, ["error": code])
            }
            let headers = try await client.authorization(force: true)
            precondition(headers.isEmpty && !client.hasCodeAccess)
            precondition(EntitlementStore.shared.refreshes == before + 1)
        }

        // clearAccessはviaCodeも消す。
        BillingProtocol.respond = { request in
            if request.url!.path == "/api/billing/session" { return (200, ["session": "new-session", "appAccountToken": uuid]) }
            return reply(true, "code-access")
        }
        result = await client.redeemCode("TEST-CODE")
        precondition(result == .success)
        client.clearAccess()
        precondition(!client.hasCodeAccess && stored()["viaCode"] == nil && stored()["refreshToken"] == nil)
        print("BillingClient: review access code cases passed")
    }
}
#endif
