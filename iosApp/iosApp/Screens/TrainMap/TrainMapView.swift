import ComposeApp
import SwiftUI
import UIKit

struct TrainMapView: View {
    /// nil: открыто с Главной, выбор поезда из текущего маршрута.
    let trainId: String?
    var profileOnly = false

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
    @Environment(\.scenePhase) private var scenePhase
    @State private var basemapRevision = 0
    @State private var basemapOffline = false
    @State private var showProfile = false
    @State private var selectedProfileContext: ProfileContext?
    @StateObject private var profileInstruments = ProfileInstruments()

    @StateObject private var planner = TrainMapPlanner()
    @ObservedObject private var autoRecord = TrainMapAutoRecorder.shared
    @ObservedObject private var auth = AuthSession.shared
    @State private var planningRevision = 0
    @State private var showShoulders = false
    @State private var showVariants = false
    @State private var previewVariant: IosMapRailVariant?
    @State private var showTargets = false
    @State private var choosingOnMap = false
    @State private var goalDraft: TrainMapGoal?
    @State private var showGoalEditor = false
    @State private var shoulders: [ServicePhase] = []
    @State private var shoulderBusy = false
    @State private var planningMessage: String?
    @State private var planSpeed: Double?

    private var selectedTrainID: String? { selectedID ?? trainId }
    private var profileContextIsLoading: Bool {
        selectionIsLoading || (selectedTrainID != nil && profileContext == nil)
    }
    private var currentFix: TrainMapLocationFix? {
        [locationFinder.fix, autoRecord.latestFix].compactMap { $0 }.max { $0.timestamp < $1.timestamp }
    }
    private var planStops: [TrainMapStop] { profileContext?.leg?.stops ?? [] }
    private var planningID: String {
        [selectedTrainID ?? "", profileContext?.leg.map(TrainMapPlanner.signature) ?? "",
         String(planningRevision), auth.isAuthorized ? "in" : "out"].joined(separator: "/")
    }

    private var planPins: [TrainMapPlanningPin] {
        var pins = planStops.map { TrainMapPlanningPin(name: $0.name, latitude: $0.latitude, longitude: $0.longitude) }
        if tracks.trainID == selectedTrainID {
            pins += tracks.stops.map { stop in
                let arrive = stop.arrivalMs.map { "Приб. " + clockText($0.int64Value) }
                let depart = stop.departureMs.map { "Отпр. " + clockText($0.int64Value) }
                return .init(name: stop.name ?? "Остановка", latitude: stop.latitude, longitude: stop.longitude,
                             details: [arrive, depart].compactMap { $0 }.joined(separator: " · "))
            }
        }
        if let goal = planner.goal, goal.show {
            pins.append(.init(name: goal.name ?? "Точка на пути", latitude: goal.latitude, longitude: goal.longitude, isGoal: true))
        }
        return pins
    }

    private struct Tracks {
        var trainID: String?
        var lines: [IosTrainMapTrack] = []
        var failed = false
        var loaded = false
        var stops: [TrainStopMark] = []
    }

    private struct ProfileContext {
        let trainID: String
        let routeID: String?
        let category: TrainTrackProfile.PermanentSpeedCategory
        let trainNumber: String?
        let leg: TrainLeg?
        let phaseID: String?
    }

    private var profileContext: ProfileContext? {
        guard let context = selectedProfileContext, context.trainID == (selectedID ?? trainId) else { return nil }
        return context
    }

    private struct Request: Equatable {
        var trainID: String?
        var revision: Int
        var standalone: Bool
    }

    private var displayedLines: [IosTrainMapTrack] {
        tracks.trainID == selectedID ? tracks.lines : []
    }

    private var trackIsLoading: Bool {
        selectedID != nil && (tracks.trainID != selectedID || !tracks.loaded)
    }

    var body: some View {
        if profileOnly {
            profileDestination
                .task(id: trainId) { await loadProfileContext(trainId) }
        } else {
            mapBody
        }
    }

