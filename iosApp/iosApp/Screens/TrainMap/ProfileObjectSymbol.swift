import SwiftUI
import UIKit

/// The Android profile legend, drawn as native vector symbols.
struct ProfileObjectSymbol: View {
    let object: TrainTrackProfile.TrackObject
    let reversed: Bool
    var showsDesignation = true
    static let labeledSignalHeight: CGFloat = 28

    private var designation: String? {
        let name = object.name.trimmingCharacters(in: .whitespacesAndNewlines)
        return !showsDesignation || name.isEmpty || name == object.kind.title ? nil : name
    }

    private var facesAway: Bool {
        guard let direction = object.direction, direction != 0 else { return false }
        return direction != (reversed ? -1 : 1)
    }

    private var oddSignal: Bool {
        guard let track = object.track?.uppercased() else { return false }
        return track == "O" || track == "Н" || track == "ODD"
    }

    private var signalInk: Color { oddSignal ? DSColor.text : DSColor.accent }
    private var signalLabelInk: Color { oddSignal ? DSColor.surface : .white }
    private static let signRed = Color(red: 0.83, green: 0.10, blue: 0.13)

    var stemInk: Color {
        switch object.kind {
        case .signal: return signalInk.opacity(0.65)
        case .crossing: return DSColor.text.opacity(0.55)
        case .brakeTest: return Self.signRed.opacity(0.75)
        }
    }

    var markerSize: CGSize {
        switch object.kind {
        case .signal:
            return CGSize(width: designation.map { min(63, max(16, 8 + CGFloat($0.count) * 5.2)) } ?? 18,
                          height: designation == nil ? 15 : Self.labeledSignalHeight)
        case .crossing:
            return CGSize(width: 23 * 192 / 169, height: 23)
        case .brakeTest:
            return CGSize(width: designation.map { min(63, max(23, 4 + CGFloat($0.count) * 4.7)) } ?? 23,
                          height: designation == nil ? 22 : 34)
        }
    }

    var body: some View {
        Group {
            switch object.kind {
            case .signal: signal
            case .crossing: Self.crossingGlyph
            case .brakeTest: brakeTest
            }
        }
        .frame(width: markerSize.width, height: markerSize.height)
    }

    private var signal: some View {
        VStack(spacing: 2) {
            Circle()
                .fill(facesAway ? DSColor.surface : signalInk)
                .overlay {
                    if facesAway { Circle().strokeBorder(signalInk, lineWidth: 1.2) }
                }
                .frame(width: 14, height: 14)
            if let designation {
                let plate = RoundedRectangle(cornerRadius: 2.5)
                Text(designation)
                    .font(.system(size: 9, weight: .semibold, design: .monospaced))
                    .foregroundStyle(facesAway ? signalInk : signalLabelInk)
                    .lineLimit(1)
                    .padding(.horizontal, 3)
                    .frame(height: 12)
                    .background(facesAway ? DSColor.surface : signalInk, in: plate)
                    .overlay {
                        if facesAway { plate.strokeBorder(signalInk, lineWidth: 1) }
                    }
            }
        }
    }

    static var crossingGlyph: some View {
        // Use the exact full-color Android drawable in both the plot and settings.
        Group {
            if let artwork = UIImage(named: "ProfileLevelCrossing") {
                Image(uiImage: artwork)
                    .renderingMode(.original)
                    .resizable()
                    .interpolation(.high)
                    .scaledToFit()
            }
        }
    }

    static var brakeTestGlyph: some View {
        Text("НТ")
            .font(.system(size: 11, weight: .bold, design: .monospaced))
            .foregroundStyle(signRed)
            .frame(width: 21, height: 21)
            .background(.white, in: Rectangle())
            .overlay(Rectangle().strokeBorder(signRed, lineWidth: 1.5))
    }

    private var brakeTest: some View {
        VStack(spacing: 1) {
            Self.brakeTestGlyph
            if let designation {
                Text(designation)
                    .font(.system(size: 8, weight: .medium))
                    .foregroundStyle(DSColor.text)
                    .lineLimit(1)
                    .padding(.horizontal, 2)
                    .background(DSColor.surface, in: RoundedRectangle(cornerRadius: 2))
            }
        }
    }
}
