import ComposeApp
import SwiftUI
import UIKit

struct TrainMapView: View {
    /// nil: открыто с Главной, выбор поезда из текущего маршрута.
    let trainId: String?

    @State private var trains: [IosTrainMapTrain] = []
    @State private var selectedID: String?
    @State private var homeRouteID: String?
    @State private var selectionIsLoading = true
    @State private var selectionFailed = false
    @State private var selectionRevision = 0
    @State private var completedSelectionRevision: Int?
    @State private var tracks = Tracks()
    @State private var trackRevision = 0
    @State private var cameraCommand: TrainMapCameraCommand?
    @StateObject private var locationFinder = TrainMapLocationFinder()
    @Environment(\.openURL) private var openURL
    @State private var basemapRevision = 0
    @State private var basemapOffline = false
    @State private var showProfile = false
    @State private var selectedProfileContext: ProfileContext?
    @StateObject private var profileInstruments = ProfileInstruments()

    private struct Tracks {
        var trainID: String?
        var lines: [IosTrainMapTrack] = []
        var failed = false
        var loaded = false
    }

    private struct ProfileContext {
        let trainID: String
        let routeID: String?
        let category: TrainTrackProfile.PermanentSpeedCategory
        let trainNumber: String?
        let leg: TrainLeg?
    }

    private var profileContext: ProfileContext? {
        guard let context = selectedProfileContext, context.trainID == (selectedID ?? trainId) else { return nil }
        return context
    }

    private struct Request: Equatable {
        var trainID: String?
        var revision: Int
    }

    private var displayedLines: [IosTrainMapTrack] {
        tracks.trainID == selectedID ? tracks.lines : []
    }

    private var trackIsLoading: Bool {
        selectedID != nil && (tracks.trainID != selectedID || !tracks.loaded)
    }

    var body: some View {
        VStack(spacing: 0) {
            if trains.count > 1 {
                trainPicker
                Divider()
            }
            TrainTrackMap(
                lines: displayedLines,
                presentedID: tracks.trainID == selectedID ? selectedID : nil,
                cameraCommand: cameraCommand,
                userLocation: locationFinder.fix,
                onBasemapLoaded: { basemapOffline = $0 }
            )
            .id(basemapRevision)
            .overlay(alignment: .trailing) { mapControls.padding(.trailing, 12) }
            footer
        }
        .background(DSColor.bg)
        .navigationTitle("Карта")
        .navigationBarTitleDisplayMode(.inline)
        .toolbar(.visible, for: .navigationBar)
        .onChange(of: locationFinder.fix) { fix in
            if let fix { cameraCommand = .init(action: .locate(fix)) }
        }
        .onDisappear { locationFinder.cancel() }
        .alert(item: $locationFinder.issue) { issue in
            if issue == .denied {
                return Alert(title: Text("Геопозиция недоступна"), message: Text(issue.message),
                             primaryButton: .default(Text("Настройки")) {
                                 if let url = URL(string: UIApplication.openSettingsURLString) { openURL(url) }
                             },
                             secondaryButton: .cancel(Text("Закрыть")))
            }
            return Alert(title: Text("Геопозиция недоступна"), message: Text(issue.message),
                         dismissButton: .cancel(Text("Закрыть")))
        }
        .task(id: selectionRevision) { await loadSelection(revision: selectionRevision) }
        .task(id: Request(trainID: selectedID, revision: trackRevision)) { await loadTracks(selectedID) }
        .task(id: selectedID ?? trainId) { await loadProfileContext(selectedID ?? trainId) }
        .navigationDestination(isPresented: $showProfile) {
            TrackProfileView(
                profiles: availableProfiles,
                loadCatalog: isUITest ? nil : fetchProfileCatalog,
                loadServer: isUITest ? nil : fetchServerProfile,
                trainID: selectedID ?? trainId,
                trainName: trains.first { $0.id == selectedID }?.label,
                routeID: profileContext?.routeID,
                initialSpeedCategory: profileContext?.category ?? .freight,
                instruments: profileInstruments,
                trainNumber: profileContext?.trainNumber,
                trainLeg: profileContext?.leg,
                awaitingTrainContext: selectionIsLoading || ((selectedID ?? trainId) != nil && profileContext == nil),
                hasMapRoute: homeRouteID != nil
            )
        }
    }

    private var isUITest: Bool {
        #if DEBUG
        return ProcessInfo.processInfo.arguments.contains("-trainMapUITest")
        #else
        return false
        #endif
    }

    private func fetchProfileCatalog() async throws -> ProfileCatalogState {
        let response = try await IosViewModelHelper.shared.getAdvisorCatalogSource().load()
        switch response.status {
        case "ready":
            return .ready(response.sections.map {
                .init(id: $0.id, name: $0.name, fromStation: $0.fromStation,
                      toStation: $0.toStation, lengthKm: $0.lengthKm, version: Int($0.version), matchSummary: $0.matchSummary)
            })
        case "login_required": return .loginRequired
        default: return .unavailable
        }
    }

