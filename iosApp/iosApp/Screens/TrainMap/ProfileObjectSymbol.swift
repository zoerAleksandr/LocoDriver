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
        guard showsDesignation, !name.isEmpty, name != object.kind.title else { return nil }
        if object.kind == .neutralSection, ["нв", "нейтр. вставка", "нейтральная вставка"].contains(name.lowercased()) { return nil }
        return name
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
        case .ktsm, .neutralSection: return DSColor.text.opacity(0.55)
        }
    }

    var markerSize: CGSize {
        switch object.kind {
        case .signal:
            return CGSize(width: designation.map { min(63, max(16, 8 + CGFloat($0.count) * 5.2)) } ?? 18,
                          height: designation == nil ? 15 : Self.labeledSignalHeight)
        case .crossing:
            return CGSize(width: 23 * 192 / 169, height: 23)
        case .ktsm, .neutralSection:
            return CGSize(width: designation.map { min(63, max(referenceWidth, 4 + CGFloat($0.count) * 4.7)) } ?? referenceWidth,
                          height: designation == nil ? 17 : 29)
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
            case .ktsm, .neutralSection: referenceSign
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

    private var referenceWidth: CGFloat { object.kind == .ktsm ? 33 : 29 }

    // Informational markers, deliberately distinct from red operational warning signs.
    private var referenceSign: some View {
        VStack(spacing: 1) {
            if object.kind == .neutralSection {
                Self.neutralSectionGlyph
            } else {
                let frame = RoundedRectangle(cornerRadius: 3)
                Text("КТСМ")
                    .font(.system(size: 9, weight: .semibold))
                    .foregroundStyle(DSColor.text)
                    .frame(width: referenceWidth, height: 17)
                    .background(DSColor.surface, in: frame)
                    .overlay(frame.strokeBorder(DSColor.text.opacity(0.65), lineWidth: 1))
            }
            if let designation {
                Text(designation)
                    .font(.system(size: 8, weight: .medium))
                    .foregroundStyle(DSColor.text)
                    .lineLimit(1)
                    .padding(.horizontal, 2)
                    .background(DSColor.surface, in: RoundedRectangle(cornerRadius: 2))
            }
        }
        .accessibilityLabel(object.kind.title)
    }

    // The neutral-section symbol in the Abdulino regime-chart legend (sheet 7).
    // This is a map landmark, not the trackside «Отключить ток» signal.
    static var neutralSectionGlyph: some View {
        Canvas { context, size in
            let ink = Color(red: 0, green: 132.0 / 255, blue: 196.0 / 255)
            let u = size.width / 18
            let point: (CGFloat, CGFloat) -> CGPoint = { CGPoint(x: $0 * u, y: $1 * u) }
            let rect: (CGFloat, CGFloat, CGFloat, CGFloat) -> CGRect = {
                CGRect(x: $0 * u, y: $1 * u, width: $2 * u, height: $3 * u)
            }
            var diamond = Path()
            diamond.move(to: point(9, 0.9))
            diamond.addLine(to: point(17.1, 9))
            diamond.addLine(to: point(9, 17.1))
            diamond.addLine(to: point(0.9, 9))
            diamond.closeSubpath()
            context.fill(diamond, with: .color(ink))
            context.stroke(diamond, with: .color(ink), style: StrokeStyle(lineWidth: 1.15 * u, lineJoin: .round))
            context.fill(Path(rect(5.5, 6, 2, 2)), with: .color(.white))
            context.fill(Path(rect(10.5, 6, 2, 2)), with: .color(.white))
            context.fill(Path(rect(5.4, 10.1, 7.2, 2.2)), with: .color(.white))
        }
        .frame(width: 17, height: 17)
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
