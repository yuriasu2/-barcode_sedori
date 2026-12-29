import Foundation

@main
struct GraphArchiveTests {
    static func main() throws {
        try testStorePublishesTheStoredASIN()
        print("GraphArchive: store notification passed")
        testFreshnessBoundaries()
        print("GraphArchive: freshness boundaries passed")
        try testStoredAtIsTheFileModificationDate()
        print("GraphArchive: stored time passed")
    }

    // 24時間未満だけが新しい。ちょうど・超過・未来の時刻(時計が戻された)・時刻不明は期限切れ。
    private static func testFreshnessBoundaries() {
        let now = Date(timeIntervalSince1970: 1_800_000_000)
        let day: TimeInterval = 24 * 60 * 60
        func fresh(age: TimeInterval) -> Bool {
            GraphArchive.isFresh(storedAt: now.addingTimeInterval(-age), now: now)
        }
        precondition(GraphArchive.freshnessTTL == day, "TTL must be 24 hours")
        precondition(fresh(age: 0), "just received must be fresh")
        precondition(fresh(age: day - 1), "younger than 24h must be fresh")
        precondition(!fresh(age: day), "exactly 24h must be expired")
        precondition(!fresh(age: day + 1), "older than 24h must be expired")
        precondition(!fresh(age: -1), "negative age must be expired")
        precondition(!GraphArchive.isFresh(storedAt: nil, now: now), "unknown time must be expired")
    }

    private static func testStoredAtIsTheFileModificationDate() throws {
        let asin = "TEST\(UUID().uuidString.replacingOccurrences(of: "-", with: ""))"
        precondition(GraphArchive.storedAt(for: asin) == nil, "missing file has no stored time")

        let graph = try JSONDecoder().decode(
            GraphData.self,
            from: Data(#"{"series":{"amazon":[],"new":[],"used":[],"rank":[]}}"#.utf8)
        )
        GraphArchive.store(graph, for: asin)
        let url = FileManager.default.urls(for: .applicationSupportDirectory, in: .userDomainMask)[0]
            .appendingPathComponent("graphs-v2/\(asin).json")
        defer { try? FileManager.default.removeItem(at: url) }

        let past = Date(timeIntervalSince1970: 1_700_000_000)
        try FileManager.default.setAttributes([.modificationDate: past], ofItemAtPath: url.path)
        precondition(GraphArchive.storedAt(for: asin) == past,
                     "stored time must be the file modification date")
    }

    private static func testStorePublishesTheStoredASIN() throws {
        let asin = "TEST\(UUID().uuidString.replacingOccurrences(of: "-", with: ""))"
        let graph = try JSONDecoder().decode(
            GraphData.self,
            from: Data(#"{"series":{"amazon":[],"new":[],"used":[],"rank":[],"newCount":[],"usedCount":[],"collectibleCount":[]},"quota":null,"_keepaDebug":null}"#.utf8)
        )

        let directory = FileManager.default.urls(for: .applicationSupportDirectory, in: .userDomainMask)[0]
            .appendingPathComponent("graphs-v2", isDirectory: true)
        try FileManager.default.createDirectory(at: directory, withIntermediateDirectories: true)

        let notificationExpectation = NotificationExpectation()
        let observer = NotificationCenter.default.addObserver(
            forName: GraphArchive.didStoreNotification,
            object: nil,
            queue: nil
        ) { notification in
            notificationExpectation.asin = notification.userInfo?[GraphArchive.storedASINUserInfoKey] as? String
        }
        defer { NotificationCenter.default.removeObserver(observer) }

        GraphArchive.store(graph, for: asin)

        precondition(notificationExpectation.asin == asin,
                     "storing a graph must notify listeners of the stored ASIN")
        try? FileManager.default.removeItem(at: directory.appendingPathComponent("\(asin).json"))
    }
}

private final class NotificationExpectation {
    var asin: String?
}
