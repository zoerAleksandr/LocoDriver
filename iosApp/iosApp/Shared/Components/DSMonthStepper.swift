import SwiftUI

/// Calendar-style previous/next navigation, shared by Calendar, the schedule preview and Home.
struct DSMonthStepper: View {
    let title: String
    var isEnabled: Bool = true
    var canGoPrevious = true
    var canGoNext = true
    var onSelectMonth: (() -> Void)? = nil
    let onShift: (Int) -> Void

    var body: some View {
        HStack(spacing: DSSpacing.sm) {
            arrow("chevron.backward", label: "Предыдущий месяц", id: "month.previous", delta: -1,
                  enabled: isEnabled && canGoPrevious)
            if let onSelectMonth {
                Button(action: onSelectMonth) {
                    monthTitle.frame(minHeight: 44).contentShape(Rectangle())
                }
                .buttonStyle(DSPressableStyle())
                .accessibilityHint("Выбрать месяц и год")
                .accessibilityIdentifier("month.title")
            } else {
                monthTitle
                    .accessibilityAddTraits(.isHeader)
                    .accessibilityIdentifier("month.title")
            }
            arrow("chevron.forward", label: "Следующий месяц", id: "month.next", delta: 1,
                  enabled: isEnabled && canGoNext)
        }
    }

    private var monthTitle: some View {
        Text(title)
            .font(.headline)
            .foregroundColor(DSColor.text)
            .multilineTextAlignment(.center)
            .lineLimit(2)
            .minimumScaleFactor(0.8)
            .frame(maxWidth: .infinity)
    }

    private func arrow(_ icon: String, label: String, id: String, delta: Int, enabled: Bool) -> some View {
        Button {
            onShift(delta)
        } label: {
            Image(systemName: icon)
                .font(.system(size: 16, weight: .semibold))
                .foregroundColor(enabled ? DSColor.accent : DSColor.textFaint)
                .frame(width: 44, height: 44)
                .contentShape(Rectangle())
        }
        .buttonStyle(DSPressableStyle())
        .disabled(!enabled)
        .accessibilityLabel(Text(label))
        .accessibilityIdentifier(id)
    }
}
