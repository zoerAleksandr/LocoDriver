import Foundation
import CoreGraphics

// Run with iosApp/Tests/run-composite-profile-checks.sh.
@main
enum CompositeProfileChecks {
    static func main() {
        let east = owner(id: "11111111-1111-1111-1111-111111111111", start: 60, sense: 1)
        let west = owner(id: "22222222-2222-2222-2222-222222222222", start: 60.018, sense: -1)
        let a = segment(east, 0, 0.9, 0)
        let b = segment(west, 0.9, 0, 0.9)
        let axis = ProfileGPSAxis(composite: [a, b])
        func position(_ lat: Double, _ lon: Double = 30, _ accuracy: Double = 4) -> Double? {
            axis?.position(latitude: lat, longitude: lon, accuracy: accuracy)
        }
        check(position(60.0045), near: 0.5)  // First owner, forward
        check(position(60.0135), near: 1.3)  // Second owner, reverse and offset
        precondition(position(60.009) == nil) // Unsurveyed space between the clipped ends
        precondition(position(60.0045, 30.001) == nil) // Off axis
        precondition(position(60.0045, 30, 60) == nil) // Weak GPS

        let repeatAxis = ProfileGPSAxis(composite: [segment(east, 0.0, 1, 0), segment(east, 1, 0, 1)])
        precondition(repeatAxis?.position(latitude: 60.0045, longitude: 30, accuracy: 5) == nil)
        let gapOwner = owner(id: east.id, start: 60, sense: 1, sampled: false)
        let gap = ProfileGPSAxis(composite: [segment(gapOwner, 0.45, 0.55, 0)])
        precondition(gap?.position(latitude: 60.0045, longitude: 30, accuracy: 5) == nil)

        var shoulder = TrainTrackProfile(id: "virtual:test", section: "Тест", lengthKm: 1.8,
                                        runs: [], gaps: [], stations: [], isCompositePreview: true)
        shoulder.compositeSegments = [a, b]
        func limit(_ owner: TrainTrackProfile, _ from: Double, _ to: Double,
                   track: String = "2", version: Int = 6) -> TrainTrackProfile.TemporarySpeedLimit {
            .init(sectionID: owner.id, sectionVersion: version, track: track, fromKm: from, toKm: to,
                  speedKmh: 40, direction: .decreasingAxis)
        }
        let projected = ProfileCompositeWarningProjection.projectCompositeLimit(limit(west, 0.35, 0.75), profile: shoulder)
        precondition(projected.count == 1)
        check(projected.first?.fromKm, near: 1.05)
        check(projected.first?.toKm, near: 1.45)
        precondition(projected.first?.direction.applies(reversed: false) == true)
        let clipped = ProfileCompositeWarningProjection.projectCompositeLimit(limit(west, 0.60, 0.98), profile: shoulder)
        precondition(clipped.first?.hasLowerEntry == false && clipped.first?.hasUpperEntry == true)
        precondition(ProfileCompositeWarningProjection.projectCompositeLimit(limit(west, 0.35, 0.75, track: "3"), profile: shoulder).isEmpty)
        precondition(ProfileCompositeWarningProjection.projectCompositeLimit(limit(west, 0.35, 0.75, version: 5), profile: shoulder).isEmpty)
        precondition(ProfileCompositeWarningProjection.projectCompositeLimit(limit(west, 0.35, 0.75, track: ""), profile: shoulder).isEmpty)
        // The second owner is traversed in reverse; its warning is already ahead before the seam.
        let connected = owner(id: west.id, start: 60.018, sense: -1, labels: ["7"])
        var audioShoulder = TrainTrackProfile(id: "virtual:voice", section: "Два участка", lengthKm: 2,
                                             runs: [], gaps: [], stations: [], isCompositePreview: true)
        audioShoulder.compositeSegments = [segment(east, 0, 1, 0), segment(connected, 1, 0.6, 1),
                                            segment(connected, 0.6, 0, 1.4)]
        let projectedVoice = ProfileCompositeWarningProjection.projectCompositeLimit(
            limit(connected, 0.40, 0.80, track: "7"), profile: audioShoulder)
        precondition(projectedVoice.count == 1 && projectedVoice[0].hasLowerEntry && projectedVoice[0].hasUpperEntry)
        let coverage = CompositeDU61Voice(profile: audioShoulder)
        precondition(coverage.continuous(from: 0.95, to: 1.05, reversed: false))
        for km in [0.95, 1.05] {
            let result = coverage.warnings(projectedVoice, at: km, reversed: false, leadMeters: 500, now: .now)
            precondition(result.count == 1)
            check(result[0].fromKm, near: 1.20)
        }
        precondition(coverage.warnings(projectedVoice, at: 0.95, reversed: true, leadMeters: 500, now: .now).isEmpty)
        let invalid = CompositeDU61Voice(profile: shoulder)
        precondition(!invalid.continuous(from: 0.8, to: 1, reversed: false))
        precondition(invalid.warnings(projected, at: 0.8, reversed: false, leadMeters: 500, now: .now).isEmpty)
        let parallel = owner(id: east.id, start: 60, sense: 1, labels: ["1", "2"])
        audioShoulder.compositeSegments[0] = segment(parallel, 0, 1, 0)
        let ambiguous = CompositeDU61Voice(profile: audioShoulder)
        precondition(!ambiguous.hasTrack(at: 0.95, reversed: false))
        precondition(ambiguous.warnings(projectedVoice, at: 0.95, reversed: false, leadMeters: 500, now: .now).isEmpty)
        check(ambiguous.warnings(projectedVoice, at: 1.05, reversed: false, leadMeters: 500, now: .now).first?.fromKm, near: 1.20)
        let plot = CGRect(x: 0, y: 0, width: 400, height: 190)
        let size = CGSize(width: 32, height: 17)
        let mark = TrainTrackProfile.TrackObject(id: 1, kind: .ktsm, km: 0.4,
            name: "КТСМ", track: nil, direction: 1, trackLabel: "2")
        precondition(east.reading(at: mark.km, reversed: false) == nil)
        precondition(east.showsReference(mark, reversed: false, manualTrack: "2"))
        precondition(!east.showsReference(mark, reversed: true, manualTrack: "2"))
        precondition(!east.showsReference(mark, reversed: false, manualTrack: nil))
        precondition(!east.showsReference(mark, reversed: false, manualTrack: "1"))
        let gapBand = ProfileReferenceMarkerGeometry.box(centerX: 100, lineY: nil, size: size, plot: plot,
            stem: 6, referenceBandInset: 52, allowsReferenceBand: true)
        precondition(gapBand == CGRect(x: 84, y: 116, width: 32, height: 17))
        precondition(ProfileReferenceMarkerGeometry.box(centerX: 100, lineY: nil, size: size, plot: plot,
            stem: 6, referenceBandInset: 52, allowsReferenceBand: false) == nil)
        precondition(ProfileReferenceMarkerGeometry.box(centerX: 100, lineY: 94, size: size, plot: plot,
            stem: 6, referenceBandInset: 52, allowsReferenceBand: false) == CGRect(x: 84, y: 71, width: 32, height: 17))
        precondition(ProfileReferenceMarkerGeometry.box(centerX: 5, lineY: nil, size: size, plot: plot,
            stem: 6, referenceBandInset: 52, allowsReferenceBand: true) == nil)
        print("Проверки составной GPS-оси, ДУ‑61, голосового допуска и справочных знаков пройдены.")
    }

