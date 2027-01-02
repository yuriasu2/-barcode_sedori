import Foundation
import UIKit

enum APIClientError: Error, LocalizedError {
    case invalidBaseURL
    case invalidResponse
    case httpError(status: Int, body: String)
    case decodingError(Error)
    case underlying(Error)
    /// 無料枠ユニットモデル(Phase B)の上限超過(HTTP 429, error=="quota_exceeded")。
    /// quotaには超過時点の残量(通常unitsRemaining=0)が入る。
    case quotaExceeded(quota: QuotaInfo?, message: String?)
    /// Keepa混雑(HTTP 429, error=="keepa_busy")。共有Keepaキーのキューがあふれた/待ちがタイムアウトした。
    /// messageはサーバーが返す文言(「混み合っているので時間を空けてお試しください。」)。
    case keepaBusy(message: String?)
    /// IPレート制限(HTTP 429, error=="rate_limited")。共有Keepaキーを消費する検索が
    /// 短時間に集中したときにサーバーが返す。正規の利用では通常到達しない。
    case rateLimited(message: String?)
    /// FBA手数料見積り不可(HTTP 502, error=="fees_estimate_unavailable")。
    /// SP-API側がその商品の手数料見積りを返さなかった場合(例: FBA用の梱包サイズ・重量が
    /// カタログに未登録)。呼び出し側(PurchaseFormView)はこれを検知したら概算フォールバックに
    /// 逃がさず、取得できなかった旨をそのまま表示する(「概算」と誤認させないため)。
    case feesEstimateUnavailable(message: String?)
    /// 電池・危険物ありのFBA出品(HTTP 422, error=="dangerous_goods_unsupported")。
    case dangerousGoodsUnsupported(message: String?)

    var errorDescription: String? {
        switch self {
        case .invalidBaseURL:
            return "サーバーURLが不正です。設定タブでURLを確認してください。"
        case .invalidResponse:
            return "サーバーからの応答が不正です。"
        case .httpError(let status, let body):
            return "サーバーエラー(\(status)): \(body)"
        case .decodingError(let error):
            return "応答の解析に失敗しました: \(error.localizedDescription)"
        case .underlying(let error):
            return error.localizedDescription
        case .quotaExceeded(_, let message):
            return message ?? "本日の無料スキャン上限に達しました。"
        case .keepaBusy(let message):
            return message ?? "混み合っているので時間を空けてお試しください。"
        case .rateLimited(let message):
            return message ?? "アクセスが集中しています。しばらく時間を空けてお試しください。"
        case .feesEstimateUnavailable(let message):
            return message ?? "この商品の手数料情報を取得できませんでした。"
        case .dangerousGoodsUnsupported(let message):
            return message ?? DangerousGoodsDeclaration.unsupportedMessage
        }
    }
}

/// 429(quota_exceeded)時のエラーボディ。
private struct QuotaExceededBody: Decodable {
    let error: String?
    let message: String?
    let quota: QuotaInfo?
}

/// サーバーとの通信を担うクライアント。
/// API契約 (/api/search, /api/health 等) に対応する。旧/api/offers(第2段階のオファー再取得)は
/// SP-API経路が/api/searchへオファーを同梱するようになったため撤去済み。
/// CHANGES-v2.mdによりインストアコード学習機能(/api/learn)は廃止された。
final class APIClient {
    static let shared = APIClient()

    private let session: URLSession
    private let decoder: JSONDecoder
    /// 端末識別子(Keychain永続のランダムUUID。DeviceIdentifier参照)。
    /// サーバー側の無料枠クォータ(deviceQuota)がこの値でユニットを数える。
    /// サーバーはこのヘッダーが無いリクエストを400で拒否するため、必ず送る(非Optional)。
    private let deviceId: String = DeviceIdentifier.current

    init(session: URLSession = .shared) {
        self.session = session

        let decoder = JSONDecoder()
        self.decoder = decoder
    }