    private func fetchServerProfile(_ entry: ProfileCatalogItem) async throws -> TrainTrackProfile {
        guard #available(iOS 17.0, *) else { throw ServerProfileHint.hardware }
        do {
            return try await IOSProtectedProfileClient.shared.load(sectionID: entry.id, version: entry.version) {
                let holder = IosViewModelHelper.shared.getAuthSessionHolder()
                guard let bearer = try await holder.currentToken() else { return nil }
                return .init(accessToken: bearer)
            }
        } catch IOSProtectedProfileClient.Failure.signIn {
            throw ServerProfileHint.signIn
        } catch IOSProtectedProfileClient.Failure.sectionChanged {
            throw ServerProfileHint.refresh
        } catch IOSProtectedProfileClient.Failure.rateLimited {
            throw ServerProfileHint.later
        }
    }

    private var availableProfiles: [TrainTrackProfile] {
        #if DEBUG
        if ProcessInfo.processInfo.arguments.contains("-trainMapUITest") { return TrainTrackProfile.mapUITest }
        #endif
        return []
    }

    private var mapControls: some View {
        VStack(spacing: 8) {
            if !displayedLines.isEmpty {
                mapControl("Показать весь трек", icon: "arrow.up.left.and.arrow.down.right", id: "trainMap.fit") {
                    cameraCommand = .init(action: .fit)
                }
                .background(.regularMaterial, in: RoundedRectangle(cornerRadius: 13))
            }
            VStack(spacing: 0) {
                mapControl("Увеличить масштаб", icon: "plus", id: "trainMap.zoom.in") {
                    cameraCommand = .init(action: .zoom(1))
                }
                Divider().padding(.horizontal, 8)
                mapControl("Уменьшить масштаб", icon: "minus", id: "trainMap.zoom.out") {
                    cameraCommand = .init(action: .zoom(-1))
                }
            }
            .fixedSize(horizontal: true, vertical: false)
            .background(.regularMaterial, in: RoundedRectangle(cornerRadius: 13))
            Button { locationFinder.locate() } label: {
                Group {
                    if locationFinder.busy { ProgressView() }
                    else { Image(systemName: "location.fill").font(.system(size: 17, weight: .semibold)) }
                }
                .foregroundStyle(DSColor.accent)
                .frame(width: 44, height: 44)
                .contentShape(Rectangle())
            }
            .buttonStyle(.plain)
            .disabled(locationFinder.busy)
            .background(.regularMaterial, in: RoundedRectangle(cornerRadius: 13))
            .accessibilityLabel("Моё местоположение")
            .accessibilityIdentifier("trainMap.location")
        }
    }

    private func mapControl(_ title: String, icon: String, id: String,
                            action: @escaping () -> Void) -> some View {
        Button(action: action) {
            Image(systemName: icon)
                .font(.system(size: 17, weight: .semibold))
                .foregroundStyle(DSColor.text)
                .frame(width: 44, height: 44)
                .contentShape(Rectangle())
        }
        .buttonStyle(.plain)
        .accessibilityLabel(title)
        .accessibilityIdentifier(id)
    }

    private var trainPicker: some View {
        ScrollView(.horizontal, showsIndicators: false) {
            HStack(spacing: 8) {
                ForEach(trains, id: \.id) { train in
                    let selected = train.id == selectedID
                    Button { selectedID = train.id } label: {
                        Label(train.label, systemImage: selected ? "checkmark" : "tram")
                            .font(.subheadline.weight(.semibold))
                            .padding(.horizontal, 12)
                            .frame(minHeight: 44)
                            .foregroundStyle(selected ? DSColor.accent : DSColor.text)
                            .background(selected ? DSColor.accent.opacity(0.13) : DSColor.bgSubtle, in: Capsule())
                    }
                    .buttonStyle(.plain)
                    .accessibilityAddTraits(selected ? .isSelected : [])
                }
            }
            .padding(.horizontal, DSMetrics.screenPadX)
            .padding(.vertical, 8)
        }
        .accessibilityElement(children: .contain)
        .accessibilityLabel("Поезда текущего маршрута")
    }

