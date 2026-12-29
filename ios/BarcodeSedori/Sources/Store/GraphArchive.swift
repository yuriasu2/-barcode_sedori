import Foundation

/// 価格推移グラフ(GraphData)をASINごとの個別ファイルとして永続化する。
/// 新しい履歴形式との混在を避けるため、旧`graphs`ディレクトリは読まず、
/// `graphs-v2`だけを使用する。
///
/// 【なぜ必要か】
/// 商品タブ(履歴)からの詳細表示はグラフをメモリキャッシュ
/// (PriceHistoryChartView)に頼っていたため、アプリを再起動するとグラフだけが消え、
/// 「グラフは検索時に取得してないため表示できません。」に変わっていた。履歴そのものは
/// 永続化されているのに、グラフだけ揮発するのは体験として一貫しない。
///
/// 【なぜ履歴JSONに同梱しないか】
/// ScanHistoryStoreは起動時に全件を1つの配列へデコードして常時保持する。グラフは1件
/// あたり数十KBあるため、同梱すると起動時のデコード時間とメモリが履歴の件数に比例して
/// 増え続ける。ASINごとの個別ファイルにして「開いたときだけ読む」形にすればその問題が無い。
///
/// 【鮮度】
/// ファイルは期限で消さない(履歴からは何日前のものでも通信せずに描く)。検索では
/// freshnessTTL(24時間)以内のものだけをそのまま使い、古いものは取り直す。受け取った時刻は
/// ファイルの更新日時で、別の記録項目は持たない。
///
/// 【置き場所】
/// Library/Application Support 配下。Cachesだと容量逼迫時にOSが予告なく削除するため、
/// 「履歴から見返せる」という機能の保証にならない(昨日は見られたのに今日は見られない、が起きる)。
/// 一方でiCloudバックアップからは除外する。取り直せるデータであり、利用者のバックアップ容量を
/// 圧迫させる理由が無いため。
enum GraphArchive {
    /// グラフファイルの保存完了を一覧などへ通知する。履歴行が先に表示された場合も、
    /// 保存後にミニグラフを再読み込みできるようにする。
    static let didStoreNotification = Notification.Name("GraphArchive.didStore")
    static let storedASINUserInfoKey = "asin"

    /// 保持する最大ファイル数。1件あたり実測30〜60KB程度のため、5,000件で概ね150〜300MB。
    /// 検索履歴の上限(ScanHistoryStore.maxItems)と揃えてあり、履歴に残っている商品は
    /// グラフも残っている状態になる。超過分は更新日時の古い順に削除する。
    static let maxFiles = 5000

    /// サーバーから受け取ったグラフを、取り直さずに検索で使える時間。
    /// メモリキャッシュ(PriceHistoryChartView.cacheTTL)と保存ファイルで共有する。
    static let freshnessTTL: TimeInterval = 24 * 60 * 60

    /// storedAt(サーバーから受け取った時刻)のデータがまだ新しいか。
    /// ちょうどfreshnessTTLは期限切れ。時刻が分からないときと、経過時間が負のとき
    /// (端末の時計が戻された等)も期限切れとして扱う。
    static func isFresh(storedAt: Date?, now: Date = Date()) -> Bool {
        guard let storedAt else { return false }
        let age = now.timeIntervalSince(storedAt)
        return age >= 0 && age < freshnessTTL
    }

    /// 上限を超えてもすぐには掃除せず、この件数ぶん溜まってからまとめて削除する。
    ///
    /// 掃除はディレクトリ全体を列挙して各ファイルの更新日時を取得する(ファイル数ぶんの
    /// statが走る)ため、上限に達したあと保存のたびに実行すると、件数に比例した処理が
    /// スキャンのたびに走ることになる。まとめて削除すれば、この重い処理はこの件数に
    /// 1回で済む(1回あたりの所要時間は増えるが、頻度が1/nになる)。
    private static let pruneSlack = 200

    /// 保存済みASINの索引。ディスクI/Oは非同期にしかできないが、呼び出し側(ProductDetailViewの
    /// body)は同期で「グラフを持っているか」を判定する必要があるため、ファイル名の集合だけを
    /// メモリに持つ。ASIN文字列のみなので500件でも数十KBにしかならない。
    private static var index: Set<String> = []
    private static var indexLoaded = false

    private static let directoryName = "graphs-v2"

    private static var directoryURL: URL? {
        guard let base = FileManager.default.urls(for: .applicationSupportDirectory, in: .userDomainMask).first else {
            return nil
        }
        return base.appendingPathComponent(directoryName, isDirectory: true)
    }

    /// 保存先ディレクトリを用意する(初回のみ作成し、iCloudバックアップ対象から外す)。
    private static func ensureDirectory() -> URL? {
        guard var url = directoryURL else { return nil }
        if !FileManager.default.fileExists(atPath: url.path) {
            do {
                try FileManager.default.createDirectory(at: url, withIntermediateDirectories: true)
                var values = URLResourceValues()
                values.isExcludedFromBackup = true
                try url.setResourceValues(values)
            } catch {
                return nil
            }
        }
        return url
    }