    /// UserDefaultsに保存されたベースURLを取得する。
    private func baseURL() throws -> URL {
        let raw = SettingsStore.shared.serverURLString
        guard var components = URLComponents(string: raw) else {
            throw APIClientError.invalidBaseURL
        }
        // 末尾スラッシュを除去しておく(パス連結時の重複防止)
        if components.path.hasSuffix("/") {
            components.path = String(components.path.dropLast())
        }
        guard let url = components.url else {
            throw APIClientError.invalidBaseURL
        }
        return url
    }

    private func makeRequest(path: String, queryItems: [URLQueryItem] = []) throws -> URLRequest {
        let base = try baseURL()
        guard var components = URLComponents(url: base.appendingPathComponent(path), resolvingAgainstBaseURL: false) else {
            throw APIClientError.invalidBaseURL
        }
        if !queryItems.isEmpty {
            components.queryItems = queryItems
        }
        guard let url = components.url else {
            throw APIClientError.invalidBaseURL
        }
        var request = URLRequest(url: url)
        request.timeoutInterval = 10
        request.setValue("application/json", forHTTPHeaderField: "Accept")
        addDeviceHeader(to: &request)
        addSpApiHeadersIfNeeded(to: &request)
        addKeepaKeyHeaderIfNeeded(to: &request)
        #if DEBUG
        addKeepaDebugHeaderIfNeeded(to: &request)
        addKeepaDemoHeaderIfNeeded(to: &request)
        #endif
        return request
    }

    /// JSONボディ付きPOSTリクエストを作る。ヘッダー類(X-Device-Id /
    /// X-Spapi-Refresh-Token / X-Spapi-Seller-Id)はmakeRequestと同一の付与ロジックを通す。
    private func makePostRequest<Body: Encodable>(path: String, body: Body) throws -> URLRequest {
        var request = try makeRequest(path: path)
        request.httpMethod = "POST"
        request.setValue("application/json", forHTTPHeaderField: "Content-Type")
        do {
            request.httpBody = try JSONEncoder().encode(body)
        } catch {
            throw APIClientError.underlying(error)
        }
        return request
    }

    /// 端末識別子ヘッダー(X-Device-Id)を付与する。サーバー側の無料枠クォータ用。
    /// DeviceIdentifierが常に値を返すため条件分岐は不要(以前はIDFVがnilのとき無付与だった)。
    private func addDeviceHeader(to request: inout URLRequest) {
        request.setValue(deviceId, forHTTPHeaderField: "X-Device-Id")
    }

    /// SP-API連携が有効(Toggle ON かつリフレッシュトークンが非空)であれば、リクエストにSP-API認証ヘッダーを付与する。
    /// clientId/clientSecretは常にサーバー側の.envを使うため送信しない。サーバーは受け取ったリフレッシュトークンで
    /// SP-APIを呼び出す(サーバーには保存しない)。
    private func addSpApiHeadersIfNeeded(to request: inout URLRequest) {
        let settings = SettingsStore.shared

        // 利用者自身の連携(BYO)が有効なら、そのリフレッシュトークンを常に送る。
        // 未連携のときは何も付けない(サーバーはKeepa経路へフォールバックする)。
        guard settings.isSpApiLinkUsable else { return }

        request.setValue(settings.spapiRefreshToken, forHTTPHeaderField: "X-Spapi-Refresh-Token")
        // sellerId(出品系APIが必須とするIDで、Sellers APIからは取得不可能なためOAuth認可時に
        // 受け取った値をここで送る)。未取得(旧認可のまま)の場合は付与しない。
        let sellerId = settings.spapiSellerId.trimmingCharacters(in: .whitespacesAndNewlines)
        if !sellerId.isEmpty {
            request.setValue(sellerId, forHTTPHeaderField: "X-Spapi-Seller-Id")
        }
    }

