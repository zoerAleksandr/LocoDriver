import CryptoKit
import Foundation

/// Persists only the last section's UUID. Account isolation comes from the
/// account UUID's digest in the preference key, never a stored session/token.
enum ProfileSectionPreference {
    enum OpeningTarget: Equatable {
        case shoulder(String)
        case remembered(UUID)
    }

    /// The presence of a route or train does not itself imply a shoulder.
    /// Wait for that context to resolve so a saved section cannot flash first.
    static func openingTarget(waitingForContext: Bool, shoulderKey: String?,
                              remembered: UUID?, catalogIDs: [String]) -> OpeningTarget? {
        guard !waitingForContext else { return nil }
        if let shoulderKey { return .shoulder(shoulderKey) }
        guard let remembered, catalogIDs.contains(where: { UUID(uuidString: $0) == remembered }) else { return nil }
        return .remembered(remembered)
    }

    static func shouldRememberManualPick(waitingForContext: Bool, shoulderKey: String?) -> Bool {
        !waitingForContext && shoulderKey == nil
    }

    static func lastSection(for account: UUID, defaults: UserDefaults = .standard) -> UUID? {
        defaults.string(forKey: key(for: account)).flatMap(UUID.init(uuidString:))
    }

    static func remember(_ section: UUID, for account: UUID, defaults: UserDefaults = .standard) {
        defaults.set(section.uuidString.lowercased(), forKey: key(for: account))
    }

    private static func key(for account: UUID) -> String {
        let digest = SHA256.hash(data: Data(account.uuidString.lowercased().utf8))
        return "trackProfile.lastSection.v1." + digest.map { String(format: "%02x", $0) }.joined()
    }
}

/// A RAM-only tag for a session, compared after every suspension that can
/// cross sign-in/sign-out. The server independently validates the bearer.
struct ProfileSectionSession: Equatable {
    let account: UUID
    private let fingerprint: SHA256.Digest

    init(account: UUID, accessToken: String) {
        self.account = account
        fingerprint = SHA256.hash(data: Data(accessToken.utf8))
    }
}