    private var mapBody: some View {
        VStack(spacing: 0) {
            if trains.count > 1 {
                trainPicker
                Divider()
            }
            TrainTrackMap(
                lines: displayedLines,
                presentedID: tracks.trainID == selectedID ? selectedID : nil,
                cameraCommand: cameraCommand,
                userLocation: currentFix,
                plannedLine: (previewVariant ?? planner.selectedVariant)?.points ?? [],
                plannedPins: planPins,
                choosingTarget: choosingOnMap && previewVariant == nil,
                onMapTap: { latitude, longitude in
                    guard choosingOnMap else {
                        if previewVariant == nil { trackPoint(at: latitude, longitude: longitude) }
                        return
                    }
                    if let target = planner.target(latitude: latitude, longitude: longitude, stops: planStops, fix: currentFix) {
                        choosingOnMap = false
                        editGoal(.init(target: target))
                    } else { planningMessage = "Выберите точку впереди на линии плеча. Для расчёта нужна свежая геопозиция на этом пути." }
                },
                onBasemapLoaded: { basemapOffline = $0 }
            )
            .id(basemapRevision)
            .overlay(alignment: .trailing) { mapControls.padding(.trailing, 12) }
            .overlay(alignment: .top) {
                if choosingOnMap {
                    Button { choosingOnMap = false } label: { Label("Коснитесь пути • Отмена", systemImage: "xmark.circle") }
                        .buttonStyle(.borderedProminent).padding(10)
                } else if let previewVariant {
                    VStack(spacing: 5) {
                        Text("Предпросмотр · " + kilometers(previewVariant.lengthKm * 1000)).font(.caption.weight(.semibold))
                        HStack {
                            Button("Отмена") { self.previewVariant = nil; cameraCommand = .init(action: .fit) }.buttonStyle(.bordered)
                            Button("Выбрать") {
                                planner.choose(previewVariant)
                                self.previewVariant = nil
                                refreshPlanning()
                            }.buttonStyle(.borderedProminent)
                        }
                    }
                    .padding(8).background(.regularMaterial, in: RoundedRectangle(cornerRadius: 12)).padding(8)
                }
            }
            footer
        }
        .background(DSColor.bg)
        .navigationTitle("Карта")
        .navigationBarTitleDisplayMode(.inline)
        .toolbar(.visible, for: .navigationBar)
        .onChange(of: locationFinder.fix) { fix in
            if !locationFinder.live, let fix { cameraCommand = .init(action: .locate(fix)) }
        }
        .onDisappear { locationFinder.cancel() }
        .onChange(of: scenePhase) { phase in if phase != .active { locationFinder.cancel() } }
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
        .task(id: planningID) {
            choosingOnMap = false
            previewVariant = nil
            guard !isUITest else { return }
            await planner.reset(leg: profileContext?.leg, trainID: selectedTrainID)
            refreshPlanning()
        }
        .task(id: selectedTrainID) {
            guard !isUITest else { return }
            planSpeed = nil
            while !Task.isCancelled {
                let timestamp = Date()
                if let id = selectedTrainID {
                    let live = livePlanSpeed.map { KotlinDouble(value: $0) }
                    let speed = try? await IosViewModelHelper.shared.getTrainMapSource().mapEstimateSpeed(
                        trainId: id, liveKmh: live, nowMs: Int64(timestamp.timeIntervalSince1970 * 1000)
                    )
                    guard !Task.isCancelled, id == selectedTrainID else { return }
                    planSpeed = speed?.doubleValue
                }
                refreshPlanning()
                try? await Task.sleep(nanoseconds: 5_000_000_000)
            }
        }
        .onChange(of: currentFix) { _ in refreshPlanning() }
        .onChange(of: autoRecord.trackRevision) { _ in
            trackRevision += 1
        }
        .sheet(isPresented: $showShoulders) { shouldersSheet }
        .sheet(isPresented: $showVariants) { variantsSheet }
        .sheet(isPresented: $showTargets) { targetsSheet }
        .sheet(isPresented: $showGoalEditor) {
            if let goalDraft {
                TrainMapGoalEditor(goal: goalDraft) { planner.save($0); refreshPlanning() }
            }
        }
        .alert("Карта", isPresented: Binding(get: { planningMessage != nil }, set: { if !$0 { planningMessage = nil } })) {
            Button("Закрыть", role: .cancel) { planningMessage = nil }
        } message: { Text(planningMessage ?? "") }
        .task(id: selectionRevision) { await loadSelection(revision: selectionRevision) }
        .task(id: Request(trainID: selectedID, revision: trackRevision, standalone: showsStandaloneTrack)) {
            await loadTracks(selectedID, standalone: showsStandaloneTrack)
        }
        .task(id: selectedID ?? trainId) { await loadProfileContext(selectedID ?? trainId) }
        .navigationDestination(isPresented: $showProfile) { profileDestination }
    }

    private var profileDestination: some View {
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
            awaitingTrainContext: profileOnly ? profileContext == nil : profileContextIsLoading,
            loadGraphPath: isUITest ? nil : fetchGraphPath
        )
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