    /// 利用者自身のKeepa APIキー(BYO)が設定されていれば、リクエストにX-Keepa-Keyヘッダーを付与する。
    /// Proかつキーが非空のときだけ付ける(Keepaキー入力欄自体がPro限定のため、無料プランでは
    /// 送っても意味が無い)。Pro状態はEntitlementStoreがミラーした
    /// UserDefaultsを同期で読む(EntitlementStore.shared.isProはメインアクター隔離のため、
    /// 非メインアクターのAPIClientから直接は参照できない)。
    ///
    private func addKeepaKeyHeaderIfNeeded(to request: inout URLRequest) {
        let isPro = UserDefaults.standard.bool(forKey: EntitlementStore.isProCachedKey)
        guard isPro else { return }
        let settings = SettingsStore.shared
        guard settings.isKeepaKeyUsable else { return }
        request.setValue(settings.keepaApiKey, forHTTPHeaderField: "X-Keepa-Key")
    }

    #if DEBUG
    /// 開発者向けのKeepaスロットルデバッグ表示が有効なら、リクエストにX-Keepa-Debugヘッダーを付与する。
    /// トグル自体がDEBUG専用UI(SettingsView)だが、ヘッダー付与コードもここで#if DEBUGごと囲み二重に守る
    /// (本番配布ビルドには一切含まれない)。Pro/無料は問わない(デバッグ機能なので誰でも有効化できてよい)。
    private func addKeepaDebugHeaderIfNeeded(to request: inout URLRequest) {
        guard SettingsStore.shared.keepaThrottleDebugEnabled else { return }
        request.setValue("1", forHTTPHeaderField: "X-Keepa-Debug")
    }

    /// 開発者向けのKeepaスロットルデモモードが有効なら、リクエストにX-Keepa-Demoヘッダーを付与する。
    /// これによりサーバー側のスロットル判定だけが本番の共有インスタンス('global')から隔離された
    /// 'demo'インスタンスへ振り分けられる(実際のKeepa API呼び出し・商品データ取得は今までどおり行う)。
    /// addKeepaDebugHeaderIfNeededと同じ場所・同じ流儀で#if DEBUGごと囲み二重に守る。
    private func addKeepaDemoHeaderIfNeeded(to request: inout URLRequest) {
        guard SettingsStore.shared.keepaThrottleDemoEnabled else { return }
        request.setValue("1", forHTTPHeaderField: "X-Keepa-Demo")
    }

    /// 開発者向け: POST /api/admin/quota-reset用の固定トークン。サーバー側の ADMIN_TOKEN
    /// secret(`wrangler secret put ADMIN_TOKEN`)と同じ値を設定すること。他secretと使い回さない。
    /// DEBUGビルド専用でReleaseバイナリには含まれない(fallbackUnitIdと同じ扱い)。
    private enum AdminConfig {
        static let token = "ad9c4bb620290553d42bc0400c658b2fec69aeee67b96bc3"
    }
    #endif

