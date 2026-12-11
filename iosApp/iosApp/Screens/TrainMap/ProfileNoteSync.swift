import Foundation

struct ProfileNoteSync {
    struct Body: Codable, Equatable {
        let text: String
        let axisKm: Double
        let railKm: Double?
        let axisHash: String?
        let sectionVersion: Int?
        let segmentName: String?
    }
    struct Operation: Codable, Equatable {
        let id: UUID
        let note: Body?
    }
    struct Snapshot: Decodable {
        let revision: Int64
        let operations: [Operation]
    }
    private struct Batch: Encodable { let operations: [Operation] }

    enum Failure: Error { case invalidResponse, unavailable }

    private final class NoRedirect: NSObject, URLSessionTaskDelegate {
        func urlSession(_ session: URLSession, task: URLSessionTask, willPerformHTTPRedirection response: HTTPURLResponse,
                        newRequest request: URLRequest, completionHandler: @escaping @Sendable (URLRequest?) -> Void) {
            completionHandler(nil)
        }
    }

    private static let transport: URLSession = {
        let configuration = URLSessionConfiguration.ephemeral
        configuration.urlCache = nil
        configuration.timeoutIntervalForRequest = 15
        configuration.timeoutIntervalForResource = 25
        return URLSession(configuration: configuration, delegate: NoRedirect(), delegateQueue: nil)
    }()

    static func send(_ operations: [Operation], section: UUID, token: String) async throws -> Snapshot {
        let url = URL(string: "https://api.locodriver.ru/v1/profile-notes/\(section.uuidString.lowercased())/sync")!
        var request = URLRequest(url: url, cachePolicy: .reloadIgnoringLocalCacheData)
        request.httpMethod = "POST"
        request.setValue("Bearer \(token)", forHTTPHeaderField: "Authorization")
        request.setValue("application/json", forHTTPHeaderField: "Content-Type")
        request.httpBody = try JSONEncoder().encode(Batch(operations: operations))
        let (data, response) = try await transport.data(for: request)
        guard (response as? HTTPURLResponse)?.statusCode == 200 else { throw Failure.unavailable }
        guard data.count <= 20 * 1024 * 1024 else { throw Failure.invalidResponse }
        let snapshot = try JSONDecoder().decode(Snapshot.self, from: data)
        guard snapshot.revision >= 0, snapshot.operations.count <= 1024,
              Set(snapshot.operations.map(\.id)).count == snapshot.operations.count else { throw Failure.invalidResponse }
        return snapshot
    }
}
