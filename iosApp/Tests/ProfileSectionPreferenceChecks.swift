import Foundation

@main
struct ProfileSectionPreferenceChecks {
    static func main() {
        let suite = "ProfileSectionPreferenceChecks.\(UUID().uuidString)"
        let defaults = UserDefaults(suiteName: suite)!
        defer { defaults.removePersistentDomain(forName: suite) }
        let first = UUID()
        let other = UUID()
        let section = UUID()
        let replacement = UUID()
        let catalog = [section.uuidString.lowercased(), replacement.uuidString]
        typealias Preference = ProfileSectionPreference

        func open(_ account: UUID, waiting: Bool = false, shoulder: String? = nil,
                  ids: [String]? = nil) -> Preference.OpeningTarget? {
            Preference.openingTarget(waitingForContext: waiting, shoulderKey: shoulder,
                                     remembered: Preference.lastSection(for: account, defaults: defaults),
                                     catalogIDs: ids ?? catalog)
        }

        precondition(open(first) == nil)
        precondition(Preference.shouldRememberManualPick(waitingForContext: false, shoulderKey: nil))
        Preference.remember(section, for: first, defaults: defaults)
        precondition(open(first) == .remembered(section))
        precondition(open(first, shoulder: "train-shoulder") == .shoulder("train-shoulder"))
        precondition(open(first, waiting: true) == nil)
        precondition(open(first, waiting: true, shoulder: "train-shoulder") == nil)
        precondition(!Preference.shouldRememberManualPick(waitingForContext: true, shoulderKey: nil))
        precondition(!Preference.shouldRememberManualPick(waitingForContext: false, shoulderKey: "train-shoulder"))
        precondition(open(first, ids: []) == nil)
        precondition(open(other) == nil)
        Preference.remember(replacement, for: other, defaults: defaults)
        precondition(open(other) == .remembered(replacement))
        precondition(open(first) == .remembered(section))
        Preference.remember(replacement, for: first, defaults: defaults)
        precondition(open(first) == .remembered(replacement))
        print("Profile section preference checks passed")
    }
}