    private func perform<T: Decodable>(_ request: URLRequest, as type: T.Type) async throws -> T {
        let data: Data
        let response: URLResponse
        do {
            (data, response) = try await authorizedData(for: request)
        } catch {
            throw APIClientError.underlying(error)
        }

        guard let httpResponse = response as? HTTPURLResponse else {
            throw APIClientError.invalidResponse
        }

        guard (200...299).contains(httpResponse.statusCode) else {
            // 無料枠ユニットモデルの上限超過は専用エラーへ変換する(UIが枠切れ状態を判別できるよう
            // quotaを持ち回るため)。デコードに失敗した場合は従来のhttpErrorへフォールバックする。
            if httpResponse.statusCode == 429,
               let quotaBody = try? decoder.decode(QuotaExceededBody.self, from: data),
               quotaBody.error == "quota_exceeded" {
                throw APIClientError.quotaExceeded(quota: quotaBody.quota, message: quotaBody.message)
            }
            // Keepa混雑(429)。quota_exceededと同じボディ形式(quotaフィールドは無し=nil)のため
            // QuotaExceededBodyを使い回してデコードする。
            if httpResponse.statusCode == 429,
               let busyBody = try? decoder.decode(QuotaExceededBody.self, from: data),
               busyBody.error == "keepa_busy" {
                throw APIClientError.keepaBusy(message: busyBody.message)
            }
            // IPレート制限(429)。keepa_busyと同じボディ形式のためQuotaExceededBodyを使い回す。
            if httpResponse.statusCode == 429,
               let limitedBody = try? decoder.decode(QuotaExceededBody.self, from: data),
               limitedBody.error == "rate_limited" {
                throw APIClientError.rateLimited(message: limitedBody.message)
            }
            // FBA手数料見積り不可(502)。同じくQuotaExceededBodyを使い回す(quotaフィールドは無し=nil)。
            if httpResponse.statusCode == 502,
               let unavailableBody = try? decoder.decode(QuotaExceededBody.self, from: data),
               unavailableBody.error == "fees_estimate_unavailable" {
                throw APIClientError.feesEstimateUnavailable(message: unavailableBody.message)
            }
            if httpResponse.statusCode == 422,
               let dgBody = try? decoder.decode(QuotaExceededBody.self, from: data),
               dgBody.error == "dangerous_goods_unsupported" {
                throw APIClientError.dangerousGoodsUnsupported(message: dgBody.message)
            }
            let body = String(data: data, encoding: .utf8) ?? ""
            throw APIClientError.httpError(status: httpResponse.statusCode, body: body)
        }

        do {
            return try decoder.decode(T.self, from: data)
        } catch {
            throw APIClientError.decodingError(error)
        }
    }

    private func authorizedData(for original: URLRequest) async throws -> (Data, URLResponse) {
        var request = original
        for (name, value) in try await BillingClient.shared.authorization() {
            request.setValue(value, forHTTPHeaderField: name)
        }
        let first = try await session.data(for: request)
        // Only GET is replayed. A listing POST may already have reached Amazon.
        if (first.1 as? HTTPURLResponse)?.statusCode == 401, (request.httpMethod ?? "GET") == "GET" {
            request.setValue(nil, forHTTPHeaderField: "Authorization")
            request.setValue(nil, forHTTPHeaderField: "X-Billing-Session")
            for (name, value) in try await BillingClient.shared.authorization(force: true) {
                request.setValue(value, forHTTPHeaderField: name)
            }
            return try await session.data(for: request)
        }
        return first
    }

    /// GET /api/search?code={13桁}
    func search(code: String) async throws -> SearchResult {
        let request = try makeRequest(path: "/api/search", queryItems: [URLQueryItem(name: "code", value: code)])
        return try await perform(request, as: SearchResult.self)
    }

    /// GET /api/graph-data?asin={ASIN}
    /// 価格・ランキングの履歴データ(Pro限定)。端末側でSwift Chartsに描画するため、
    /// 旧/api/graphのようなKeepa側レンダリング画像ではなく生データを受け取る。
    func graphData(asin: String) async throws -> GraphData {
        let request = try makeRequest(path: "/api/graph-data", queryItems: [URLQueryItem(name: "asin", value: asin)])
        return try await perform(request, as: GraphData.self)
    }

    /// GET /api/quota
    /// 無料枠ユニットモデル(Phase B)の現在の残量。Proは {"unlimited":true,"reason":"pro"}、
    /// 非Proはquotaオブジェクトを返す(いずれもQuotaInfoで受けられる)。
    func quota() async throws -> QuotaInfo {
        let request = try makeRequest(path: "/api/quota")
        return try await perform(request, as: QuotaInfo.self)
    }

    /// GET /api/listings/restrictions?asin=&condition=
    /// 出品フォーム表示時の出品制限チェック(Pro+SP-API連携必須。サーバー側403ゲートあり)。
    func listingsRestrictions(asin: String, condition: String) async throws -> ListingRestrictionsResult {
        let request = try makeRequest(path: "/api/listings/restrictions", queryItems: [
            URLQueryItem(name: "asin", value: asin),
            URLQueryItem(name: "condition", value: condition),
        ])
        return try await perform(request, as: ListingRestrictionsResult.self)
    }

