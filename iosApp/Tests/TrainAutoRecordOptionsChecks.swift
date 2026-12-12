@main
struct TrainAutoRecordOptionsChecks {
    static func main() {
        for track in [false, true] {
            for stations in [false, true] {
                let mode = TrainAutoRecordOptions(track: track, stations: stations)
                precondition(mode.canStart == (track || stations))
                precondition(TrainAutoRecordOptions.restored(mode.rawValue, consent: true, hasTrain: true) == mode)
                precondition(TrainAutoRecordOptions.restored(mode.rawValue, consent: false, hasTrain: true).track == false)
                precondition(TrainAutoRecordOptions.restored(mode.rawValue, consent: true, hasTrain: false).stations == false)
            }
        }
        precondition(TrainAutoRecordOptions.restored(nil, consent: true, hasTrain: true).rawValue == 3)
        precondition(TrainAutoRecordOptions.restored(nil, consent: true, hasTrain: false).rawValue == 1)
        precondition(TrainAutoRecordOptions.restored(nil, consent: false, hasTrain: true).rawValue == 2)
        typealias O = TrainAutoRecordOptions
        let both = O(track: true, stations: true)
        let stations = O(track: false, stations: true)
        precondition(O.firstRun == both)
        precondition(O.firstRun.canStart)
        precondition(O.quickAction(saved: O.firstRun, consent: false, starting: false, running: false, otherTrain: false) == .needsTrackConsent)
        precondition(O(savedValue: nil) == nil)
        precondition(O(savedValue: 0) == nil)
        precondition(O(savedValue: 7) == nil)
        precondition(O(savedValue: both.rawValue) == both)
        precondition(O.quickAction(saved: nil, consent: false, starting: false, running: false, otherTrain: false) == .setup)
        precondition(O.quickAction(saved: both, consent: true, starting: false, running: false, otherTrain: false) == .start)
        precondition(O.quickAction(saved: stations, consent: false, starting: false, running: false, otherTrain: false) == .start)
        precondition(O.quickAction(saved: both, consent: false, starting: false, running: false, otherTrain: false) == .needsTrackConsent)
        precondition(O.quickAction(saved: both, consent: false, starting: false, running: true, otherTrain: false) == .stop)
        precondition(O.quickAction(saved: both, consent: true, starting: true, running: false, otherTrain: false) == .stop)
        precondition(O.quickAction(saved: both, consent: true, starting: false, running: true, otherTrain: true) == .switchTrain)
        print("Autorecord options, session restoration and quick-start checks passed")
    }
}
