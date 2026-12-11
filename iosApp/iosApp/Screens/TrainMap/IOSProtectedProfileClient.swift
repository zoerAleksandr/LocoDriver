import CryptoKit
import Foundation

/// Account-based iOS profile access. This client does not claim that the
/// ephemeral encryption key identifies or attests a device.
@available(iOS 17.0, *)
actor IOSProtectedProfileClient {
    static let shared = IOSProtectedProfileClient()

    struct Identity: Equatable, Sendable {
        let userID: String
        let bearer: String

        /// The signed access token is already present after sign-in; the separate
        /// Keychain user-id entry may be empty until the profile request finishes.
        /// Decoding the subject here only binds HPKE to the expected account.
        /// The HTTPS server independently verifies the token and its real user.
        init?(accessToken: String) {
            struct Claims: Decodable { let sub: UUID }
            guard accessToken.utf8.count <= 8_192 else { return nil }
            let segments = accessToken.split(separator: ".", omittingEmptySubsequences: false)
            guard segments.count == 3, segments.allSatisfy({ !$0.isEmpty }) else { return nil }
            let base64 = segments[1].replacingOccurrences(of: "-", with: "+")
                .replacingOccurrences(of: "_", with: "/")
            let padding = (4 - base64.utf8.count % 4) % 4
            guard let data = Data(base64Encoded: base64 + String(repeating: "=", count: padding)),
                  let claims = try? JSONDecoder().decode(Claims.self, from: data) else { return nil }
            userID = claims.sub.uuidString.lowercased()
            bearer = accessToken
        }
    }

    enum Failure: Error, Equatable {
        case signIn, busy, unavailable, sectionChanged, rateLimited, rejected, invalid
    }

    private struct ProfileRequest: Encodable {
        let version: Int
        let recipient: String
    }

    private final class NoRedirects: NSObject, URLSessionTaskDelegate {
        func urlSession(_ session: URLSession, task: URLSessionTask,
                        willPerformHTTPRedirection response: HTTPURLResponse,
                        newRequest request: URLRequest,
                        completionHandler: @escaping @Sendable (URLRequest?) -> Void) {
            completionHandler(nil)
        }
    }

    private let session: URLSession
    private let api: URL

    #if ADVISOR_QA_LOOPBACK
    static func loopbackForTests(_ port: UInt16) -> IOSProtectedProfileClient {
        IOSProtectedProfileClient(api: URL(string: "http://127.0.0.1:\(port)/v1/advisor/ios/account/")!)
    }
    #endif
    private var active = false

    private init(api: URL = URL(string: "https://api.locodriver.ru/v1/advisor/ios/account/")!) {
        self.api = api
        let config = URLSessionConfiguration.ephemeral
        config.urlCache = nil
        config.httpShouldSetCookies = false
        config.httpCookieAcceptPolicy = .never
        config.timeoutIntervalForRequest = 25
        config.timeoutIntervalForResource = 35
        session = URLSession(configuration: config, delegate: NoRedirects(), delegateQueue: nil)
    }

    func load(sectionID: String, version: Int,
              identity: @Sendable () async throws -> Identity?) async throws -> TrainTrackProfile {
        guard let id = UUID(uuidString: sectionID), version >= 0 else { throw Failure.invalid }
        guard !active else { throw Failure.busy }
        active = true
        defer { active = false }
        guard let bound = try await identity(), UUID(uuidString: bound.userID) != nil,
              !bound.bearer.isEmpty else { throw Failure.signIn }

        let section = id.uuidString.lowercased()
        let account = bound.userID.lowercased()
        let key = P256.KeyAgreement.PrivateKey()
        let recipient = key.publicKey.x963Representation.base64EncodedString()
        let body = ProfileRequest(version: version, recipient: recipient)
        try await ensure(bound, current: identity)
        let envelope = try await post("profiles/" + section, body, session: bound, binary: true)
        try await ensure(bound, current: identity)
        let plaintext = try IOSProfileEnvelope.open(envelope, with: key, account: account, section: section, version: version)
        let profile = try ServerTrackProfile.decode(plaintext, expectedID: section, expectedVersion: version)
        try await ensure(bound, current: identity)
        return profile
    }

    private func ensure(_ established: Identity, current: @Sendable () async throws -> Identity?) async throws {
        try Task.checkCancellation()
        guard try await current() == established else { throw Failure.signIn }
        try Task.checkCancellation()
    }

    private func post<Input: Encodable>(_ suffix: String, _ body: Input, session identity: Identity,
                                        binary: Bool = false) async throws -> Data {
        guard let url = URL(string: suffix, relativeTo: api)?.absoluteURL else { throw Failure.invalid }
        var request = URLRequest(url: url, cachePolicy: .reloadIgnoringLocalCacheData)
        request.httpMethod = "POST"
        request.setValue("Bearer " + identity.bearer, forHTTPHeaderField: "Authorization")
        request.setValue("application/json", forHTTPHeaderField: "Content-Type")
        request.setValue(binary ? "application/octet-stream" : "application/json", forHTTPHeaderField: "Accept")
        if suffix.hasPrefix("profiles/") {
            request.setValue("1", forHTTPHeaderField: "X-Loco-iOS-Profile-Axis")
            request.setValue("1", forHTTPHeaderField: "X-Loco-iOS-Profile-Track-Rules")
        }
        request.httpBody = try JSONEncoder().encode(body)
        let (bytes, rawResponse) = try await session.bytes(for: request)
        guard let response = rawResponse as? HTTPURLResponse else { throw Failure.unavailable }
        switch response.statusCode {
        case 401: throw Failure.signIn
        case 404, 405, 503: throw Failure.unavailable
        case 409: throw Failure.sectionChanged
        case 429: throw Failure.rateLimited
        case 200...204: break
        case 403:
            throw Failure.rejected
        default: throw Failure.unavailable
        }
        if binary {
            guard response.statusCode == 200,
                  response.mimeType?.lowercased() == "application/octet-stream" else { throw Failure.invalid }
        }
        let limit = binary ? 12 * 1024 * 1024 + 128 : 16 * 1024
        guard response.expectedContentLength < 0 || response.expectedContentLength <= limit else { throw Failure.invalid }
        var data = Data()
        for try await byte in bytes {
            guard data.count < limit else { throw Failure.invalid }
            data.append(byte)
        }
        try Task.checkCancellation()
        return data
    }

}
