struct TrainAutoRecordOptions: Equatable {
    var track: Bool
    var stations: Bool

    var canStart: Bool { track || stations }
    var rawValue: Int { (track ? 1 : 0) | (stations ? 2 : 0) }

    init(track: Bool, stations: Bool) {
        self.track = track
        self.stations = stations
    }

    init?(savedValue: Int?) {
        guard let savedValue, (1...3).contains(savedValue) else { return nil }
        self.init(track: savedValue & 1 != 0, stations: savedValue & 2 != 0)
    }

    enum QuickAction: Equatable { case setup, start, stop, switchTrain, needsTrackConsent }

    static func quickAction(saved: Self?, consent: Bool, starting: Bool, running: Bool, otherTrain: Bool) -> QuickAction {
        if starting || (running && !otherTrain) { return .stop }
        guard let saved, saved.canStart else { return .setup }
        if saved.track && !consent { return .needsTrackConsent }
        return running ? .switchTrain : .start
    }

    static let firstRun = Self(track: true, stations: true)

    static func standard(savingTrack: Bool) -> Self {
        .init(track: savingTrack, stations: true)
    }

    /// The previous app version implicitly recorded station times for a train.
    static func restored(_ saved: Int?, consent: Bool, hasTrain: Bool) -> Self {
        let options = saved.map { Self(track: $0 & 1 != 0, stations: $0 & 2 != 0) }
            ?? .standard(savingTrack: consent)
        return .init(track: options.track && consent, stations: options.stations && hasTrain)
    }
}