    private static func fileURL(for asin: String) -> URL? {
        // ASINは英数字のみだが、万一の不正値でディレクトリを抜けられないよう明示的に弾く。
        guard !asin.isEmpty, !asin.contains("/"), !asin.contains(".") else { return nil }
        return ensureDirectory()?.appendingPathComponent("\(asin).json")
    }

    /// 一覧用の非同期読み込みに使うURL。ディレクトリ作成や一覧走査は行わない。
    /// `yearlyRank`の呼び出し元はメインスレッド上で動くため、古い端末での同期I/Oを避ける。
    private static func existingFileURL(for asin: String) -> URL? {
        guard !asin.isEmpty, !asin.contains("/"), !asin.contains("."),
              let directoryURL else { return nil }
        return directoryURL.appendingPathComponent("\(asin).json")
    }

    /// 起動時に一度だけ、保存済みASINの索引をディレクトリ一覧から作る。
    static func loadIndexIfNeeded() {
        guard !indexLoaded else { return }
        indexLoaded = true
        guard let dir = ensureDirectory(),
              let names = try? FileManager.default.contentsOfDirectory(atPath: dir.path) else { return }
        index = Set(names.filter { $0.hasSuffix(".json") }.map { String($0.dropLast(5)) })
    }

    /// このASINのグラフを保存しているか(同期・ディスクへは触らない)。
    static func hasData(for asin: String) -> Bool {
        loadIndexIfNeeded()
        return index.contains(asin)
    }

    /// 保存済みのグラフを読む。デコードに失敗したファイルは壊れているとみなして捨てる
    /// (アプリのバージョン間でGraphDataの形が変わった場合も同じ扱いにする)。
    static func data(for asin: String) -> GraphData? {
        guard hasData(for: asin), let url = fileURL(for: asin) else { return nil }
        guard let raw = try? Data(contentsOf: url) else {
            index.remove(asin)
            return nil
        }
        guard let decoded = try? JSONDecoder().decode(GraphData.self, from: raw) else {
            try? FileManager.default.removeItem(at: url)
            index.remove(asin)
            return nil
        }
        return decoded
    }

    /// このASINのグラフを保存した時刻(=サーバーから受け取った時刻)。ファイルの更新日時を使う。
    static func storedAt(for asin: String) -> Date? {
        guard let url = existingFileURL(for: asin) else { return nil }
        return try? url.resourceValues(forKeys: [.contentModificationDateKey]).contentModificationDate
    }

    /// 一覧用。索引は呼び出し元で参照し、読み込み・デコードだけをバックグラウンドへ移す。
    /// 価格系列は保持せず、直近1年のランキングだけを返す。通信・キャッシュ更新は行わない。
    static func yearlyRank(for asin: String, endingAt end: Date) async -> [[Double]] {
        // hasData()は初回に最大5,000ファイルのディレクトリ走査を行うため、ここでは呼ばない。
        // ファイルの存在確認と読み込みはreader内で行い、メインスレッドを塞がない。
        guard let url = existingFileURL(for: asin) else { return [] }
        let start = Calendar.current.date(byAdding: .year, value: -1, to: end) ?? end
        let reader = Task.detached(priority: .utility) { () -> [[Double]] in
            guard !Task.isCancelled,
                  let raw = try? Data(contentsOf: url),
                  let graph = try? JSONDecoder().decode(GraphData.self, from: raw) else { return [] }
            return graph.series.rank.filter {
                $0.count >= 2 && $0[0].isFinite && $0[1].isFinite
                    && $0[0] >= start.timeIntervalSince1970
                    && $0[0] <= end.timeIntervalSince1970
            }
        }
        return await withTaskCancellationHandler(operation: {
            await reader.value
        }, onCancel: {
            reader.cancel()
        })
    }

    /// グラフを保存する。既存があれば上書きする。
    static func store(_ data: GraphData, for asin: String) {
        guard let url = fileURL(for: asin) else { return }
        guard let encoded = try? JSONEncoder().encode(data) else { return }
        do {
            try encoded.write(to: url, options: .atomic)
            loadIndexIfNeeded()
            index.insert(asin)
            pruneIfNeeded()
            NotificationCenter.default.post(
                name: didStoreNotification,
                object: nil,
                userInfo: [storedASINUserInfoKey: asin]
            )
        } catch {
            // 保存できなくても表示自体は続けられるため、失敗は無視する(次回また保存を試みる)。
        }
    }