    /// GET /api/listings/dangerous-goods?asin=
    /// FBA出品フォームの危険物・電池の既定値決めに使う(SP-API連携必須。プランは問わない)。
    func dangerousGoodsInfo(asin: String) async throws -> DangerousGoodsInfo {
        let request = try makeRequest(path: "/api/listings/dangerous-goods", queryItems: [
            URLQueryItem(name: "asin", value: asin),
        ])
        return try await perform(request, as: DangerousGoodsInfo.self)
    }

    /// GET /api/fees-estimate?asin=&price=&fba=(1|0)&shipping=
    /// 仕入れフォームの利益セクションが使う手数料見積り(Amazon連携のみ必須。サーバー側403ゲートあり)。
    /// fbaはIsAmazonFulfilledに連動する(true=FBA手数料込み、false=自己発送)。
    /// shippingは購入者が支払う配送料(円。0以上の整数)。Amazonの販売手数料は
    /// 「出品価格+配送料」に対して課されるため、手数料計算の基礎として渡す。
    func feesEstimate(asin: String, price: Int, fba: Bool, shipping: Int) async throws -> FeesEstimateResult {
        let request = try makeRequest(path: "/api/fees-estimate", queryItems: [
            URLQueryItem(name: "asin", value: asin),
            URLQueryItem(name: "price", value: String(price)),
            URLQueryItem(name: "fba", value: fba ? "1" : "0"),
            URLQueryItem(name: "shipping", value: String(shipping)),
        ])
        return try await perform(request, as: FeesEstimateResult.self)
    }

    /// POST /api/listings — オファー出品(putListingsItem)。
    /// 出品は非同期受理のため、ACCEPTEDでも反映まで数分かかる。
    func submitListing(_ payload: ListingSubmissionRequest) async throws -> ListingSubmissionResult {
        let request = try makePostRequest(path: "/api/listings", body: payload)
        return try await perform(request, as: ListingSubmissionResult.self)
    }

    /// GET /api/ads — サーバー管理型広告の配信設定(認証不要)。
    func fetchAds() async throws -> AdsResponse {
        let request = try makeRequest(path: "/api/ads")
        return try await perform(request, as: AdsResponse.self)
    }

    /// GET /api/notice — 障害告知・お知らせ(認証不要)。無ければ notice が null で返る。
    func fetchNotice() async throws -> ServerNotice? {
        let request = try makeRequest(path: "/api/notice")
        return try await perform(request, as: NoticeResponse.self).notice
    }

    /// POST /api/ads/event — 広告の表示(impression)/クリック(click)を計測する。
    /// 応答は200/204で本文が無いことがあるため、perform()のデコードは使わずステータスのみ確認する。
    func sendAdEvent(slot: String, adId: String, kind: String) async throws {
        struct AdEventBody: Encodable {
            let slot: String
            let adId: String
            let kind: String
        }
        let request = try makePostRequest(
            path: "/api/ads/event",
            body: AdEventBody(slot: slot, adId: adId, kind: kind)
        )
        let (_, response) = try await session.data(for: request)
        guard let httpResponse = response as? HTTPURLResponse, (200...299).contains(httpResponse.statusCode) else {
            throw APIClientError.invalidResponse
        }
    }

    /// GET /api/spapi/test
    /// 設定画面の「接続テスト」ボタンから呼ばれる。ヘッダーのSP-API認証情報でサーバーが疎通確認を行う。
    /// サーバーは常にHTTP 200で { ok: Bool, message: String? } を返す設計のため、
    /// httpErrorになった場合(サーバー未起動等)はそのままエラーを投げる。
    func spapiTest() async throws -> SpApiTestResult {
        let request = try makeRequest(path: "/api/spapi/test")
        return try await perform(request, as: SpApiTestResult.self)
    }

