import ComposeApp
import MapLibre
import SwiftUI

struct TrainMapCameraCommand {
    enum Action {
        case fit
        case zoom(Double)
        case locate(TrainMapLocationFix)
    }

    let id = UUID()
    let action: Action
}

struct TrainMapPlanningPin: Equatable {
    let name: String
    let latitude: Double
    let longitude: Double
    var isGoal = false
    var details: String? = nil
}

/// Railway styles used by Android, with an on-device canvas if neither responds.
/// Switching styles never discards the selected train or its locally loaded track.
struct TrainTrackMap: UIViewRepresentable {
    let lines: [IosTrainMapTrack]
    let presentedID: String?
    let cameraCommand: TrainMapCameraCommand?
    let userLocation: TrainMapLocationFix?
    var plannedLine: [IosTrainMapCoordinate] = []
    var plannedPins: [TrainMapPlanningPin] = []
    var choosingTarget = false
    var onMapTap: ((Double, Double) -> Void)? = nil
    let onBasemapLoaded: (Bool) -> Void

    func makeCoordinator() -> Coordinator { Coordinator() }

    func makeUIView(context: Context) -> UIView {
        let view = UIView()
        view.backgroundColor = UIColor(red: 0.95, green: 0.96, blue: 0.96, alpha: 1)
        context.coordinator.start(in: view, onBasemapLoaded: onBasemapLoaded)
        return view
    }

    func updateUIView(_ uiView: UIView, context: Context) {
        context.coordinator.update(lines: lines, id: presentedID,
                                   cameraCommand: cameraCommand, userLocation: userLocation, plannedLine: plannedLine,
                                   plannedPins: plannedPins, choosingTarget: choosingTarget, onMapTap: onMapTap)
    }

    static func dismantleUIView(_ uiView: UIView, coordinator: Coordinator) {
        coordinator.stop()
    }

    @MainActor
    final class Coordinator: NSObject, @preconcurrency MLNMapViewDelegate {
        private weak var container: UIView?
        private var map: MLNMapView?
        private var timeout: Task<Void, Never>?
        private var styleIndex = 0
        private var loaded = false
        private var isOffline = false
        private var onBasemapLoaded: ((Bool) -> Void)?
        private var lines: [IosTrainMapTrack] = []
        private var trainID: String?
        private var handledCameraID: UUID?
        private var manualCamera = false
        private var mostRecentTrainID: String?
        private var userLocation: TrainMapLocationFix?
        private var locationPin: MLNPointAnnotation?
        private var pins: [MLNPointAnnotation] = []
        private var planPins: [MLNPointAnnotation] = []
        private var plannedLine: [IosTrainMapCoordinate] = []
        private var plannedPins: [TrainMapPlanningPin] = []
        private var choosingTarget = false
        private var onMapTap: ((Double, Double) -> Void)?
        private weak var targetTap: UITapGestureRecognizer?
        private let planSourceID = "locodriver-planned-leg"

        @objc private func handleTargetTap(_ gesture: UITapGestureRecognizer) {
            guard gesture.state == .ended, let map else { return }
            let point = map.convert(gesture.location(in: map), toCoordinateFrom: map)
            onMapTap?(point.latitude, point.longitude)
        }

        private let routeSourceID = "locodriver-local-track"
        private let outlineLayerID = "locodriver-local-track-outline"
        private let colorLayerID = "locodriver-local-track-color"
        private let trackColors = [0x2E7D32, 0xF9A825, 0xEF6C00, 0xD32F2F, 0x78909C]
        private let startCoordinate = CLLocationCoordinate2D(latitude: 55.7558, longitude: 37.6176)

        private var styleURLs: [URL] {
            var urls = [
                URL(string: "https://app.locodriver.ru/tiles/styles/liberty")!,
                URL(string: "https://tiles.openfreemap.org/styles/liberty")!
            ]
            if let offline = Bundle.main.url(forResource: "TrainMapOffline", withExtension: "json") {
                urls.append(offline)
            }
            #if DEBUG
            if ProcessInfo.processInfo.arguments.contains("-trainMapForceOffline") {
                urls[0] = URL(string: "http://127.0.0.1:1/unreachable-primary.json")!
                urls[1] = URL(string: "http://127.0.0.1:1/unreachable-backup.json")!
            } else if ProcessInfo.processInfo.arguments.contains("-trainMapForceFallback") {
                urls[0] = URL(string: "http://127.0.0.1:1/unreachable-style.json")!
            }
            #endif
            return urls
        }