    /// 上限を超えていたら更新日時の古い順に削除する。
    /// pruneSlackぶん溜まるまで実行しないので、スキャンのたびに走ることはない。
    private static func pruneIfNeeded() {
        guard index.count > maxFiles + pruneSlack, let dir = ensureDirectory() else { return }
        #if DEBUG
        // 掃除の実測用。ここはファイル数に比例する処理なので、上限を変えたときは
        // 実機でこのログを見て所要時間を確認すること(FREEMIUM-PLAN.md 4.2g)。
        let startedAt = Date()
        let before = index.count
        #endif
        let urls = (try? FileManager.default.contentsOfDirectory(
            at: dir,
            includingPropertiesForKeys: [.contentModificationDateKey],
            options: [.skipsHiddenFiles]
        )) ?? []
        // 更新日時の取り出しは先に1回だけ行う。ソートの比較子の中で取ると比較回数ぶん
        // (n log n 回)評価されてしまうため(5,000件で約13万回)。
        let dated = urls.map { url -> (url: URL, date: Date) in
            let date = (try? url.resourceValues(forKeys: [.contentModificationDateKey]).contentModificationDate) ?? .distantPast
            return (url, date)
        }
        let sorted = dated.sorted { $0.date < $1.date }
        for entry in sorted.prefix(max(0, sorted.count - maxFiles)) {
            try? FileManager.default.removeItem(at: entry.url)
            index.remove(entry.url.deletingPathExtension().lastPathComponent)
        }
        #if DEBUG
        print(String(format: "[GraphArchive] prune: %d件 → %d件 / %.1f ms",
                     before, index.count, Date().timeIntervalSince(startedAt) * 1000))
        #endif
    }

    #if DEBUG
    /// 掃除(pruneIfNeeded)が実機でどれくらい掛かるかを測るための、ダミーファイル生成。
    ///
    /// 既定の件数を maxFiles + pruneSlack にしてあるのは、この状態にしておくと
    /// **次に実際のスキャンでグラフを1件保存した時点で掃除が走る**ため。掃除の所要時間を
    /// 測りたいときは、生成したあとバーコードを1件スキャンしてログを見る。
    ///
    /// 中身は全ファイルで同じにしている。掃除のコストはファイル数と更新日時の取得で決まり、
    /// 中身に依存しないため。1件ぶんだけ組み立てて同じバイト列を書き回すことで、
    /// 5,000件ぶんのエンコードを避けている(それをやると生成自体に何十秒も掛かる)。
    ///
    /// 実行はメインスレッドの外で行う。約45KB × 5,200件 = 230MB前後の書き込みになるため、
    /// メインスレッドで走らせるとアプリが固まり、iOSのウォッチドッグに落とされる。
    /// @return 生成にかかった秒数。
    @discardableResult
    static func seedDummyFiles(count: Int = maxFiles + pruneSlack) async -> TimeInterval {
        let startedAt = Date()
        guard let dir = ensureDirectory() else { return 0 }
        let payload = dummyGraphJSON()

        await Task.detached(priority: .utility) {
            for i in 0..<count {
                // 実在のASINと衝突しない固定接頭辞。fileURL(for:)と同じく英数字のみにする。
                // ScanHistoryStore.seedDummyItems()が生成する履歴のASINと同じ規則にしてあり、
                // 両方を生成すれば履歴の詳細画面でこのグラフが表示される。
                let name = String(format: "DUMMY%05d", i)
                try? payload.write(to: dir.appendingPathComponent("\(name).json"), options: .atomic)
            }
        }.value

        // indexは他スレッドから触らず、生成後にディレクトリから読み直させる
        // (バックグラウンドで書きながらメインスレッドのindexを更新すると競合するため)。
        index.removeAll()
        indexLoaded = false
        loadIndexIfNeeded()
        return Date().timeIntervalSince(startedAt)
    }

    /// 実測(1件あたり30〜60KB / 1,600〜3,600点)に近い大きさのグラフJSONを1件ぶん作る。
    private static func dummyGraphJSON() -> Data {
        // 実データの内訳(4560017832)に倍率を掛けて、平均的な大きさ(約45KB)に寄せる。
        let counts = [
            "amazon": 10, "new": 50, "used": 900, "rank": 1130,
            "newCount": 60, "usedCount": 490, "collectibleCount": 50,
        ]
        var json = "{\"series\":{"
        json.reserveCapacity(64 * 1024)
        var first = true
        for (key, pointCount) in counts {
            if !first { json += "," }
            first = false
            json += "\"\(key)\":["
            var time = Date().timeIntervalSince1970 - Double(pointCount) * 3600
            for i in 0..<pointCount {
                if i > 0 { json += "," }
                json += "[\(Int(time)),\(Int.random(in: 100...99_999))]"
                time += 3600
            }
            json += "]"
        }
        json += "}}"
        return Data(json.utf8)
    }
    #endif

    /// 保存済みのグラフを全て削除する。検索履歴の全削除に合わせて呼ぶ
    /// (履歴が消えた後もグラフのファイルだけが残るのを防ぐ)。
    static func removeAll() {
        if let dir = directoryURL {
            try? FileManager.default.removeItem(at: dir)
        }
        index.removeAll()
        indexLoaded = false
    }
}