    private func fetchGraphPath(_ leg: TrainLeg) async throws -> [EdgeTraversal]? {
        try await IosViewModelHelper.shared.getAdvisorCatalogSource().graphPath(from: leg.from, to: leg.to)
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
            if !displayedLines.isEmpty || planner.selectedVariant != nil {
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
        VStack(spacing: 8) {
            if selectedTrainID != nil && !isUITest { planningPanel }
            TrainMapAutoRecordControl(trainID: selectedTrainID).disabled(isUITest)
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
            .disabled(profileContextIsLoading)
            .accessibilityIdentifier("trainMap.profile")
        }
        .padding(.horizontal, DSMetrics.screenPadX)
        .padding(.top, 13)
        .padding(.bottom, 8)
        .background(DSColor.bg)
    }

    private var livePlanSpeed: Double? {
        guard let fix = currentFix, abs(fix.timestamp.timeIntervalSinceNow) <= 20 else { return nil }
        return fix.id == autoRecord.latestFix?.id ? (autoRecord.speedKmh ?? fix.speedKmh) : fix.speedKmh
    }

    private func refreshPlanning() {
        let live = livePlanSpeed.flatMap { $0 >= 10 ? $0 : nil }
        planner.refresh(stops: planStops, fix: currentFix, speed: live ?? planSpeed, time: Date())
    }

    private func editGoal(_ value: TrainMapGoal) {
        goalDraft = value
        // Allow a previously open target list to complete its sheet dismissal.
        if showTargets {
            showTargets = false
            Task { @MainActor in
                try? await Task.sleep(nanoseconds: 400_000_000)
                showGoalEditor = true
            }
        } else { showGoalEditor = true }
    }

    private var planningPanel: some View {
        VStack(alignment: .leading, spacing: 4) {
            HStack(spacing: 10) {
                Button { showShoulders = true } label: {
                    Label(profileContext?.leg.map { "\($0.from) — \($0.to)" } ?? "Выбрать плечо", systemImage: "point.topleft.down.to.point.bottomright.curvepath")
                        .lineLimit(1)
                }
                .accessibilityIdentifier("trainMap.plan.shoulder")
                Spacer(minLength: 0)
                if !planner.variants.isEmpty {
                    Button { showVariants = true } label: {
                        Label("Варианты", systemImage: "arrow.triangle.branch")
                            .labelStyle(.iconOnly)
                    }
                    .accessibilityIdentifier("trainMap.plan.variants")
                }
                Button { showTargets = true } label: { Label("Цель", systemImage: "scope") }
                    .disabled(planStops.isEmpty)
                    .accessibilityIdentifier("trainMap.plan.goal")
            }
            .buttonStyle(.bordered)
            if planner.loading { ProgressView("Прокладываем плечо…").font(.caption) }
            else if let issue = planner.issue {
                HStack {
                    Text(issue).font(.caption).foregroundStyle(.secondary)
                    if planner.variants.isEmpty, planStops.count >= 2 { Button("Повторить") { planningRevision += 1 }.font(.caption) }
                }
            }
            if planner.usingCachedRoute {
                HStack {
                    Label("Сохранённый путь • офлайн", systemImage: "icloud.slash")
                    Button("Обновить") { planningRevision += 1 }
                }.font(.caption).foregroundStyle(.secondary)
            }
            if planner.selectedVariant != nil {
                Button {
                    if locationFinder.live { locationFinder.cancel() }
                    else { locationFinder.locate(continuously: true) }
                } label: {
                    Label(locationFinder.live ? "Остановить обновление ETA" : "Обновлять ETA по GPS",
                          systemImage: locationFinder.live ? "location.fill" : "location")
                }.font(.caption).buttonStyle(.plain)
            }
            if let eta = planner.eta {
                VStack(alignment: .leading, spacing: 3) {
                    Text(eta.nextStop + " · " + kilometers(eta.nextMeters) + timeSuffix(eta.nextMs))
                    if eta.terminalMeters > eta.nextMeters + 10 {
                        Text("До конечной · " + kilometers(eta.terminalMeters) + timeSuffix(eta.terminalMs))
                    }
                }
                .font(.caption).foregroundStyle(.secondary)
                .accessibilityIdentifier("trainMap.plan.eta")
            }
            if let goal = planner.goal, goal.show {
                Button { editGoal(goal) } label: {
                    VStack(alignment: .leading, spacing: 2) {
                        Text((goal.name ?? "Цель") + " · к " + goal.planned.formatted(date: .omitted, time: .shortened))
                            .fontWeight(.semibold)
                        if let result = planner.evaluation {
                            Text(goalStatus(result))
                        }
                        Text("Оценка без ограничений ДУ‑61").foregroundStyle(.secondary)
                    }.frame(maxWidth: .infinity, alignment: .leading)
                }
                .font(.caption)
                .buttonStyle(.plain)
                .padding(8)
                .background(DSColor.surface, in: RoundedRectangle(cornerRadius: 8))
            }
        }
        .padding(.bottom, 3)
    }

    private func kilometers(_ value: Double) -> String {
        (value / 1000).formatted(.number.precision(.fractionLength(1))) + " км"
    }

    private func timeSuffix(_ ms: KotlinLong?) -> String {
        guard let ms else { return "" }
        return " · около " + clockText(ms.int64Value)
    }

    private func clockText(_ ms: Int64) -> String {
        Date(timeIntervalSince1970: Double(ms) / 1000).formatted(date: .omitted, time: .shortened)
    }

    private func trackPoint(at latitude: Double, longitude: Double) {
        guard !displayedLines.isEmpty, !isUITest, selectedTrainID != nil || showsStandaloneTrack else { return }
        let selection = selectedTrainID
        Task { @MainActor in
            guard let point = try? await IosViewModelHelper.shared.getTrainMapSource().mapTrackPoint(
                trainId: selection ?? "", latitude: latitude, longitude: longitude
            ), selection == selectedTrainID else { return }
            let speed = point.speedKmh.map { $0.doubleValue.formatted(.number.precision(.fractionLength(0))) + " км/ч" }
            planningMessage = (["Записано в " + clockText(point.timeMs), speed].compactMap { $0 }).joined(separator: " · ")
        }
    }

    private func goalStatus(_ result: IosMapGoalResult) -> String {
        if result.status == "offRail" { return "Положение вне выбранной линии" }
        if result.status == "noFix" { return "Нет свежего положения" }
        if result.status == "noLine" { return "Сначала проложите путь" }
        var values: [String] = []
        if let distance = result.distanceM { values.append(kilometers(distance.doubleValue)) }
        if let expected = result.expectedMs { values.append("Оценка" + timeSuffix(expected)) }
        if result.status == "OVERDUE" { values.append("Плановое время прошло") }
        else if let needed = result.requiredKmh { values.append("По времени: " + needed.doubleValue.formatted(.number.precision(.fractionLength(0))) + " км/ч в среднем") }
        return values.joined(separator: " · ")
    }

    private struct ShoulderDraft: Identifiable {
        let phase: ServicePhase?
        var id: String { phase?.id ?? "new" }
    }
    @State private var shoulderDraft: ShoulderDraft?

    private var shouldersSheet: some View {
        NavigationStack {
            List {
                if shoulderBusy { ProgressView() }
                else if shoulders.isEmpty {
                    Text("Нет сохранённых плеч.").foregroundStyle(.secondary)
                }
                ForEach(shoulders, id: \.id) { phase in
                    HStack {
                        Button(phase.departureStation + " — " + phase.arrivalStation) { selectShoulder(phase) }
                            .frame(maxWidth: .infinity, alignment: .leading)
                        Button { shoulderDraft = .init(phase: phase) } label: {
                            Image(systemName: "pencil").accessibilityLabel("Редактировать плечо")
                        }
                    }
                    .buttonStyle(.borderless)
                    .disabled(shoulderBusy)
                }
                Button { shoulderDraft = .init(phase: nil) } label: { Label("Новое плечо", systemImage: "plus") }

            }
            .navigationTitle("Плечо поезда").navigationBarTitleDisplayMode(.inline)
            .sheet(item: $shoulderDraft) { draft in
                TrainMapShoulderEditor(phase: draft.phase) { phase in
                    Task {
                        shoulders = (try? await IosViewModelHelper.shared.getTrainMapSource().availableMapShoulders()) ?? shoulders
                        if let editedID = draft.phase?.id, profileContext?.phaseID == editedID {
                            await loadProfileContext(selectedTrainID)
                            planningRevision += 1
                        }
                    }
                }
            }
            .toolbar { ToolbarItem(placement: .cancellationAction) { Button("Закрыть") { showShoulders = false } } }
            .task {
                shoulderBusy = true
                defer { shoulderBusy = false }
                shoulders = (try? await IosViewModelHelper.shared.getTrainMapSource().availableMapShoulders()) ?? []
            }
        }
    }

    private func selectShoulder(_ phase: ServicePhase) {
        guard let id = selectedTrainID else { return }
        shoulderBusy = true
        Task { @MainActor in
            let saved = try? await IosViewModelHelper.shared.getTrainMapSource().selectMapShoulder(trainId: id, phaseId: phase.id)
            defer { shoulderBusy = false }
            guard id == selectedTrainID else { return }
            if saved == true {
                await loadProfileContext(id)
                showShoulders = false
            } else { planningMessage = "Не удалось сохранить плечо в поезд."; showShoulders = false }
        }
    }

    private var variantsSheet: some View {
        NavigationStack {
            List {
                ForEach(Array(planner.variants.enumerated()), id: \.element.id) { index, variant in
                    Button {
                        previewVariant = variant
                        cameraCommand = .init(action: .fit)
                        showVariants = false
                    } label: {
                        VStack(alignment: .leading, spacing: 4) {
                            Text("Вариант \(index + 1) · " + kilometers(variant.lengthKm * 1000))
                            if !variant.via.isEmpty {
                                Text(variant.via.joined(separator: " → ")).font(.caption).foregroundStyle(.secondary)
                            }
                        }
                    }
                }
            }
            .navigationTitle("Варианты пути").navigationBarTitleDisplayMode(.inline)
            .toolbar { ToolbarItem(placement: .cancellationAction) { Button("Закрыть") { showVariants = false } } }
        }
    }

    private var targetsSheet: some View {
        NavigationStack {
            List {
                if let goal = planner.goal {
                    Section("Текущая цель") {
                        Button(goal.name ?? "Точка на пути") { editGoal(goal) }
                        Button("Снять цель", role: .destructive) { planner.save(nil); showTargets = false }
                    }
                }
                Section("Станции плеча") {
                    ForEach(Array(planner.targets(stops: planStops, fix: currentFix).enumerated()), id: \.offset) { _, stop in
                        Button {
                            editGoal(.init(target: stop.target))
                        } label: {
                            HStack {
                                Text(stop.target.name ?? "Станция")
                                Spacer()
                                if let meters = stop.distanceM { Text(kilometers(meters.doubleValue)).foregroundStyle(.secondary) }
                            }
                        }
                    }
                    Button("Указать точку на карте") { showTargets = false; choosingOnMap = true }
                        .disabled(planner.selectedVariant == nil)
                }
            }
            .navigationTitle("Цель").navigationBarTitleDisplayMode(.inline)
            .toolbar { ToolbarItem(placement: .cancellationAction) { Button("Закрыть") { showTargets = false } } }
        }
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
            let selection = try await IosViewModelHelper.shared.getTrainMapSource().homeSelection(recordingTrainId: autoRecord.recordingTrainID)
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
            context = .init(trainID: id, routeID: nil, category: category, trainNumber: nil, leg: nil, phaseID: nil)
        } else {
            let data = try? await IosViewModelHelper.shared.getTrainMapSource().profileContext(trainId: id)
            let category = data.flatMap { TrainTrackProfile.PermanentSpeedCategory(rawValue: $0.category) } ?? .freight
            context = .init(trainID: id, routeID: data?.routeId, category: category, trainNumber: data?.trainNumber, leg: data?.leg, phaseID: data?.phaseId)
        }
        guard !Task.isCancelled, id == (selectedID ?? trainId) else { return }
        selectedProfileContext = context
    }

    private var showsStandaloneTrack: Bool {
        !selectionIsLoading && selectedTrainID == nil && homeRouteID == nil && !selectionFailed
    }

    @MainActor private func loadTracks(_ id: String?, standalone: Bool) async {
        tracks = Tracks(trainID: id)
        guard id != nil || standalone else { return }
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
            let source = IosViewModelHelper.shared.getTrainMapSource()
            let lines = try await source.tracksForTrain(trainId: id ?? "")
            guard !Task.isCancelled, selectedID == id else { return }
            let stops = lines.isEmpty || id == nil ? [] : ((try? await source.mapStopsForTrain(trainId: id ?? "")) ?? [])
            guard !Task.isCancelled, selectedID == id else { return }
            tracks = Tracks(trainID: id, lines: lines, loaded: true, stops: stops)
        } catch {
            guard !Task.isCancelled, selectedID == id else { return }
            tracks = Tracks(trainID: id, failed: true, loaded: true)
        }
    }
}