    private var footer: some View {
        VStack(spacing: 11) {
            if selectionIsLoading || trackIsLoading {
                ProgressView("Загрузка трека")
                    .frame(maxWidth: .infinity, alignment: .leading)
            } else if selectionFailed || tracks.failed && tracks.trainID == selectedID {
                status("Не удалось загрузить трек", symbol: "exclamationmark.circle")
                Button("Повторить") {
                    if selectionFailed { selectionRevision += 1 } else { trackRevision += 1 }
                }
                .frame(maxWidth: .infinity, alignment: .leading)
            } else if selectedID == nil {
                status("В текущем маршруте нет поезда", symbol: "tram")
            } else if displayedLines.isEmpty {
                status("У этого поезда нет сохранённого трека", symbol: "location.slash")
            } else {
                status(availableProfiles.first?.isPreview == true ? "Тестовый трек" : "Сохранённый трек", symbol: "location")
            }
            if basemapOffline {
                HStack {
                    Label("Подложка недоступна", systemImage: "map")
                        .font(.subheadline)
                        .foregroundStyle(.secondary)
                    Spacer(minLength: 8)
                    Button("Повторить") {
                        basemapOffline = false
                        cameraCommand = nil
                        basemapRevision += 1
                    }
                    .font(.subheadline.weight(.semibold))
                    .accessibilityLabel("Повторить загрузку подложки")
                }
            }
            Divider()
            Button { showProfile = true } label: {
                HStack {
                    Label("Профиль пути", systemImage: "chart.xyaxis.line")
                        .font(.body.weight(.semibold))
                    Spacer()
                    Image(systemName: "chevron.right").font(.footnote.weight(.semibold))
                        .accessibilityHidden(true)
                }
                .frame(minHeight: 44)
                .contentShape(Rectangle())
            }
            .buttonStyle(.plain)
            .accessibilityIdentifier("trainMap.profile")
        }
        .padding(.horizontal, DSMetrics.screenPadX)
        .padding(.top, 13)
        .padding(.bottom, 8)
        .background(DSColor.bg)
    }

    private func status(_ text: String, symbol: String) -> some View {
        Label(text, systemImage: symbol)
            .font(.subheadline)
            .foregroundStyle(.secondary)
            .frame(maxWidth: .infinity, alignment: .leading)
    }

    @MainActor private func loadSelection(revision: Int) async {
        // Navigation back from the full-screen profile must not pick a different train.
        guard completedSelectionRevision != revision else { return }
        defer {
            if !Task.isCancelled, selectionRevision == revision { completedSelectionRevision = revision }
        }
        selectionIsLoading = true
        selectionFailed = false
        #if DEBUG
        if ProcessInfo.processInfo.arguments.contains("-trainMapUITest") {
            trains = trainId == nil ? [
                IosTrainMapTrain(id: "fixture-1", label: "№101"),
                IosTrainMapTrain(id: "fixture-2", label: "№204")
            ] : []
            selectedID = trainId ?? "fixture-1"
            selectionIsLoading = false
            return
        }
        #endif
        if let trainId {
            selectedID = trainId
            selectionIsLoading = false
            return
        }
        do {
            let selection = try await IosViewModelHelper.shared.getTrainMapSource().homeSelection(recordingTrainId: nil)
            guard !Task.isCancelled else { return }
            homeRouteID = selection.routeId
            trains = selection.trains
            selectedID = selection.selectedTrainId
        } catch {
            guard !Task.isCancelled else { return }
            selectionFailed = true
        }
        selectionIsLoading = false
    }

    @MainActor private func loadProfileContext(_ id: String?) async {
        guard let id else { selectedProfileContext = nil; return }
        let context: ProfileContext
        if isUITest {
            let category: TrainTrackProfile.PermanentSpeedCategory =
                id == "fixture-1" || id == "fixture-2" ? .passenger : .freight
            context = .init(trainID: id, routeID: nil, category: category, trainNumber: nil, leg: nil)
        } else {
            let data = try? await IosViewModelHelper.shared.getTrainMapSource().profileContext(trainId: id)
            let category = data.flatMap { TrainTrackProfile.PermanentSpeedCategory(rawValue: $0.category) } ?? .freight
            context = .init(trainID: id, routeID: data?.routeId, category: category, trainNumber: data?.trainNumber, leg: data?.leg)
        }
        guard !Task.isCancelled, id == (selectedID ?? trainId) else { return }
        selectedProfileContext = context
    }

    @MainActor private func loadTracks(_ id: String?) async {
        tracks = Tracks(trainID: id)
        guard let id else { return }
        #if DEBUG
        if ProcessInfo.processInfo.arguments.contains("-trainMapUITest") {
            let shift = id == "fixture-2" ? 0.006 : 0.0
            let a = IosTrainMapCoordinate(latitude: 55.778 + shift, longitude: 37.652)
            let b = IosTrainMapCoordinate(latitude: 55.787 + shift, longitude: 37.666)
            let c = IosTrainMapCoordinate(latitude: 55.796 + shift, longitude: 37.694)
            tracks = Tracks(trainID: id, lines: [
                IosTrainMapTrack(id: "green", coordinates: [a, b], rgb: 0x2E7D32),
                IosTrainMapTrack(id: "orange", coordinates: [b, c], rgb: 0xEF6C00)
            ], loaded: true)
            return
        }
        #endif
        do {
            let lines = try await IosViewModelHelper.shared.getTrainMapSource().tracksForTrain(trainId: id)
            guard !Task.isCancelled, selectedID == id else { return }
            tracks = Tracks(trainID: id, lines: lines, loaded: true)
        } catch {
            guard !Task.isCancelled, selectedID == id else { return }
            tracks = Tracks(trainID: id, failed: true, loaded: true)
        }
    }
}