    /// GET /api/keepa-test
    /// 設定画面のKeepa連携セクションの「接続テスト」ボタンから呼ばれる。
    /// ヘッダー(X-Keepa-Key、addKeepaKeyHeaderIfNeeded経由)のキーでサーバーが疎通確認を行う。
    func keepaTest() async throws -> KeepaTestResult {
        let request = try makeRequest(path: "/api/keepa-test")
        return try await perform(request, as: KeepaTestResult.self)
    }

    /// POST /api/keepa-throttle-demo/seed?tokens=&ratePerMin=&refillPerMin=
    /// Keepaスロットルのデモモード(開発者向け)。'demo'インスタンス(本番の共有インスタンス
    /// 'global'とは完全に隔離)へ任意の残量・消費レートを注入し、そのスナップショットを返す。
    /// tokens/ratePerMin/refillPerMinはいずれもnilならクエリに含めない(サーバー側は省略可)。
    /// refillPerMinを指定すると、seed直後から時間経過で実際にトークンが補充されていく様子を
    /// 見られる(サーバー側は未指定なら従来通り0固定=自然回復しない)。
    func seedKeepaThrottleDemo(tokens: Double?, ratePerMin: Double?, refillPerMin: Double?) async throws -> KeepaThrottleDemoSeedResult {
        var queryItems: [URLQueryItem] = []
        if let tokens {
            queryItems.append(URLQueryItem(name: "tokens", value: String(tokens)))
        }
        if let ratePerMin {
            queryItems.append(URLQueryItem(name: "ratePerMin", value: String(ratePerMin)))
        }
        if let refillPerMin {
            queryItems.append(URLQueryItem(name: "refillPerMin", value: String(refillPerMin)))
        }
        var request = try makeRequest(path: "/api/keepa-throttle-demo/seed", queryItems: queryItems)
        request.httpMethod = "POST"
        return try await perform(request, as: KeepaThrottleDemoSeedResult.self)
    }

    #if DEBUG
    /// POST /api/admin/quota-reset — 開発者向け: このデバイスの当日分の無料枠消費・広告付与を
    /// サーバー側で0に戻す。再インストールしてもKeychain永続のDeviceIdentifierは変わらない
    /// (意図的な設計。DeviceIdentifier.swift参照)ため、検証中に枠を使い切ったときの
    /// リセット手段として用意している。DEBUGビルド専用(Releaseには存在しない)。
    func resetQuota() async throws -> QuotaInfo {
        var request = try makeRequest(path: "/api/admin/quota-reset")
        request.httpMethod = "POST"
        request.setValue(AdminConfig.token, forHTTPHeaderField: "X-Admin-Token")
        let result = try await perform(request, as: AdminQuotaResetResult.self)
        return result.quota
    }
    #endif

    /// 接続テスト用。GET /api/health があれば利用し、失敗した場合は /api/search を軽く叩いて疎通確認する。
    func testConnection() async throws {
        do {
            let request = try makeRequest(path: "/api/health")
            let (data, response) = try await session.data(for: request)
            guard let httpResponse = response as? HTTPURLResponse else {
                throw APIClientError.invalidResponse
            }
            if (200...299).contains(httpResponse.statusCode) {
                return
            }
            _ = data
            throw APIClientError.httpError(status: httpResponse.statusCode, body: "")
        } catch {
            // /api/health が無い、またはエラーの場合は /api/search を軽く叩いて疎通確認する
            let request = try makeRequest(path: "/api/search", queryItems: [URLQueryItem(name: "code", value: "0000000000000")])
            let (_, response) = try await session.data(for: request)
            guard let httpResponse = response as? HTTPURLResponse else {
                throw APIClientError.invalidResponse
            }
            // サーバーが応答しさえすれば疎通OKとみなす(4xx/5xxでもサーバーは生きている)
            if httpResponse.statusCode >= 200 {
                return
            }
            throw APIClientError.invalidResponse
        }
    }
}