    private static func check(_ actual: Double?, near expected: Double) {
        precondition(actual.map { abs($0 - expected) < 0.00001 } == true,
                     "Expected \(expected), got \(String(describing: actual))")
    }

    private static func owner(id: String, start: Double, sense: Double, sampled: Bool = true, labels: [String] = ["2"]) -> TrainTrackProfile {
        let steps = sampled ? Array(0...10) : [0, 10]
        let points = steps.map { n in
            ProfileGPSAxis.Point(km: Double(n) / 10, lat: start + Double(n) * 0.0009 * sense, lon: 30)
        }
        let metadata = TrainTrackProfile.ServerMetadata(version: 6, axisHash: "fixture", profileSource: nil,
            sourceAlternatives: [:], mileage: [], gpsAxis: ProfileGPSAxis(points: points, length: 1),
            permanentSpeedTrackRanges: [.init(fromKm: 0, toKm: 1, labels: labels)])
        return .init(id: id, section: id, lengthKm: 1, runs: [], gaps: [], stations: [], server: metadata)
    }

    private static func segment(_ owner: TrainTrackProfile, _ a: Double, _ b: Double, _ start: Double) -> TrainTrackProfile.CompositeSegment {
        .init(owner: owner, ownerStartKm: a, ownerEndKm: b, startKm: start)
    }
}
