import SwiftUI

/// Calendar-style previous/next navigation, shared by Calendar and schedule preview.
struct DSMonthStepper: View {
    let title: String
    var isEnabled: Bool = true
    let onShift: (Int) -> Void

    var body: some View {
        HStack(spacing: DSSpacing.sm) {
            arrow("chevron.backward", label: "Предыдущий месяц", id: "month.previous", delta: -1)
            Text(title)
                .font(.headline)
                .foregroundColor(DSColor.text)
                .multilineTextAlignment(.center)
                .lineLimit(2)
                .minimumScaleFactor(0.8)
                .frame(maxWidth: .infinity)
                .accessibilityAddTraits(.isHeader)
                .accessibilityIdentifier("month.title")
            arrow("chevron.forward", label: "Следующий месяц", id: "month.next", delta: 1)
        }
    }

    private func arrow(_ icon: String, label: String, id: String, delta: Int) -> some View {
        Button {
            onShift(delta)
        } label: {
            Image(systemName: icon)
                .font(.system(size: 16, weight: .semibold))
                .foregroundColor(isEnabled ? DSColor.accent : DSColor.textFaint)
                .frame(width: 44, height: 44)
                .contentShape(Rectangle())
        }
        .buttonStyle(DSPressableStyle())
        .disabled(!isEnabled)
        .accessibilityLabel(Text(label))
        .accessibilityIdentifier(id)
    }
}