        func start(in container: UIView, onBasemapLoaded: @escaping (Bool) -> Void) {
            self.container = container
            self.onBasemapLoaded = onBasemapLoaded
            openNext()
        }

        func stop() {
            timeout?.cancel()
            timeout = nil
            map?.delegate = nil
            map = nil
            container = nil
            onBasemapLoaded = nil
        }

        private func openNext() {
            guard let container, styleIndex < styleURLs.count else { return }
            timeout?.cancel()
            loaded = false
            pins = []
            locationPin = nil
            let url = styleURLs[styleIndex]
            isOffline = url.isFileURL
            styleIndex += 1
            let previous = map
            let view = MLNMapView(frame: container.bounds, styleURL: url)
            view.autoresizingMask = [.flexibleWidth, .flexibleHeight]
            view.overrideUserInterfaceStyle = .light
            view.backgroundColor = container.backgroundColor
            view.isPitchEnabled = false
            view.delegate = self
            if manualCamera, let previous {
                view.setCenter(previous.centerCoordinate, zoomLevel: previous.zoomLevel, animated: false)
            } else {
                view.setCenter(startCoordinate, zoomLevel: 11, animated: false)
            }
            let tap = UITapGestureRecognizer(target: self, action: #selector(handleTargetTap(_:)))
            tap.isEnabled = onMapTap != nil
            view.addGestureRecognizer(tap)
            targetTap = tap
            map = view
            container.addSubview(view)
            previous?.delegate = nil
            previous?.removeFromSuperview()
            if styleIndex < styleURLs.count {
                timeout = Task { [weak self, weak view] in
                    try? await Task.sleep(nanoseconds: 10_000_000_000)
                    guard !Task.isCancelled, let self, self.map === view, !self.loaded else { return }
                    self.openNext()
                }
            }
        }

        func update(lines: [IosTrainMapTrack], id: String?, cameraCommand: TrainMapCameraCommand?,
                    userLocation: TrainMapLocationFix?, plannedLine: [IosTrainMapCoordinate],
                    plannedPins: [TrainMapPlanningPin], choosingTarget: Bool,
                    onMapTap: ((Double, Double) -> Void)?) {
            let planChanged = self.plannedLine != plannedLine || self.plannedPins != plannedPins
            self.plannedLine = plannedLine
            self.plannedPins = plannedPins
            self.choosingTarget = choosingTarget
            self.onMapTap = onMapTap
            targetTap?.isEnabled = onMapTap != nil
            let changed = self.lines != lines || trainID != id
            let locationChanged = self.userLocation != userLocation
            if let id {
                if let previous = mostRecentTrainID, previous != id { manualCamera = false }
                mostRecentTrainID = id
            }
            self.lines = lines
            trainID = id
            self.userLocation = userLocation
            guard let map else { return }
            if loaded {
                if planChanged { renderPlan(in: map) }
                if changed { render(in: map) }
                if locationChanged { renderUserLocation(in: map) }
            }
            if let cameraCommand, cameraCommand.id != handledCameraID {
                handledCameraID = cameraCommand.id
                apply(cameraCommand.action, in: map)
            } else if (changed || planChanged) && loaded && !manualCamera {
                fit(map, animated: true)
            }
        }

        private func apply(_ action: TrainMapCameraCommand.Action, in map: MLNMapView) {
            switch action {
            case .fit:
                manualCamera = false
                if loaded { fit(map, animated: true) }
            case .zoom(let step):
                manualCamera = true
                let target = min(map.maximumZoomLevel, max(map.minimumZoomLevel, map.zoomLevel + step))
                map.setZoomLevel(target, animated: true)
            case .locate(let fix):
                manualCamera = true
                let zoom = min(map.maximumZoomLevel, max(map.minimumZoomLevel, fix.zoom))
                map.setCenter(fix.coordinate, zoomLevel: zoom, animated: true)
            }
        }

        private func renderUserLocation(in map: MLNMapView) {
            if let locationPin { map.removeAnnotation(locationPin) }
            locationPin = nil
            guard let userLocation else { return }
            let annotation = MLNPointAnnotation()
            annotation.coordinate = userLocation.coordinate
            annotation.title = "Моё местоположение"
            locationPin = annotation
            map.addAnnotation(annotation)
        }

        func mapView(_ mapView: MLNMapView, didFinishLoading style: MLNStyle) {
            guard mapView === map else { return }
            timeout?.cancel()
            timeout = nil
            loaded = true
            renderPlan(in: mapView)
            render(in: mapView)
            renderUserLocation(in: mapView)
            if !manualCamera { fit(mapView, animated: false) }
            onBasemapLoaded?(isOffline)
        }

        func mapViewDidFailLoadingMap(_ mapView: MLNMapView, withError error: any Error) {
            guard mapView === map, !loaded else { return }
            openNext()
        }

        private func render(in map: MLNMapView) {
            guard let style = map.style else { return }
            var features: [MLNPolylineFeature] = []
            var first: CLLocationCoordinate2D?
            var last: CLLocationCoordinate2D?
            for line in lines {
                let coordinates = line.coordinates.map {
                    CLLocationCoordinate2D(latitude: $0.latitude, longitude: $0.longitude)
                }
                guard let start = coordinates.first, let end = coordinates.last else { continue }
                if first == nil { first = start }
                last = end
                guard coordinates.count > 1 else { continue }
                let feature = MLNPolylineFeature(coordinates: coordinates, count: UInt(coordinates.count))
                feature.attributes = ["speedRGB": line.rgb]
                features.append(feature)
            }

            let shape = MLNShapeCollectionFeature(shapes: features)
            if let source = style.source(withIdentifier: routeSourceID) as? MLNShapeSource {
                source.shape = shape
            } else {
                let source = MLNShapeSource(identifier: routeSourceID, shape: shape, options: nil)
                style.addSource(source)
                let outline = trackLayer(id: outlineLayerID, source: source, width: 8)
                outline.lineColor = NSExpression(forConstantValue: UIColor.white)
                style.addLayer(outline)
                for rgb in trackColors {
                    let colors = trackLayer(id: "\(colorLayerID)-\(rgb)", source: source, width: 5)
                    colors.predicate = NSPredicate(format: "speedRGB == %@", NSNumber(value: rgb))
                    let color = UIColor(
                        red: CGFloat((rgb >> 16) & 255) / 255,
                        green: CGFloat((rgb >> 8) & 255) / 255,
                        blue: CGFloat(rgb & 255) / 255,
                        alpha: 1
                    )
                    colors.lineColor = NSExpression(forConstantValue: color)
                    style.addLayer(colors)
                }
            }

            map.removeAnnotations(pins)
            pins = []
            if let first { pins.append(pin(first, isStart: true)) }
            if let first, let last, first.latitude != last.latitude || first.longitude != last.longitude {
                pins.append(pin(last, isStart: false))
            }
            map.addAnnotations(pins)
        }

        private func renderPlan(in map: MLNMapView) {
            guard let style = map.style else { return }
            let coordinates = plannedLine.map { CLLocationCoordinate2D(latitude: $0.latitude, longitude: $0.longitude) }
            let plannedFeatures: [MLNPolylineFeature] = coordinates.count < 2 ? [] : [
                MLNPolylineFeature(coordinates: coordinates, count: UInt(coordinates.count))
            ]
            let shape = MLNShapeCollectionFeature(shapes: plannedFeatures)
            if let source = style.source(withIdentifier: planSourceID) as? MLNShapeSource {
                source.shape = shape
            } else {
                let source = MLNShapeSource(identifier: planSourceID, shape: shape, options: nil)
                style.addSource(source)
                let layer = trackLayer(id: planSourceID + "-color", source: source, width: 5)
                layer.lineColor = NSExpression(forConstantValue: UIColor.systemIndigo)
                layer.lineDashPattern = NSExpression(forConstantValue: [2, 1])
                if let above = style.layer(withIdentifier: outlineLayerID) { style.insertLayer(layer, below: above) }
                else { style.addLayer(layer) }
            }
            map.removeAnnotations(planPins)
            planPins = plannedPins.map {
                let pin = MLNPointAnnotation()
                pin.coordinate = .init(latitude: $0.latitude, longitude: $0.longitude)
                pin.title = $0.isGoal ? "Цель: " + $0.name : $0.name
                pin.subtitle = $0.details
                return pin
            }
            map.addAnnotations(planPins)
        }

        private func trackLayer(id: String, source: MLNShapeSource, width: Double) -> MLNLineStyleLayer {
            let layer = MLNLineStyleLayer(identifier: id, source: source)
            layer.lineWidth = NSExpression(forConstantValue: width)
            layer.lineCap = NSExpression(forConstantValue: NSValue(mlnLineCap: .round))
            layer.lineJoin = NSExpression(forConstantValue: NSValue(mlnLineJoin: .round))
            return layer
        }

        private func fit(_ map: MLNMapView, animated: Bool) {
            var south = Double.infinity, north = -Double.infinity
            var west = Double.infinity, east = -Double.infinity
            for points in lines.map(\.coordinates) + [plannedLine] + [plannedPins.map { .init(latitude: $0.latitude, longitude: $0.longitude) }] {
                for point in points {
                    south = min(south, point.latitude)
                    north = max(north, point.latitude)
                    west = min(west, point.longitude)
                    east = max(east, point.longitude)
                }
            }
            guard south.isFinite else { return }
            let sw = CLLocationCoordinate2D(latitude: south, longitude: west)
            let ne = CLLocationCoordinate2D(latitude: north, longitude: east)
            let a = CLLocation(latitude: south, longitude: west)
            let b = CLLocation(latitude: north, longitude: east)
            if a.distance(from: b) < 11 {
                map.setCenter(sw, zoomLevel: 14, animated: animated)
            } else {
                map.setVisibleCoordinateBounds(
                    MLNCoordinateBounds(sw: sw, ne: ne),
                    edgePadding: UIEdgeInsets(top: 66, left: 44, bottom: 58, right: 44),
                    animated: animated, completionHandler: nil
                )
            }
        }

        func mapView(_ mapView: MLNMapView, annotationCanShowCallout annotation: any MLNAnnotation) -> Bool {
            if let locationPin, locationPin === annotation { return true }
            return pins.contains { $0 === annotation } || planPins.contains { $0 === annotation }
        }

        func mapView(_ mapView: MLNMapView, viewFor annotation: any MLNAnnotation) -> MLNAnnotationView? {
            if let locationPin, locationPin === annotation {
                return userLocationAnnotationView(in: mapView)
            }
            guard let pin = pins.first(where: { $0 === annotation }) else { return nil }
            let isStart = pin.title == "Старт"
            let id = isStart ? "local-track-start" : "local-track-end"
            if let cached = mapView.dequeueReusableAnnotationView(withIdentifier: id) { return cached }
            let image = UIGraphicsImageRenderer(size: CGSize(width: 31, height: 31)).image { _ in
                UIColor.white.setFill()
                UIBezierPath(ovalIn: CGRect(x: 0, y: 0, width: 31, height: 31)).fill()
                (isStart ? UIColor.systemGreen : UIColor.systemRed).setFill()
                UIBezierPath(ovalIn: CGRect(x: 2, y: 2, width: 27, height: 27)).fill()
                let config = UIImage.SymbolConfiguration(pointSize: 13, weight: .semibold)
                if let symbol = UIImage(systemName: isStart ? "play.fill" : "flag.checkered", withConfiguration: config)?
                    .withTintColor(.white, renderingMode: .alwaysOriginal) {
                    let size = symbol.size
                    symbol.draw(at: CGPoint(x: (31 - size.width) / 2, y: (31 - size.height) / 2))
                }
            }
            let marker = MLNAnnotationView(reuseIdentifier: id)
            marker.frame.size = CGSize(width: 31, height: 31)
            marker.centerOffset = CGVector(dx: 0, dy: -9)
            let artwork = UIImageView(image: image)
            artwork.frame = marker.bounds
            marker.addSubview(artwork)
            return marker
        }
        private func userLocationAnnotationView(in mapView: MLNMapView) -> MLNAnnotationView {
            let id = "locodriver-user-location"
            if let cached = mapView.dequeueReusableAnnotationView(withIdentifier: id) { return cached }
            let view = MLNAnnotationView(reuseIdentifier: id)
            view.frame.size = CGSize(width: 20, height: 20)
            view.layer.cornerRadius = 10
            view.layer.borderWidth = 3
            view.layer.borderColor = UIColor.white.cgColor
            view.layer.shadowColor = UIColor.black.cgColor
            view.layer.shadowOpacity = 0.25
            view.layer.shadowRadius = 3
            view.layer.shadowOffset = .zero
            view.backgroundColor = .systemBlue
            view.isAccessibilityElement = true
            view.accessibilityLabel = "Моё местоположение на карте"
            view.accessibilityIdentifier = "trainMap.location.marker"
            return view
        }

        private func pin(_ coordinate: CLLocationCoordinate2D, isStart: Bool) -> MLNPointAnnotation {
            let pin = MLNPointAnnotation()
            pin.coordinate = coordinate
            pin.title = isStart ? "Старт" : "Финиш"
            return pin
        }
    }
}
