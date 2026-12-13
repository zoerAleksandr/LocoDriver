import CoreGraphics


/// A no-grade marker stays on the mileage axis, in a bottom band with no stem.
enum ProfileReferenceMarkerGeometry {
    static func box(centerX: CGFloat, lineY: CGFloat?, size: CGSize, plot: CGRect,
                    stem: CGFloat, referenceBandInset: CGFloat, allowsReferenceBand: Bool) -> CGRect? {
        let bottom: CGFloat
        if let lineY { bottom = lineY - stem }
        else if allowsReferenceBand { bottom = plot.maxY - referenceBandInset - 5 }
        else { return nil }
        let box = CGRect(x: centerX - size.width / 2, y: bottom - size.height,
                         width: size.width, height: size.height)
        // Never shift a clipped marker away from its correct mileage.
        return plot.insetBy(dx: 1, dy: 1).contains(box) ? box : nil
    }
}
