import SwiftUI
import UIKit

private struct DSSwipeToDelete: ViewModifier {
    let id: String
    @Binding var openId: String?
    let width: CGFloat
    let cornerRadius: CGFloat
    let enabled: Bool
    let label: String
    let action: () -> Void

    @State private var drag: CGFloat = 0

    private let animation = Animation.easeOut(duration: 0.22)
    private var isOpen: Bool { openId == id }
    private var anchor: CGFloat { isOpen ? -width : 0 }
    private var offset: CGFloat { max(-width, min(0, anchor + drag)) }

    @ViewBuilder
    func body(content: Content) -> some View {
        if enabled {
            content
                .accessibilityHidden(isOpen)
                .overlay {
                    if isOpen {
                        Color.clear
                            .contentShape(Rectangle())
                            .onTapGesture { withAnimation(animation) { openId = nil } }
                    }
                }
                .offset(x: offset)
                .background(alignment: .trailing) {
                    Button {
                        withAnimation(animation) { openId = nil }
                        action()
                    } label: {
                        DSIcon.trash.image
                            .font(.system(size: 18, weight: .semibold))
                            .foregroundColor(DSColor.accentInk)
                            .frame(width: width)
                            .frame(maxHeight: .infinity)
                            .background(DSColor.danger)
                    }
                    .buttonStyle(.plain)
                    .accessibilityLabel(Text(label))
                    .accessibilityHidden(!isOpen)
                    .allowsHitTesting(isOpen && drag == 0)
                    .mask(DSSwipeRevealMask(revealedWidth: -offset, edge: .trailing, radius: max(8, cornerRadius)))
                }
                .background {
                    DSHorizontalPan(
                        onChanged: { drag = $0 },
                        onEnded: { translation in
                            let shouldOpen = anchor + translation < -width / 2
                            withAnimation(animation) {
                                drag = 0
                                if shouldOpen {
                                    openId = id
                                } else if isOpen {
                                    openId = nil
                                }
                            }
                        },
                        onCancelled: { withAnimation(animation) { drag = 0 } }
                    )
                }
                .clipShape(RoundedRectangle(cornerRadius: cornerRadius, style: .continuous))
                .contentShape(Rectangle())
        } else {
            content
        }
    }
}

extension View {
    func dsSwipeToDelete(
        id: String, openId: Binding<String?>, width: CGFloat = 88,
        cornerRadius: CGFloat = 0, enabled: Bool = true, label: String,
        action: @escaping () -> Void
    ) -> some View {
        modifier(DSSwipeToDelete(
            id: id, openId: openId, width: width, cornerRadius: cornerRadius,
            enabled: enabled, label: label, action: action
        ))
    }
}

/// Draw only the portion uncovered by the moving card, including during animations.
struct DSSwipeRevealMask: Shape {
    var revealedWidth: CGFloat
    let edge: HorizontalEdge
    let radius: CGFloat

    var animatableData: CGFloat {
        get { revealedWidth }
        set { revealedWidth = newValue }
    }

    func path(in rect: CGRect) -> Path {
        let width = min(max(revealedWidth, 0), rect.width)
        guard width > 0 else { return Path() }
        let x = edge == .trailing ? rect.maxX - width : rect.minX
        let strip = CGRect(x: x, y: rect.minY, width: width, height: rect.height)
        return RoundedRectangle(cornerRadius: radius, style: .continuous).path(in: strip)
    }
}

/// A directional pan at fixed row bounds. Vertical gestures belong to the scroll view.
struct DSHorizontalPan: UIViewRepresentable {
    let onChanged: (CGFloat) -> Void
    let onEnded: (CGFloat) -> Void
    let onCancelled: () -> Void

    func makeCoordinator() -> Coordinator { Coordinator(self) }

    func makeUIView(context: Context) -> HostView {
        let view = HostView()
        view.isUserInteractionEnabled = false
        view.coordinator = context.coordinator
        context.coordinator.view = view
        return view
    }

    func updateUIView(_ uiView: HostView, context: Context) {
        context.coordinator.parent = self
    }

    static func dismantleUIView(_ uiView: HostView, coordinator: Coordinator) {
        coordinator.detach()
    }

    final class HostView: UIView {
        weak var coordinator: Coordinator?

        override func didMoveToWindow() {
            super.didMoveToWindow()
            coordinator?.attach(to: window)
        }
    }

    final class Coordinator: NSObject, UIGestureRecognizerDelegate {
        var parent: DSHorizontalPan
        weak var view: UIView?
        private var pan: UIPanGestureRecognizer?
        private weak var lockedScrollPan: UIPanGestureRecognizer?

        init(_ parent: DSHorizontalPan) { self.parent = parent }

        func attach(to window: UIWindow?) {
            detach()
            guard let window else { return }
            let recognizer = UIPanGestureRecognizer(target: self, action: #selector(handle(_:)))
            recognizer.delegate = self
            recognizer.maximumNumberOfTouches = 1
            recognizer.cancelsTouchesInView = false
            window.addGestureRecognizer(recognizer)
            pan = recognizer
        }

        func detach() {
            unlockScroll()
            if let pan { pan.view?.removeGestureRecognizer(pan) }
            pan = nil
        }

        private func enclosingScroll() -> UIScrollView? {
            var ancestor = view?.superview
            while let current = ancestor {
                if let scroll = current as? UIScrollView { return scroll }
                ancestor = current.superview
            }
            return nil
        }

        func gestureRecognizer(_ gestureRecognizer: UIGestureRecognizer, shouldReceive touch: UITouch) -> Bool {
            guard let view, view.bounds.contains(touch.location(in: view)) else { return false }
            if let scroll = enclosingScroll() {
                guard scroll.bounds.contains(touch.location(in: scroll)),
                      touch.view?.isDescendant(of: scroll) == true else { return false }
            }
            return true
        }

        func gestureRecognizerShouldBegin(_ gestureRecognizer: UIGestureRecognizer) -> Bool {
            guard let pan = gestureRecognizer as? UIPanGestureRecognizer else { return false }
            let velocity = pan.velocity(in: pan.view)
            return abs(velocity.x) > abs(velocity.y) * 1.5
        }

        func gestureRecognizer(
            _ gestureRecognizer: UIGestureRecognizer,
            shouldRecognizeSimultaneouslyWith other: UIGestureRecognizer
        ) -> Bool { true }

        private func unlockScroll() {
            lockedScrollPan?.isEnabled = true
            lockedScrollPan = nil
        }

        @objc private func handle(_ pan: UIPanGestureRecognizer) {
            let translation = pan.translation(in: pan.view).x
            switch pan.state {
            case .began:
                if let scrollPan = enclosingScroll()?.panGestureRecognizer, scrollPan.isEnabled {
                    lockedScrollPan = scrollPan
                    scrollPan.isEnabled = false
                }
                parent.onChanged(translation)
            case .changed:
                parent.onChanged(translation)
            case .ended:
                unlockScroll()
                parent.onEnded(translation)
            case .cancelled, .failed:
                unlockScroll()
                parent.onCancelled()
            default:
                break
            }
        }
    }
}
