import Charts
import ComposeApp
import SwiftUI
import UIKit

private enum ProfileChrome {
    static let height: CGFloat = 44
    static let spacing: CGFloat = 6
    static let radius: CGFloat = 12
    static let sideInset: CGFloat = 4
    static let topInset: CGFloat = 14
    static let bottomInset: CGFloat = 8
}

// The landscape safe area can be symmetric even though the camera is only on one side.
private enum ProfileCameraEdge: Equatable {
    case left, right, unknown
}

private struct ProfileCameraEdgeReader: UIViewControllerRepresentable {
    let report: (ProfileCameraEdge) -> Void

    func makeUIViewController(context: Context) -> Controller { Controller() }

    func updateUIViewController(_ controller: Controller, context: Context) {
        controller.report = report
        controller.publish()
    }

    final class Controller: UIViewController {
        var report: ((ProfileCameraEdge) -> Void)?
        private var last: ProfileCameraEdge?

        override func viewDidLayoutSubviews() {
            super.viewDidLayoutSubviews()
            publish()
        }

        override func viewDidAppear(_ animated: Bool) {
            super.viewDidAppear(animated)
            publish()
        }

        override func viewWillTransition(to size: CGSize, with coordinator: UIViewControllerTransitionCoordinator) {
            super.viewWillTransition(to: size, with: coordinator)
            coordinator.animate(alongsideTransition: nil) { [weak self] _ in self?.publish() }
        }

        func publish() {
            guard let window = viewIfLoaded?.window, let scene = window.windowScene else { return }
            // Convert the physical portrait top into the scene instead of depending on
            // the opposite conventions of device and interface orientation enums.
            let fixedSpace = scene.screen.fixedCoordinateSpace
            let portraitTop = CGPoint(x: fixedSpace.bounds.midX, y: fixedSpace.bounds.minY)
            let x = window.convert(portraitTop, from: fixedSpace).x
            let edge: ProfileCameraEdge
            if window.bounds.width > window.bounds.height && x < window.bounds.width / 4 {
                edge = .left
            } else if window.bounds.width > window.bounds.height && x > window.bounds.width * 3 / 4 {
                edge = .right
            } else {
                edge = .unknown
            }
            guard last != edge else { return }
            last = edge
            DispatchQueue.main.async { [weak self] in
                guard let self, self.last == edge else { return }
                self.report?(edge)
            }
        }
    }
}

/// Keeps the recognizers alive as the chart recomputes its visible data.
private struct ProfilePlotTouchView: UIViewRepresentable {
    let tap: (Double) -> Void
    let hold: (Double) -> Void
    let pan: (Double) -> Void
    let endPan: () -> Void
    let pinch: (Double, Double) -> Void
    let endPinch: () -> Void

    func makeCoordinator() -> Coordinator { Coordinator(self) }

    func makeUIView(context: Context) -> UIView {
        let view = UIView()
        let coordinator = context.coordinator
        let pan = UIPanGestureRecognizer(target: coordinator, action: #selector(Coordinator.handlePan(_:)))
        pan.maximumNumberOfTouches = 1
        pan.delegate = coordinator
        let pinch = UIPinchGestureRecognizer(target: coordinator, action: #selector(Coordinator.handlePinch(_:)))
        let tap = UITapGestureRecognizer(target: coordinator, action: #selector(Coordinator.handleTap(_:)))
        let hold = UILongPressGestureRecognizer(target: coordinator, action: #selector(Coordinator.handleHold(_:)))
        hold.minimumPressDuration = 0.5
        hold.allowableMovement = 8
        tap.require(toFail: pan)
        tap.require(toFail: pinch)
        tap.require(toFail: hold)
        [pan, pinch, hold, tap].forEach(view.addGestureRecognizer)
        view.isAccessibilityElement = false
        return view
    }

    func updateUIView(_ uiView: UIView, context: Context) { context.coordinator.callbacks = self }

    final class Coordinator: NSObject, UIGestureRecognizerDelegate {
        var callbacks: ProfilePlotTouchView
        private var panWidth: CGFloat = 0
        private var pinchAnchor = 0.5

        init(_ callbacks: ProfilePlotTouchView) { self.callbacks = callbacks }

        @objc func handleTap(_ gesture: UITapGestureRecognizer) {
            guard gesture.state == .ended, let view = gesture.view, view.bounds.width > 0 else { return }
            callbacks.tap(Double(gesture.location(in: view).x / view.bounds.width))
        }

        @objc func handleHold(_ gesture: UILongPressGestureRecognizer) {
            guard gesture.state == .began, let view = gesture.view, view.bounds.width > 0 else { return }
            callbacks.hold(Double(gesture.location(in: view).x / view.bounds.width))
        }

        @objc func handlePan(_ gesture: UIPanGestureRecognizer) {
            guard let view = gesture.view else { return }
            switch gesture.state {
            case .began:
                panWidth = view.bounds.width
                fallthrough
            case .changed, .ended:
                if panWidth > 0 {
                    callbacks.pan(Double(gesture.translation(in: view).x / panWidth))
                }
                if gesture.state == .ended { finishPan() }
            case .cancelled, .failed:
                finishPan()
            default: break
            }
        }

        private func finishPan() {
            panWidth = 0
            callbacks.endPan()
        }

        @objc func handlePinch(_ gesture: UIPinchGestureRecognizer) {
            guard let view = gesture.view, view.bounds.width > 0 else { return }
            switch gesture.state {
            case .began:
                pinchAnchor = Double(gesture.location(in: view).x / view.bounds.width)
                fallthrough
            case .changed, .ended:
                callbacks.pinch(Double(gesture.scale), pinchAnchor)
                if gesture.state == .ended { callbacks.endPinch() }
            case .cancelled, .failed:
                callbacks.endPinch()
            default: break
            }
        }
    }
}

private extension View {
    func profileTile(width: CGFloat? = nil, active: Bool = false) -> some View {
        self.frame(width: width, height: ProfileChrome.height)
            .background(active ? DSColor.accent : DSColor.surface,
                        in: RoundedRectangle(cornerRadius: ProfileChrome.radius))
            .contentShape(RoundedRectangle(cornerRadius: ProfileChrome.radius))
    }
}

private struct ProfileIconButton: View {
    @Environment(\.isEnabled) private var isEnabled
    let title: String
    let icon: String
    let id: String
    var active = false
    var running = false
    let action: () -> Void

    var body: some View {
        Button(action: action) {
            Image(systemName: icon)
                .font(.system(size: 16, weight: .semibold))
                .foregroundStyle(active ? Color.white : DSColor.accent.opacity(isEnabled ? 1 : 0.35))
                .profileTile(width: ProfileChrome.height, active: active)
                .overlay(alignment: .topTrailing) {
                    if running {
                        Circle().fill(DSColor.warning).frame(width: 7, height: 7).padding(4)
                    }
                }
        }
        .buttonStyle(.plain)
        .accessibilityLabel(title)
        .accessibilityAddTraits(active ? .isSelected : [])
        .accessibilityIdentifier(id)
    }
}

private func profileBackButton(_ action: @escaping () -> Void) -> some View {
    ProfileIconButton(title: "Назад", icon: "chevron.backward", id: "profile.back", action: action)
}

struct ProfileCatalogItem: Identifiable {
    let id: String
    let name: String
    let fromStation: String
    let toStation: String
    let lengthKm: Double
    var version: Int = 0
    var matchSummary: SectionSummary? = nil
}

enum ServerProfileHint: Error {
    case hardware, signIn, refresh, later

    var text: String {
        switch self {
        case .hardware: return "Для загрузки с сервера нужна iOS 17 или новее."
        case .signIn: return "Войдите в аккаунт и попробуйте снова."
        case .refresh: return "Версия участка изменилась. Обновите список и выберите участок снова."
        case .later: return "Достигнут лимит запросов. Попробуйте позже."
        }
    }
}

enum ProfileCatalogState {
    case loading, loginRequired, unavailable
    case ready([ProfileCatalogItem])
}

struct TrackProfileView: View {
    let profiles: [TrainTrackProfile]
    let loadCatalog: (() async throws -> ProfileCatalogState)?
    var loadServer: ((ProfileCatalogItem) async throws -> TrainTrackProfile)? = nil
    let trainID: String?
    let trainName: String?
    var routeID: String? = nil
    var initialSpeedCategory: TrainTrackProfile.PermanentSpeedCategory = .freight
    @ObservedObject var instruments: ProfileInstruments
    var trainNumber: String? = nil
    var trainLeg: TrainLeg? = nil
    var awaitingTrainContext = false
    var loadGraphPath: ((TrainLeg) async throws -> [EdgeTraversal]?)? = nil
    @Environment(\.dismiss) private var dismiss
    @State private var showEmptyLength = false
    @State private var selectedID: String?
    @State private var showSections = false
    @State private var serverProfile: LoadedProfile?
    @Environment(\.scenePhase) private var scenePhase

    @ObservedObject private var auth = AuthSession.shared
    @State private var verifiedSession: ProfileSectionSession?
    @State private var catalog = ProfileCatalogState.loading
    @State private var catalogRevision = 0
    @State private var completedCatalog: CatalogRequest?
    @State private var completedRestore: RestoreRequest?
    @State private var restoring: RestoreRequest?
    @State private var openingIssue: String?

    private struct LoadedProfile {
        let profile: TrainTrackProfile
        let session: ProfileSectionSession
        let fit: IosProfileLegFit?
        let automaticLeg: Bool
    }

    private struct CatalogRequest: Equatable {
        let revision: Int
        let isAuthorized: Bool
        let session: ProfileSectionSession?
    }

    private struct RestoreRequest: Equatable {
        let catalog: CatalogRequest
        let sectionID: UUID?
        let trainID: String?
        let legKey: String?
    }

    private var profile: TrainTrackProfile? {
        serverProfile?.profile ?? profiles.first { $0.id == selectedID } ?? profiles.first
    }

    /// Keep a profile already opened in this view in RAM across backgrounding,
    /// but hide it until the foreground session is checked. Never cache its data.
    private var hidesProtectedProfile: Bool {
        guard let serverProfile else { return false }
        return scenePhase != .active || !auth.isAuthorized || serverProfile.session != verifiedSession
    }

    private var catalogRequest: CatalogRequest {
        .init(revision: catalogRevision, isAuthorized: auth.isAuthorized, session: verifiedSession)
    }

    private var displayedCatalog: ProfileCatalogState? {
        guard loadCatalog != nil else { return nil }
        guard loadServer != nil else { return catalog }
        guard auth.isAuthorized else { return .loginRequired }
        return verifiedSession != nil && completedCatalog == catalogRequest ? catalog : .loading
    }

    private var restoreRequest: RestoreRequest? {
        guard scenePhase == .active, !showSections, serverProfile == nil, selectedID == nil,
              let verifiedSession, completedCatalog == catalogRequest,
              case let .ready(items) = catalog else { return nil }
        switch ProfileSectionPreference.openingTarget(
            waitingForContext: awaitingTrainContext, shoulderKey: trainLeg?.key,
            remembered: ProfileSectionPreference.lastSection(for: verifiedSession.account),
            catalogIDs: items.map(\.id)
        ) {
        case let .shoulder(key):
            return .init(catalog: catalogRequest, sectionID: nil, trainID: trainID, legKey: key)
        case let .remembered(sectionID):
            return .init(catalog: catalogRequest, sectionID: sectionID, trainID: trainID, legKey: nil)
        case nil:
            return nil
        }
    }

    @MainActor private func currentSession() async -> ProfileSectionSession? {
        guard #available(iOS 17.0, *), auth.isAuthorized,
              let token = try? await IosViewModelHelper.shared.getAuthSessionHolder().currentToken(),
              let identity = IOSProtectedProfileClient.Identity(accessToken: token),
              let account = UUID(uuidString: identity.userID) else { return nil }
        return .init(account: account, accessToken: token)
    }

    @MainActor private func verifySessions() async {
        guard loadServer != nil, auth.isAuthorized, scenePhase == .active else { return }
        // AuthSession exposes only a boolean; a direct account switch can stay
        // true. This checks local session state, with no network or disk writes.
        while !Task.isCancelled {
            let session = await currentSession()
            guard !Task.isCancelled, scenePhase == .active else { return }
            if verifiedSession != session { verifiedSession = session }
            if let serverProfile, let session, serverProfile.session != session {
                self.serverProfile = nil
            }
            do { try await Task.sleep(nanoseconds: 1_000_000_000) } catch { return }
        }
    }

    @MainActor private func refreshCatalog(_ request: CatalogRequest) async {
        guard let loadCatalog else { return }
        if loadServer != nil {
            if !request.isAuthorized {
                catalog = .loginRequired
                completedCatalog = request
                return
            }
            guard request.session != nil else { return }
        }
        guard completedCatalog != request else { return }
        catalog = .loading
        do {
            let result = try await loadCatalog()
            if loadServer != nil {
                let latest = await currentSession()
                guard latest == request.session else { return }
            }
            guard !Task.isCancelled, catalogRequest == request, scenePhase == .active else { return }
            if case .loginRequired = result { serverProfile = nil }
            catalog = result
            completedCatalog = request
        } catch {
            guard !Task.isCancelled, catalogRequest == request, scenePhase == .active else { return }
            catalog = .unavailable
            completedCatalog = request
        }
    }

    @MainActor private func readServerSection(_ item: ProfileCatalogItem) async throws -> (TrainTrackProfile, ProfileSectionSession) {
        guard let loadServer, let session = verifiedSession,
              scenePhase == .active, completedCatalog == catalogRequest,
              let sectionID = UUID(uuidString: item.id) else { throw ServerProfileHint.signIn }
        guard await currentSession() == session else { throw ServerProfileHint.signIn }
        let profile = try await loadServer(item)
        guard !Task.isCancelled, scenePhase == .active, verifiedSession == session,
              await currentSession() == session, !Task.isCancelled,
              scenePhase == .active, UUID(uuidString: profile.id) == sectionID,
              profile.server?.version == item.version else { throw ServerProfileHint.refresh }
        return (profile, session)
    }

    private func legFit(for profile: TrainTrackProfile, item: ProfileCatalogItem, leg: TrainLeg) -> IosProfileLegFit? {
        guard let summary = item.matchSummary else { return nil }
        return IosProfileLeg.shared.evaluate(
            summary: summary,
            stations: profile.stations.map { SectionStation(km: $0.km, name: $0.name, lat: nil, lon: nil) },
            geometry: (profile.server?.gpsAxis?.points ?? []).map { AxisPoint(km: $0.km, lat: $0.lat, lon: $0.lon) },
            leg: leg
        )
    }

    @MainActor private func openServerSection(_ item: ProfileCatalogItem) async throws -> TrainTrackProfile {
        let (profile, session) = try await readServerSection(item)
        guard showSections, let id = UUID(uuidString: item.id) else { throw CancellationError() }
        serverProfile = .init(profile: profile, session: session,
                              fit: trainLeg.flatMap { legFit(for: profile, item: item, leg: $0) }, automaticLeg: false)
        selectedID = nil
        openingIssue = nil
        if ProfileSectionPreference.shouldRememberManualPick(
            waitingForContext: awaitingTrainContext, shoulderKey: trainLeg?.key
        ) {
            ProfileSectionPreference.remember(id, for: session.account)
        }
        return profile
    }

    @MainActor private func restoreSection(_ request: RestoreRequest?) async {
        guard let request, completedRestore != request,
              case let .ready(items) = catalog else { return }
        restoring = request
        openingIssue = nil
        defer { if restoring == request { restoring = nil } }
        do {
            if let id = request.sectionID,
               let item = items.first(where: { UUID(uuidString: $0.id) == id }) {
                let (profile, session) = try await readServerSection(item)
                guard !Task.isCancelled, restoreRequest == request else { return }
                serverProfile = .init(profile: profile, session: session, fit: nil, automaticLeg: false)
            } else if let leg = trainLeg, leg.key == request.legKey {
                let summaries = items.compactMap(\.matchSummary)
                let ordered = IosProfileLeg.shared.ordered(summaries: summaries, leg: leg)
                let exactID = IosProfileLeg.shared.exactId(summaries: summaries, leg: leg)
                let byID = Dictionary(items.map { ($0.id, $0) }, uniquingKeysWith: { first, _ in first })
                var best: LoadedProfile?
                var loadedByID: [String: TrainTrackProfile] = [:]
                var protectedReadBlocked = false
                var lastError: Error?
                var successes = 0
                var failures = 0
                // Same success/failure limits as Android; protected profiles are not cached to disk.
                for candidate in ordered {
                    guard !Task.isCancelled, restoreRequest == request else { return }
                    guard successes < 4, failures < 4, let item = byID[candidate.id] else { break }
                    do {
                        let (profile, session) = try await readServerSection(item)
                        guard !Task.isCancelled, restoreRequest == request else { return }
                        successes += 1
                        loadedByID[profile.id] = profile
                        guard let fit = legFit(for: profile, item: item, leg: leg), fit.endRank > 0 else { continue }
                        if IosProfileLeg.shared.preferred(candidate: fit, current: best?.fit) {
                            best = .init(profile: profile, session: session, fit: fit, automaticLeg: true)
                        }
                        if fit.complete || item.id == exactID { break }
                    } catch let hint as ServerProfileHint {
                        lastError = hint
                        if hint == .later || hint == .signIn || hint == .hardware {
                            protectedReadBlocked = true
                            break
                        }
                        failures += 1
                    } catch {
                        lastError = error
                        failures += 1
                    }
                }
                if best?.fit?.complete != true, !protectedReadBlocked, let loadGraphPath {
                    do {
                        if let edges = try await loadGraphPath(leg) {
                            let ownerIDs = Array(Set(edges.map { $0.edge.sectionId })).sorted()
                            let byUUID = Dictionary(items.compactMap { item in
                                UUID(uuidString: item.id).map { ($0, item) }
                            }, uniquingKeysWith: { first, _ in first })
                            if (2...8).contains(ownerIDs.count) {
                                for ownerID in ownerIDs where loadedByID[ownerID] == nil {
                                    guard !Task.isCancelled, restoreRequest == request else { return }
                                    guard let id = UUID(uuidString: ownerID), let owner = byUUID[id] else { break }
                                    // The protected iOS service admits one request at a time.
                                    let (profile, _) = try await readServerSection(owner)
                                    loadedByID[ownerID] = profile
                                }
                                let owners = ownerIDs.compactMap { loadedByID[$0] }
                                if ownerIDs.count == owners.count {
                                    let composite = await Task.detached(priority: .userInitiated) {
                                        CompositeTrackProfile.make(edges: edges, profiles: owners, leg: leg)
                                    }.value
                                    if let composite, let session = request.catalog.session {
                                        best = .init(profile: composite, session: session, fit: nil, automaticLeg: true)
                                    }
                                }
                            }
                        }
                    } catch {
                        guard !Task.isCancelled, restoreRequest == request else { return }
                        if best == nil { lastError = error }
                    }
                }
                guard !Task.isCancelled, restoreRequest == request, await currentSession() == request.catalog.session,
                      !Task.isCancelled, restoreRequest == request else { return }
                if let best { serverProfile = best }
                else if let lastError { throw lastError }
                else { openingIssue = "Для плеча поезда не найден опубликованный участок. Его можно выбрать вручную." }
            }
            completedRestore = request
        } catch {
            guard !Task.isCancelled, restoreRequest == request else { return }
            openingIssue = (error as? ServerProfileHint)?.text ?? "Участок не загрузился. Повторите попытку."
            completedRestore = request
        }
    }

    private var automaticLegFit: IosProfileLegFit? {
        guard serverProfile?.automaticLeg == true else { return nil }
        return serverProfile?.fit
    }

    private var authorizedNoteScope: ProfileNoteStore.Scope? {
        guard !hidesProtectedProfile, let serverProfile,
              let sectionID = UUID(uuidString: serverProfile.profile.id) else { return nil }
        return .init(account: serverProfile.session.account, section: sectionID)
    }

    private func profileViewKey(_ profile: TrainTrackProfile) -> String {
        let account = serverProfile?.session.account.uuidString ?? ""
        let leg = serverProfile?.automaticLeg == true ? (trainLeg?.key ?? "") : ""
        let owners = profile.compositeSegments.map { segment in
            "\(segment.owner.id):\(segment.owner.server?.version ?? -1):\(segment.owner.server?.axisHash ?? ""):" +
            "\(segment.ownerStartKm):\(segment.ownerEndKm)"
        }.joined(separator: "/")
        return [profile.id, account, leg, owners].joined(separator: "|")
    }

    private var profileContent: some View {
        Group {
            if let profile {
                ProfileExplorer(profile: profile, trainID: trainID, trainName: trainName,
                                routeID: routeID, initialSpeedCategory: initialSpeedCategory,
                                compositeAccount: hidesProtectedProfile ? nil : serverProfile?.session.account,
                                instruments: instruments, trainNumber: trainNumber, noteScope: authorizedNoteScope,
                                legTitle: automaticLegFit.flatMap { _ in trainLeg.map { ($0.from, $0.to) } },
                                legBounds: automaticLegFit.flatMap { fit in
                                    fit.lowerKm < fit.upperKm ? fit.lowerKm...fit.upperKm : nil
                                },
                                legReversed: automaticLegFit?.reversed == true,
                                legMismatch: trainLeg != nil && serverProfile?.fit?.matches == false,
                                goBack: { dismiss() }) { showSections = true }
                    .id(profileViewKey(profile))
            } else {
                VStack(spacing: 8) {
                    HStack { profileBackButton { dismiss() }; Spacer() }
                    VStack(spacing: 10) {
                        Image(systemName: "chart.xyaxis.line")
                            .font(.title2)
                            .foregroundStyle(DSColor.accent)
                            .accessibilityHidden(true)
                        Text("Профиль пути").font(.headline)
                            .accessibilityIdentifier("profile.empty")
                        if restoring != nil || awaitingTrainContext {
                            ProgressView(trainLeg == nil && !awaitingTrainContext ? "Открываем последний участок…" : "Ищем участок плеча…")
                        } else if let openingIssue {
                            Text(openingIssue).font(.subheadline).foregroundStyle(.secondary).multilineTextAlignment(.center)
                            Button("Повторить") { catalogRevision += 1 }
                        } else if case .unavailable? = displayedCatalog {
                            Text("Каталог участков не загрузился.").font(.subheadline).foregroundStyle(.secondary)
                            Button("Повторить") { catalogRevision += 1 }
                        } else {
                            Text("Выберите участок из каталога.")
                                .font(.subheadline)
                                .foregroundStyle(.secondary)
                                .multilineTextAlignment(.center)
                        }
                        Button { showSections = true } label: { Label("Выбрать участок", systemImage: "list.bullet") }
                            .buttonStyle(.borderedProminent).tint(DSColor.accent)
                            .accessibilityIdentifier("profile.openCatalog")
                    }
                    .frame(maxWidth: 480)
                    .frame(maxWidth: .infinity, maxHeight: .infinity)
                    if trainID != nil {
                        ProfileIconButton(title: "Длина поезда", icon: "tram", id: "profile.length") {
                            showEmptyLength = true
                        }
                    }
                }
                .padding(.horizontal, ProfileChrome.sideInset)
            }
        }
    }

    private var sectionLoader: ((ProfileCatalogItem) async throws -> TrainTrackProfile)? {
        guard loadServer != nil else { return nil }
        return { item in try await openServerSection(item) }
    }

    private var sectionPicker: some View {
        ProfileSectionPicker(profiles: profiles, selectedID: hidesProtectedProfile ? nil : profile?.id,
                             catalog: displayedCatalog,
                             retry: { catalogRevision += 1 },
                             selectAutomatic: trainLeg != nil && loadServer != nil && auth.isAuthorized &&
                                 serverProfile?.automaticLeg != true ? {
                                     completedRestore = nil
                                     serverProfile = nil
                                     selectedID = nil
                                     showSections = false
                                 } : nil,
                             loadServer: sectionLoader,
                             onServer: { _ in showSections = false }) { id in
            serverProfile = nil
            selectedID = id
            showSections = false
        }
    }

    private var activeCatalogRequest: CatalogRequest? {
        scenePhase == .active ? catalogRequest : nil
    }

    var body: some View {
        profileContent
        .frame(maxWidth: .infinity, maxHeight: .infinity)
        .padding(.top, ProfileChrome.topInset)
        .padding(.bottom, ProfileChrome.bottomInset)
        // A dismissed search/edit sheet must not leave the profile sized to the keyboard.
        .ignoresSafeArea(.keyboard, edges: .bottom)
        .background(DSColor.bg.ignoresSafeArea())
        .overlay {
            if hidesProtectedProfile { DSColor.bg.ignoresSafeArea() }
        }
        .accessibilityHidden(hidesProtectedProfile)
        .toolbar(.hidden, for: .navigationBar)
        .sheet(isPresented: $showEmptyLength) {
            if let trainID {
                ProfileLengthEditor(length: instruments.lengthOverrides[trainID]) { instruments.lengthOverrides[trainID] = $0 }
            }
        }
        .task(id: scenePhase == .active && auth.isAuthorized) {
            await verifySessions()
        }
        .task(id: activeCatalogRequest) {
            if let activeCatalogRequest { await refreshCatalog(activeCatalogRequest) }
        }
        .task(id: restoreRequest) { await restoreSection(restoreRequest) }
        .sheet(isPresented: $showSections) { sectionPicker }
        .onReceive(AuthSession.shared.$isAuthorized) { authorized in
            if !authorized {
                verifiedSession = nil
                serverProfile = nil
                completedCatalog = nil
                completedRestore = nil
                openingIssue = nil
                catalog = .loginRequired
            }
        }
        .onChange(of: scenePhase) { phase in
            if phase != .active { verifiedSession = nil }
        }
    }
}

private struct ProfileSectionPicker: View {
    let profiles: [TrainTrackProfile]
    let selectedID: String?
    let catalog: ProfileCatalogState?
    let retry: () -> Void
    let selectAutomatic: (() -> Void)?
    let loadServer: ((ProfileCatalogItem) async throws -> TrainTrackProfile)?
    let onServer: (TrainTrackProfile) -> Void
    let onSelect: (String) -> Void
    @Environment(\.dismiss) private var dismiss
    @State private var query = ""
    @ObservedObject private var auth = AuthSession.shared
    @State private var showSignIn = false
    @State private var needsSignIn = false
    @State private var serverRequest: ProfileCatalogItem?
    @State private var serverMessage: String?
    @Environment(\.scenePhase) private var scenePhase

    private var term: String { query.trimmingCharacters(in: .whitespacesAndNewlines) }

    private var filtered: [TrainTrackProfile] {
        term.isEmpty ? profiles : profiles.filter {
            $0.section.localizedCaseInsensitiveContains(term) ||
            $0.stations.contains { $0.name.localizedCaseInsensitiveContains(term) }
        }
    }

    private func displayName(_ name: String, length: Double) -> some View {
        VStack(alignment: .leading, spacing: 4) {
            Text(name).font(.body.weight(.medium)).foregroundStyle(DSColor.text)
            if length > 0 {
                Text("\(distance(length)) км").font(.subheadline).foregroundStyle(.secondary)
            }
        }
    }

    private var signInButton: some View {
        Button { showSignIn = true } label: {
            Label("Войти", systemImage: "person.crop.circle")
        }
        .accessibilityIdentifier("profile.signIn")
    }

    var body: some View {
        NavigationStack {
            List {
                if let selectAutomatic {
                    Section {
                        Button(action: selectAutomatic) {
                            Label("Подбирать по плечу", systemImage: "point.topleft.down.to.point.bottomright.curvepath")
                        }
                        .accessibilityIdentifier("profile.automaticLeg")
                    }
                }
                if !filtered.isEmpty {
                    Section("Участки") {
                        ForEach(filtered) { item in
                            Button { onSelect(item.id) } label: {
                                HStack(spacing: 12) {
                                    displayName(item.section, length: item.lengthKm)
                                    Spacer()
                                    if item.id == selectedID { Image(systemName: "checkmark").foregroundStyle(DSColor.accent) }
                                }
                                .contentShape(Rectangle())
                                .padding(.vertical, 4)
                            }
                            .buttonStyle(.plain)
                            .accessibilityAddTraits(item.id == selectedID ? .isSelected : [])
                            .accessibilityIdentifier("profile.section.\(item.id)")
                        }
                    }
                }
                if let catalog {
                    Section("Каталог сервера") {
                        switch catalog {
                        case .loading: ProgressView("Загрузка списка участков")
                        case .loginRequired:
                            Text("Войдите в аккаунт, чтобы увидеть список участков.").foregroundStyle(.secondary)
                            signInButton
                        case .unavailable:
                            Text("Не удалось загрузить список участков.").foregroundStyle(.secondary)
                            Button("Повторить", action: retry)
                        case let .ready(items):
                            let matches = term.isEmpty ? items : items.filter {
                                [$0.name, $0.fromStation, $0.toStation].contains { $0.localizedCaseInsensitiveContains(term) }
                            }
                            if matches.isEmpty { Text("Участки не найдены").foregroundStyle(.secondary) }
                            if let serverMessage {
                                Text(serverMessage).font(.subheadline).foregroundStyle(.secondary)
                                if needsSignIn {
                                    signInButton
                                } else {
                                    Button("Обновить список", action: retry)
                                }
                            }
                            ForEach(matches) { item in
                                Button {
                                    serverMessage = nil
                                    needsSignIn = false
                                    if loadServer == nil {
                                        serverMessage = "Загрузка с сервера недоступна."
                                    } else {
                                        serverRequest = item
                                    }
                                } label: {
                                    HStack {
                                        displayName(item.name, length: item.lengthKm)
                                        Spacer()
                                        if serverRequest?.id == item.id {
                                            ProgressView().accessibilityLabel("Загрузка профиля")
                                        } else {
                                            Image(systemName: item.id == selectedID ? "checkmark" : "chevron.right")
                                                .foregroundStyle(.secondary).accessibilityHidden(true)
                                        }
                                    }.contentShape(Rectangle())
                                }
                                .buttonStyle(.plain)
                                .disabled(serverRequest != nil)
                            }
                        }
                    }
                } else if filtered.isEmpty {
                    Text("Участки не найдены").foregroundStyle(.secondary)
                }
            }
            .searchable(text: $query, placement: .navigationBarDrawer(displayMode: .always), prompt: "Участок или станция")
            .navigationTitle("Участок профиля")
            .navigationBarTitleDisplayMode(.inline)
            .toolbar { ToolbarItem(placement: .cancellationAction) { Button("Закрыть") { dismiss() } } }
            .sheet(isPresented: $showSignIn) {
                NavigationStack {
                    ProfileView()
                        .toolbar {
                            ToolbarItem(placement: .cancellationAction) {
                                Button("Закрыть") { showSignIn = false }
                            }
                        }
                }
            }
            .onChange(of: auth.isAuthorized) { authorized in
                guard authorized else { return }
                serverMessage = nil
                needsSignIn = false
                showSignIn = false
            }
            .task(id: serverRequest?.id) {
                guard let item = serverRequest, let loadServer else { return }
                do {
                    let result = try await loadServer(item)
                    guard !Task.isCancelled, serverRequest?.id == item.id else { return }
                    serverRequest = nil
                    onServer(result)
                } catch {
                    guard !Task.isCancelled, serverRequest?.id == item.id else { return }
                    serverRequest = nil
                    let hint = error as? ServerProfileHint
                    if case .signIn? = hint { needsSignIn = true }
                    serverMessage = hint?.text ?? "Профиль не загрузился. Попробуйте ещё раз."
                }
            }
            .onChange(of: scenePhase) { phase in
                if phase == .background { serverRequest = nil }
            }
        }
    }
}

private struct ProfileExplorer: View {
    let sourceProfile: TrainTrackProfile
    let previewTrain: ProfileTrainFootprint?
    let trainID: String?
    let trainName: String?
    let routeID: String?
    let initialSpeedCategory: TrainTrackProfile.PermanentSpeedCategory
    let trainNumber: String?
    let noteScope: ProfileNoteStore.Scope?
    let compositeAccount: UUID?
    let legTitle: (String, String)?
    let legInitialReversed: Bool
    let legMismatch: Bool
    private let noteStore = ProfileNoteStore()
    private let routingSignals: [IosProfileRoutingSignal]
    private let routingDirections: [IosProfileRoutingDirection]
    private let compositeVoiceCoverage: CompositeDU61Voice?
    private let compositeRouting: [String: (signals: [IosProfileRoutingSignal], directions: [IosProfileRoutingDirection])]
    @ObservedObject var instruments: ProfileInstruments
    let goBack: () -> Void
    let chooseSection: () -> Void
    @Environment(\.verticalSizeClass) private var verticalSize
    @Environment(\.layoutDirection) private var layoutDirection
    @Environment(\.scenePhase) private var scenePhase
    @ObservedObject private var auth = AuthSession.shared
    @State private var warningSnapshot: WarningSnapshot?
    @State private var showVoiceSettings = false
    @StateObject private var liveVoice = ProfileLiveVoice()
    @State private var voiceTrain: ProfileVoiceTrainContext?
    @State private var loadedVoiceTrainScope: VoiceTrainScope?
    @AppStorage(ProfileVoicePreferences.storageKey) private var voicePreferences = Data()
    private let localWarningStore = ProfileLocalDU61Store()
    private enum WarningDestination: Hashable {
        case choosePlace(editing: UUID?)
        case editor(ProfileDU61Draft.Place, editing: UUID?)
    }
    @State private var warningPath: [WarningDestination] = []
    @State private var warningOwnerID: String?
    @State private var compositeLocalContext: WarningContext?
    @State private var compositeLocalEntries: [String: [ProfileLocalDU61Store.Entry]] = [:]
    @State private var localWarningReadScope: ProfileLocalDU61Store.Scope?
    @State private var localWarningEntries: [ProfileLocalDU61Store.Entry] = []
    @State private var localWarningError = false
    @State private var viewport: ProfileViewport
    @State private var pinchBase: ProfileViewport?
    @State private var panBase: ProfileViewport?
    @State private var followsTrain = true
    @State private var plottedGPSPosition: Double?
    @State private var gpsMotion: Task<Void, Never>?
    @Environment(\.accessibilityReduceMotion) private var reduceMotion
    @State private var cameraEdge: ProfileCameraEdge = .unknown
    @State private var cursorKm: Double?
    @StateObject private var gps = ProfileGPSMonitor()
    @State private var didCenterGPS = false
    @State private var showNextObject = false
    @State private var speedTrack: String?
    @State private var compositeTrackOverrides: [String: String] = [:]
    @State private var speedCategory: TrainTrackProfile.PermanentSpeedCategory?

    // No saved train/account is inferred when opening a profile from Home.
    @State private var manualLengthWithoutTrain: Int?
    @State private var notesForOpenSection: [ProfileInstruments.Note] = []
    @State private var storedNotes: [ProfileNoteStore.Entry] = []
    @State private var noteReadError = false
    @State private var syncNoteRevision = 0
    @State private var noteDeleteError = false
    @State private var measuring = false
    @State private var measurement = ProfileMeasurement()
    @State private var showDistance = false
    @State private var showClock = false
    @State private var pathNumber = 1
    @State private var toolSheet: ProfileToolSheet?
    @State private var pointEditorStartKm: Double?
    @State private var focusedNote: ProfileInstruments.Note?
    @State private var confirmRemoveNote = false

    init(profile: TrainTrackProfile, trainID: String?, trainName: String?,
         routeID: String?, initialSpeedCategory: TrainTrackProfile.PermanentSpeedCategory,
         compositeAccount: UUID? = nil, instruments: ProfileInstruments, trainNumber: String? = nil, noteScope: ProfileNoteStore.Scope? = nil,
         legTitle: (String, String)? = nil, legBounds: ClosedRange<Double>? = nil,
         legReversed: Bool = false, legMismatch: Bool = false, goBack: @escaping () -> Void,
         chooseSection: @escaping () -> Void) {
        sourceProfile = profile
        self.trainID = trainID
        self.trainName = trainName
        self.routeID = routeID
        self.initialSpeedCategory = initialSpeedCategory
        self.instruments = instruments
        self.trainNumber = trainNumber
        self.noteScope = noteScope
        self.compositeAccount = compositeAccount
        self.legTitle = legTitle
        self.legInitialReversed = legReversed
        self.legMismatch = legMismatch
        let routing = Self.routing(for: profile)
        self.routingSignals = routing.signals
        self.routingDirections = routing.directions
        var byOwner: [String: (signals: [IosProfileRoutingSignal], directions: [IosProfileRoutingDirection])] = [:]
        for segment in profile.compositeSegments where byOwner[segment.owner.id] == nil {
            byOwner[segment.owner.id] = Self.routing(for: segment.owner)
        }
        self.compositeRouting = byOwner
        self.compositeVoiceCoverage = profile.isCompositePreview ? CompositeDU61Voice(profile: profile) : nil
        self.goBack = goBack
        self.chooseSection = chooseSection
        var initialViewport = ProfileViewport(length: profile.lengthKm, bounds: legBounds, reversed: legReversed)
        #if DEBUG && targetEnvironment(simulator)
        let args = ProcessInfo.processInfo.arguments
        if let index = args.firstIndex(of: "-qaProfileTrain"),
           args.count - index >= 4, profile.id == args[index + 1],
           let km = Double(args[index + 2]), km.isFinite, (0...profile.lengthKm).contains(km),
           let length = Int(args[index + 3]), (1...5000).contains(length),
           profile.reading(at: km, reversed: false) != nil {
            previewTrain = .init(headKm: km, lengthM: length)
            initialViewport.zoom(by: profile.lengthKm / 6)
            initialViewport.pan(to: km - 2)
        } else {
            previewTrain = nil
        }
        #else
        previewTrain = nil
        #endif
        _viewport = State(initialValue: initialViewport)
    }

    private static func routing(for profile: TrainTrackProfile) -> (signals: [IosProfileRoutingSignal], directions: [IosProfileRoutingDirection]) {
        let signals = profile.objects.compactMap { object -> IosProfileRoutingSignal? in
            guard object.kind == .signal, let track = object.track, let facing = object.direction,
                  (-1...1).contains(facing) else { return nil }
            return .init(km: object.km, track: track, facing: Int32(facing))
        }
        let directions = (profile.server?.trackDirectionRules ?? []).map {
            IosProfileRoutingDirection(fromKm: $0.fromKm, toKm: $0.toKm, evenAxisDir: Int32($0.evenAxisDir))
        }
        return (signals, directions)
    }

    private var profile: TrainTrackProfile {
        // Alternative rail data below is synthetic and exists only in the demo.
        #if DEBUG
        if sourceProfile.isPreview && pathNumber == 2 {
            return .init(id: sourceProfile.id, section: sourceProfile.section, lengthKm: sourceProfile.lengthKm,
                         runs: sourceProfile.runs.map { run in
                .init(id: run.id, points: run.points.map { p in
                    .init(km: p.km, relativeHeightM: p.relativeHeightM + 1.8 * sin(p.km / 2))
                })
            }, gaps: sourceProfile.gaps, stations: sourceProfile.stations, isPreview: true)
        }
        #endif
        return sourceProfile
    }

    private var railScope: ProfileInstruments.RailScope {
        .init(sectionID: sourceProfile.id, trackLabel: sourceProfile.isPreview ? String(pathNumber) : speedTrack,
              axisRevision: sourceProfile.server?.version, trainID: trainID)
    }

    private var usesRailMileage: Bool { profile.server?.mileage.first?.axisKm == 0 }

    private func mileageDescription(at axisKm: Double) -> String {
        if usesRailMileage {
            return profile.absoluteMileage(at: axisKm).map { "\(distance($0)) км" } ?? "Километраж не указан"
        }
        return "\(distance(axisKm)) км от начала"
    }

    private var knownLength: Int? {
        if let trainID { return instruments.lengthOverrides[trainID] }
        return manualLengthWithoutTrain
    }
    private var sectionNotes: [ProfileInstruments.Note] {
        if profile.isPreview { return notesForOpenSection }
        guard noteScope != nil else { return [] }
        return storedNotes.compactMap { entry in
            entry.axisKm(on: profile).map {
                .init(id: entry.id, km: $0, text: entry.text, segment: entry.segmentName)
            }
        }
    }

    private struct NoteSyncRequest: Equatable {
        let scope: ProfileNoteStore.Scope
        let localRevision: Int
    }

    private var noteSyncRequest: NoteSyncRequest? {
        noteScope.map { .init(scope: $0, localRevision: syncNoteRevision) }
    }

    @MainActor private func syncNotes(_ request: NoteSyncRequest?) async {
        guard #available(iOS 17.0, *), let request else { return }
        let scope = request.scope
        let holder = IosViewModelHelper.shared.getAuthSessionHolder()
        while !Task.isCancelled {
            do {
                guard let token = try await holder.currentToken(),
                      let identity = IOSProtectedProfileClient.Identity(accessToken: token),
                      UUID(uuidString: identity.userID) == scope.account, !Task.isCancelled else { return }
                let pending = try noteStore.pending(scope)
                let snapshot = try await ProfileNoteSync.send(pending, section: scope.section, token: token)
                guard !Task.isCancelled, let current = try await holder.currentToken(),
                      let identity = IOSProtectedProfileClient.Identity(accessToken: current),
                      UUID(uuidString: identity.userID) == scope.account, !Task.isCancelled else { return }
                storedNotes = try noteStore.merge(snapshot, sent: pending, in: scope)
                noteReadError = false
                if pending.count == 8 {
                    try await Task.sleep(nanoseconds: 1_000_000_000)
                    continue
                }
            } catch {
                if Task.isCancelled { return }
                // Failed requests leave the local data and outbox unchanged.
            }
            try? await Task.sleep(nanoseconds: 30_000_000_000)
        }
    }

    private var canUseNotes: Bool { profile.isPreview || noteScope != nil }

    private func reloadNotes() {
        storedNotes = []
        noteReadError = false
        guard let noteScope else { return }
        do { storedNotes = try noteStore.read(noteScope) }
        catch { noteReadError = true }
    }

    private func saveNote(km: Double, text: String, segment: String?) -> Bool {
        let body = text.trimmingCharacters(in: .whitespacesAndNewlines)
        if profile.isPreview {
            notesForOpenSection.append(.init(km: km, text: body, segment: segment))
            return true
        }
        guard let noteScope, auth.isAuthorized, scenePhase == .active else { return false }
        do {
            storedNotes = try noteStore.add(.init(text: body, axisKm: km, segmentName: segment, profile: profile), to: noteScope)
            noteReadError = false
            syncNoteRevision += 1
            return true
        } catch { return false }
    }

    private func removeNote(_ note: ProfileInstruments.Note) {
        if profile.isPreview {
            notesForOpenSection.removeAll { $0.id == note.id }
        } else {
            guard let noteScope, auth.isAuthorized, scenePhase == .active else { return }
            do {
                storedNotes = try noteStore.remove(note.id, from: noteScope)
                syncNoteRevision += 1
            }
            catch { noteDeleteError = true; return }
        }
        toolSheet = nil
    }

    private var displayedTrain: ProfileTrainFootprint? {
        if let previewTrain { return previewTrain }
        guard let knownLength, (1...5000).contains(knownLength),
              let head = livePlotPosition ?? cursorKm,
              profile.reading(at: head, reversed: viewport.reversed) != nil else { return nil }
        return .init(headKm: head, lengthM: knownLength)
    }

    private var livePlotPosition: Double? {
        gps.state.position.map { plottedGPSPosition ?? $0 }
    }

    private var pointEditorReferenceKm: Double? {
        gps.state.position ?? cursorKm ?? previewTrain?.headKm
    }

    var body: some View {
        GeometryReader { geometry in
            let safe = geometry.safeAreaInsets
            let fullWidth = geometry.size.width + safe.leading + safe.trailing
            // Extend only single-row toolbars, well above and below the sensor housing.
            // Keep the middle inside the camera-side inset, but use the opposite side.
            if verticalSize == .compact && geometry.size.height >= 352 && fullWidth >= 640 &&
                max(safe.leading, safe.trailing) > 24 {
                landscapeLayout(middleInsets: landscapeMiddleInsets(safe),
                                toolbarInset: 12, clearsScreenCorners: true)
                    .ignoresSafeArea(.container, edges: .horizontal)
            } else if verticalSize == .compact {
                landscapeLayout(middleInsets: EdgeInsets(top: 0, leading: ProfileChrome.sideInset,
                                                          bottom: 0, trailing: ProfileChrome.sideInset),
                                toolbarInset: ProfileChrome.sideInset)
            } else {
                portraitLayout.padding(.horizontal, ProfileChrome.sideInset)
            }
        }
        .background {
            ProfileCameraEdgeReader { cameraEdge = $0 }
                .allowsHitTesting(false)
                .accessibilityHidden(true)
        }
        .onAppear { updateInstrumentScope(railScope) }
        .onChange(of: railScope) { scope in updateInstrumentScope(scope) }
        .onChange(of: gps.state.matchedPosition) { match in
            applyInstrumentPosition(match, scope: railScope)
        }
        .onChange(of: gps.state.voiceFix) { receiveVoiceFix($0) }
        .onChange(of: gps.state.status) { _ in
            if gps.state.voiceFix == nil { recordVoiceGPSWait() }
        }
        .onChange(of: voicePreferences) { _ in liveVoice.reset() }
        .onChange(of: showVoiceSettings) { _ in liveVoice.reset() }
        .onChange(of: viewport.reversed) { _ in liveVoice.reset() }
        .onChange(of: speedTrack) { _ in liveVoice.reset() }
        .onChange(of: activeSpeedCategory) { _ in liveVoice.reset() }
        .onChange(of: knownLength) { _ in liveVoice.reset() }
        .onChange(of: trainID) { _ in speedCategory = nil; liveVoice.reset() }
        .onAppear { updateGPS(scenePhase) }
        .onChange(of: compositeAccount) { _ in
            if sourceProfile.isCompositePreview { liveVoice.reset(); updateGPS(scenePhase) }
        }
        .onChange(of: scenePhase) { phase in
            if phase != .active { liveVoice.reset() }
            updateGPS(phase)
        }
        .onDisappear {
            liveVoice.reset()
            gpsMotion?.cancel()
            gps.stop(clearPosition: true)
            instruments.loseRailMatch(for: railScope)
        }
        .onChange(of: gps.state.position) { position in
            guard let position else {
                gpsMotion?.cancel()
                plottedGPSPosition = nil
                return
            }
            if !didCenterGPS && followsTrain {
                didCenterGPS = true
                viewport.zoom(by: profile.lengthKm / 6)
                viewport.follow(headKm: position, trainLengthMeters: knownLength)
            }
            moveToGPS(position)
        }
        .onChange(of: knownLength) { _ in
            if followsTrain, let position = gps.state.position { moveToGPS(position) }
        }
        .task(id: voiceTrainScope) { await loadVoiceTrain(voiceTrainScope) }
        .task(id: noteSyncRequest) { await syncNotes(noteSyncRequest) }
        .task(id: warningContext) { await refreshWarnings(warningContext) }
        .task(id: localWarningScope) { reloadLocalWarnings(localWarningScope) }
        .task(id: warningContext) { await reloadCompositeLocalWarnings(warningContext) }
        .onAppear { reloadNotes() }
        .onChange(of: noteScope) { scope in
            liveVoice.reset()
            reloadNotes()
            if scope == nil, !profile.isPreview {
                if toolSheet == .note || toolSheet == .savedNote { toolSheet = nil }
                focusedNote = nil
            }
        }
        .sheet(item: $toolSheet) { item in toolContent(item) }
        .fullScreenCover(isPresented: $showVoiceSettings) { ProfileVoicePanel(du61Only: sourceProfile.isCompositePreview) }
    }

    private struct VoiceTrainScope: Equatable {
        let account: UUID
        let route: String
        let train: String
    }

    private var voiceTrainScope: VoiceTrainScope? {
        guard scenePhase == .active, !showVoiceSettings, auth.isAuthorized,
              ProfileVoicePreferences.decode(voicePreferences).enabled,
              let account = noteScope?.account, let routeID, let trainID else { return nil }
        return .init(account: account, route: routeID, train: trainID)
    }

    @MainActor private func loadVoiceTrain(_ scope: VoiceTrainScope?) async {
        voiceTrain = nil
        loadedVoiceTrainScope = nil
        guard let scope else { return }
        while !Task.isCancelled {
            let context = try? await ProfileVoiceLocalData.shared.forTrain(routeId: scope.route, trainId: scope.train)
            guard !Task.isCancelled, voiceTrainScope == scope else { return }
            voiceTrain = context
            loadedVoiceTrainScope = scope
            do { try await Task.sleep(nanoseconds: 15_000_000_000) } catch { return }
        }
    }

    private func recordVoiceGPSWait() {
        #if DEBUG
        let status: String
        switch gps.state.status {
        case .idle: status = "idle"
        case .searching: status = "searching"
        case .disabled: status = "permission_denied"
        case .unavailable: status = "signal_lost"
        case .weak: status = "horizontal_accuracy_unavailable_or_low"
        case .unbound: status = "off_axis_or_ambiguous_match"
        case .noAxis: status = "section_has_no_gps_axis"
        case .good: status = "position_matched_but_same_fix_speed_not_usable; display_has_speed=\(gps.state.speedKmh != nil)"
        }
        ProfileVoiceDiagnostics.record("GPS", status)
        #endif
    }

    private func receiveVoiceFix(_ fix: ProfileGPSMonitor.VoiceFix?) {
        guard scenePhase == .active, !showVoiceSettings, auth.isAuthorized, !sourceProfile.isPreview,
              previewTrain == nil else {
            liveVoice.reset()
            return
        }
        let preferences = ProfileVoicePreferences.decode(voicePreferences)
        guard preferences.enabled else {
            ProfileVoiceDiagnostics.record("DU61", "master_disabled")
            liveVoice.reset()
            return
        }
        guard let fix else { recordVoiceGPSWait(); liveVoice.loseFix(); return }
        if sourceProfile.isCompositePreview {
            receiveCompositeVoiceFix(fix, preferences: preferences)
            return
        }
        guard let account = noteScope?.account, let metadata = sourceProfile.server else { liveVoice.reset(); return }
        // Use the same Android resolver as the chart, but at the live fix.
        // A base-track display fallback alone must not trigger a track-specific alert.
        let track = speedTrack(at: fix.axisKm, allowBaseFallback: false)
        let work = loadedVoiceTrainScope == voiceTrainScope ? voiceTrain : nil
        let scope = ProfileLiveVoice.Scope(section: sourceProfile.id, version: metadata.version, axisHash: metadata.axisHash,
            account: account, route: routeID, train: trainID, track: track, direction: viewport.reversed ? -1 : 1,
            category: activeSpeedCategory, length: knownLength, preferences: preferences,
            certifiedSpeed: work?.certifiedSpeedKmh?.intValue)
        liveVoice.accept(fix, scope: scope, profile: sourceProfile, localWarnings: visibleLocalWarnings,
                         journal: confirmedWarnings, work: work)
    }

    private func receiveCompositeVoiceFix(_ fix: ProfileGPSMonitor.VoiceFix, preferences: ProfileVoicePreferences) {
        let settings = preferences[.du61]
        let reversed = viewport.reversed
        guard followsTrain, toolSheet == nil, settings.enabled, let context = warningContext,
              let account = context.account, let coverage = compositeVoiceCoverage,
              coverage.hasTrack(at: fix.axisKm, reversed: reversed) else {
            liveVoice.loseFix()
            return
        }
        let warnings = coverage.warnings((confirmedWarnings ?? []) + compositeLocalLimits,
            at: fix.axisKm, reversed: reversed, leadMeters: settings.leadMeters, now: .now)
        // Keep one identity for this trip and shoulder, even when the owner/track label changes at a station.
        let scope = ProfileLiveVoice.Scope(section: sourceProfile.id, version: 0, axisHash: nil,
            account: account, route: context.routeID, train: context.trainID, track: nil,
            direction: reversed ? -1 : 1, category: initialSpeedCategory, length: nil,
            preferences: preferences, certifiedSpeed: nil)
        liveVoice.accept(fix, scope: scope, profile: sourceProfile, localWarnings: [],
                         journal: confirmedWarnings, work: nil, composite: (coverage, warnings))
    }

    private func updateInstrumentScope(_ scope: ProfileInstruments.RailScope) {
        instruments.selectRailScope(scope, isPreview: sourceProfile.isPreview)
        if !sourceProfile.isPreview { applyInstrumentPosition(gps.state.matchedPosition, scope: scope) }
    }

    private func applyInstrumentPosition(_ match: ProfileGPSMonitor.Match?, scope: ProfileInstruments.RailScope) {
        if let match, scenePhase == .active {
            instruments.acceptMatchedPosition(.init(scope: scope, axisKm: match.axisKm, timestamp: match.timestamp))
        } else {
            instruments.loseRailMatch(for: scope)
        }
    }

    private func updateGPS(_ phase: ScenePhase) {
        // Only while the profile is open and foreground; no upload, no background GPS.
        if phase == .active && !sourceProfile.isPreview && previewTrain == nil &&
            (!sourceProfile.isCompositePreview || compositeAccount != nil) {
            gps.start(axis: sourceProfile.compositeGPSAxis ?? sourceProfile.server?.gpsAxis)
        } else {
            gps.stop(clearPosition: sourceProfile.isCompositePreview && compositeAccount == nil)
            instruments.loseRailMatch(for: railScope)
        }
    }

    private func moveToGPS(_ newPosition: Double) {
        gpsMotion?.cancel()
        let start = plottedGPSPosition ?? newPosition
        let startFrom = viewport.from
        var destination = viewport
        if followsTrain { destination.follow(headKm: newPosition, trainLengthMeters: knownLength) }
        let destinationFrom = destination.from
        let span = viewport.span
        if reduceMotion || (abs(start - newPosition) < 0.001 && abs(startFrom - destinationFrom) < 0.001) {
            plottedGPSPosition = newPosition
            if followsTrain { viewport.pan(to: destinationFrom) }
            return
        }
        gpsMotion = Task { @MainActor in
            let time = ProcessInfo.processInfo.systemUptime
            while !Task.isCancelled {
                let fraction = min(1, (ProcessInfo.processInfo.systemUptime - time) / 0.42)
                let progress = fraction * fraction * (3 - 2 * fraction)
                plottedGPSPosition = start + (newPosition - start) * progress
                if followsTrain, viewport.span == span {
                    viewport.pan(to: startFrom + (destinationFrom - startFrom) * progress)
                }
                if fraction == 1 { return }
                try? await Task.sleep(nanoseconds: 33_000_000)
            }
        }
    }

    private func stopFollowingTrain() {
        followsTrain = false
        if sourceProfile.isCompositePreview { liveVoice.loseFix() }
    }

    private func resumeFollowingTrain() {
        guard let position = gps.state.position else { return }
        followsTrain = true
        cursorKm = nil
        if !didCenterGPS {
            didCenterGPS = true
            viewport.zoom(by: profile.lengthKm / 6)
        }
        moveToGPS(position)
    }

    private func landscapeMiddleInsets(_ safe: EdgeInsets) -> EdgeInsets {
        let cameraInset = max(safe.leading, safe.trailing) + ProfileChrome.sideInset
        guard cameraEdge != .unknown else {
            return EdgeInsets(top: 0, leading: cameraInset, bottom: 0, trailing: cameraInset)
        }
        let cameraOnLeading = (cameraEdge == .left) == (layoutDirection == .leftToRight)
        return EdgeInsets(top: 0, leading: cameraOnLeading ? cameraInset : 12,
                          bottom: 0, trailing: cameraOnLeading ? 12 : cameraInset)
    }

    private func landscapeLayout(middleInsets: EdgeInsets, toolbarInset: CGFloat,
                                 clearsScreenCorners: Bool = false) -> some View {
        VStack(spacing: 5) {
            ViewThatFits(in: .horizontal) {
                HStack(spacing: ProfileChrome.spacing) {
                    sectionHeader.frame(minWidth: 164)
                    zoomTools
                    upperTools.fixedSize(horizontal: true, vertical: false)
                }
                VStack(spacing: 4) {
                    sectionHeader
                    controlRow
                }
            }
            .padding(.horizontal, clearsScreenCorners ? 26 : toolbarInset)
            .padding(.top, clearsScreenCorners ? 4 : 0)
            mismatchBanner.padding(middleInsets)
            HStack(alignment: .top, spacing: 8) {
                chartCard
                speedCard.frame(width: 127)
            }
            .padding(middleInsets)
            HStack(spacing: ProfileChrome.spacing) {
                if !profile.isCompositePreview {
                    distanceToggle
                    clockToggle
                }
                detail
                if !profile.isCompositePreview { trainTools.fixedSize(horizontal: true, vertical: false) }
            }
            .padding(.horizontal, toolbarInset)
        }
        .frame(maxWidth: .infinity, maxHeight: .infinity)
    }

    private var portraitLayout: some View {
        VStack(spacing: 8) {
            sectionHeader
            controlRow
            mismatchBanner
            chartCard.frame(maxHeight: .infinity)
            HStack(alignment: .center, spacing: ProfileChrome.spacing) {
                speedField("Фактическая")
                Divider().frame(height: 58)
                if profile.isCompositePreview { compositeWarningSummary }
                else { profileSpeedSigns }
            }
            .padding(6)
            .background(DSColor.surface, in: RoundedRectangle(cornerRadius: 12))
            detail
            if !profile.isCompositePreview {
                HStack(spacing: ProfileChrome.spacing) {
                    distanceToggle
                    clockToggle
                    trainTools
                }
                .fixedSize(horizontal: false, vertical: true)
            }
        }
        .frame(maxWidth: .infinity, maxHeight: .infinity, alignment: .top)
    }

    private var sectionHeader: some View {
        HStack(spacing: ProfileChrome.spacing) {
            profileBackButton(goBack)
            sectionButton
            directionButton
        }
    }

    private var controlRow: some View {
        HStack(spacing: ProfileChrome.spacing) {
            zoomTools
            upperTools
        }
        .fixedSize(horizontal: true, vertical: false)
        .frame(maxWidth: .infinity, alignment: .center)
    }

    @ViewBuilder private var detail: some View {
        if measuring { measurementCard }
        else { readingCard }
    }

    @ViewBuilder private var mismatchBanner: some View {
        if profile.isCompositePreview {
            Text("Составное плечо · км от начала плеча")
                .font(.caption.weight(.medium))
                .foregroundStyle(.secondary)
                .frame(maxWidth: .infinity, alignment: .leading)
                .accessibilityIdentifier("profile.compositePreview")
        } else if legMismatch {
            Text("Этот участок не совпадает с плечом поезда. Его можно оставить или сменить.")
                .font(.caption.weight(.medium))
                .frame(maxWidth: .infinity, alignment: .leading)
                .padding(.horizontal, 10).padding(.vertical, 6)
                .background(Color.orange.opacity(0.16), in: RoundedRectangle(cornerRadius: 8))
                .accessibilityIdentifier("profile.legMismatch")
        }
    }

    private var displayedSectionTitle: String {
        guard let (from, to) = legTitle else { return profile.sectionTitle(reversed: viewport.reversed) }
        return viewport.reversed == legInitialReversed ? "Плечо: \(from) — \(to)" : "Плечо: \(to) — \(from)"
    }

    private var sectionButton: some View {
        Button(action: chooseSection) {
            HStack(spacing: ProfileChrome.spacing) {
                VStack(alignment: .leading, spacing: 2) {
                    Text(displayedSectionTitle)
                        .font(.subheadline.weight(.semibold))
                        .lineLimit(1)
                    if profile.isPreview {
                        Text("Тестовые данные")
                            .font(.caption2.weight(.medium)).foregroundStyle(.secondary)
                            .lineLimit(1)
                    }
                }
                Spacer(minLength: 0)
                Image(systemName: "chevron.up.chevron.down")
                    .font(.caption2.weight(.semibold)).foregroundStyle(.secondary)
                    .accessibilityHidden(true)
            }
            .foregroundStyle(DSColor.text)
            .padding(.horizontal, 8)
            .profileTile()
        }
        .buttonStyle(.plain)
        .accessibilityIdentifier("profile.chooseSection")
    }

    private var zoomTools: some View {
        HStack(spacing: ProfileChrome.spacing) {
            zoomButton("Уменьшить масштаб", icon: "minus", id: "profile.zoom.out",
                       factor: 1 / 1.5, enabled: viewport.canZoomOut)
            zoomButton("Увеличить масштаб", icon: "plus", id: "profile.zoom.in",
                       factor: 1.5, enabled: viewport.canZoomIn)
        }
    }

    private func zoomButton(_ title: String, icon: String, id: String,
                            factor: Double, enabled: Bool) -> some View {
        toolButton(title, icon: icon, id: id) {
            viewport.zoom(by: factor)
            if followsTrain, let position = gps.state.position { moveToGPS(position) }
        }
            .disabled(!enabled)
            .accessibilityValue("\(distance(viewport.span)) км")
    }

    private var speedCard: some View {
        VStack(spacing: 6) {
            speedField("Фактическая")
            Divider()
            if profile.isCompositePreview { compositeWarningSummary }
            else { profileSpeedSigns }
        }
        .padding(8)
        .frame(maxWidth: .infinity, maxHeight: .infinity)
        .background(DSColor.surface, in: RoundedRectangle(cornerRadius: 16))
    }

    private struct WarningContext: Equatable {
        let routeID: String
        let trainID: String
        let sectionID: String
        let revision: Int
        let account: UUID?
    }

    private struct WarningSnapshot {
        let context: WarningContext
        let limits: [TrainTrackProfile.TemporarySpeedLimit]
    }

    private var warningContext: WarningContext? {
        guard scenePhase == .active, auth.isAuthorized,
              let routeID, let trainID else { return nil }
        if profile.isCompositePreview {
            guard let compositeAccount, !profile.compositeSegments.isEmpty else { return nil }
            return .init(routeID: routeID, trainID: trainID, sectionID: profile.id, revision: 0, account: compositeAccount)
        }
        guard let version = profile.server?.version else { return nil }
        return .init(routeID: routeID, trainID: trainID, sectionID: profile.id, revision: version, account: noteScope?.account)
    }

    private var confirmedWarnings: [TrainTrackProfile.TemporarySpeedLimit]? {
        guard let warningSnapshot, warningSnapshot.context == warningContext else { return nil }
        return warningSnapshot.limits
    }

    private var localWarningScope: ProfileLocalDU61Store.Scope? {
        guard #available(iOS 17.0, *), auth.isAuthorized, scenePhase == .active else { return nil }
        if profile.isCompositePreview {
            guard let context = warningContext, let owner = warningOwner, let account = context.account,
                  let id = UUID(uuidString: owner.id) else { return nil }
            return .init(scope: .init(account: account, section: id),
                         routeID: context.routeID, trainID: context.trainID, reversed: warningOwnerReversed)
        }
        guard let noteScope else { return nil }
        return .init(scope: noteScope, routeID: routeID, trainID: trainID, reversed: viewport.reversed)
    }

    private var warningOwner: TrainTrackProfile? {
        guard profile.isCompositePreview else { return profile }
        return profile.compositeSegments.first { $0.owner.id == warningOwnerID }?.owner
    }

    private var warningOwnerReversed: Bool {
        guard profile.isCompositePreview,
              let segment = profile.compositeSegments.first(where: { $0.owner.id == warningOwnerID })
        else { return viewport.reversed }
        return viewport.reversed != segment.ownerReversed
    }

    private var compositeWarningOwners: [TrainTrackProfile] {
        var seen = Set<String>()
        return profile.compositeSegments.compactMap { seen.insert($0.owner.id).inserted ? $0.owner : nil }
    }

    @MainActor private func reloadCompositeLocalWarnings(_ context: WarningContext?) async {
        guard profile.isCompositePreview else { return }
        guard #available(iOS 17.0, *), let context, let account = context.account,
              let token = try? await IosViewModelHelper.shared.getAuthSessionHolder().currentToken(),
              let identity = IOSProtectedProfileClient.Identity(accessToken: token),
              UUID(uuidString: identity.userID) == account, !Task.isCancelled,
              context == warningContext else {
            if !Task.isCancelled, context == warningContext {
                compositeLocalContext = nil
                compositeLocalEntries = [:]
            }
            return
        }
        compositeLocalEntries = Dictionary(uniqueKeysWithValues: compositeWarningOwners.compactMap { owner in
            guard let id = UUID(uuidString: owner.id),
                  let scope = ProfileLocalDU61Store.Scope(scope: .init(account: account, section: id),
                      routeID: context.routeID, trainID: context.trainID, reversed: false),
                  let entries = try? localWarningStore.read(scope) else { return nil }
            return (owner.id, entries)
        })
        compositeLocalContext = context
    }

    private var compositeLocalLimits: [TrainTrackProfile.TemporarySpeedLimit] {
        guard compositeLocalContext != nil, compositeLocalContext == warningContext else { return [] }
        return compositeWarningOwners.flatMap { owner in
            (compositeLocalEntries[owner.id] ?? []).flatMap { entry -> [TrainTrackProfile.TemporarySpeedLimit] in
                guard entry.kind == .speed, entry.isCurrent(for: owner), let speed = entry.speed,
                      (1...200).contains(speed) else { return [] }
                if let track = entry.track {
                    guard ProfileDU61Draft.pathsOnBase(profile: owner, from: entry.fromAxis, to: entry.toAxis)
                        .contains(track) else { return [] }
                } else {
                    guard owner.server?.permanentSpeedTrackRanges.isEmpty == true else { return [] }
                }
                let limit = TrainTrackProfile.TemporarySpeedLimit(sectionID: owner.id, sectionVersion: entry.version,
                    track: entry.track ?? "", fromKm: entry.fromAxis, toKm: entry.toAxis, speedKmh: speed, direction: .both)
                return ProfileCompositeWarningProjection.projectCompositeLimit(limit, profile: profile, allowUnnumberedLocal: entry.track == nil)
            }
        }
    }

    private var visibleLocalWarnings: [ProfileLocalDU61Store.Entry] {
        guard let scope = localWarningScope, scope == localWarningReadScope else { return [] }
        return localWarningEntries
    }

    private var localReferenceLimits: [TrainTrackProfile.TemporarySpeedLimit] {
        visibleLocalWarnings.compactMap { entry in
            guard entry.kind == .speed, entry.isCurrent(for: profile), let track = entry.track, let speed = entry.speed,
                  (1...200).contains(speed),
                  ProfileDU61Draft.pathsOnBase(profile: profile, from: entry.fromAxis, to: entry.toAxis).contains(track) else { return nil }
            return .init(sectionID: profile.id, sectionVersion: entry.version, track: track,
                         fromKm: entry.fromAxis, toKm: entry.toAxis, speedKmh: speed,
                         direction: trainID == nil ? (viewport.reversed ? .decreasingAxis : .increasingAxis) : .both)
        }
    }

    private var referenceLimits: [TrainTrackProfile.TemporarySpeedLimit] {
        (confirmedWarnings ?? []) + localReferenceLimits
    }

    private var plottedSpeedWarnings: [ProfileWarningZone] {
        if profile.isCompositePreview {
            return compositeApplicableWarnings.map { .init(fromKm: $0.fromKm, toKm: $0.toKm, speed: $0.speedKmh) }
        }
        let track = chosenSpeedTrack
        let assigned = referenceLimits.filter { $0.track == track && $0.direction.applies(reversed: viewport.reversed) }
            .map { ProfileWarningZone(fromKm: $0.fromKm, toKm: $0.toKm, speed: $0.speedKmh) }
        // On base-axis profiles without a track inventory show only the user's
        // unnumbered zone; never pass it to the track-specific speed calculator.
        guard track == nil, availableSpeedTracks.isEmpty else { return assigned }
        let unnumbered = visibleLocalWarnings.compactMap { entry -> ProfileWarningZone? in
            guard entry.track == nil, entry.kind == .speed, entry.isCurrent(for: profile), let speed = entry.speed else { return nil }
            return .init(fromKm: entry.fromAxis, toKm: entry.toAxis, speed: speed)
        }
        return assigned + unnumbered
    }

    @MainActor private func reloadLocalWarnings(_ scope: ProfileLocalDU61Store.Scope?) {
        localWarningReadScope = scope
        localWarningEntries = []
        localWarningError = false
        guard let scope else { return }
        do { localWarningEntries = try localWarningStore.read(scope) }
        catch { localWarningError = true }
    }

    @MainActor private func isCurrentWarningAccount(_ scope: ProfileLocalDU61Store.Scope) async -> Bool {
        guard #available(iOS 17.0, *), !Task.isCancelled, scope == localWarningScope,
              let token = try? await IosViewModelHelper.shared.getAuthSessionHolder().currentToken(),
              let identity = IOSProtectedProfileClient.Identity(accessToken: token),
              UUID(uuidString: identity.userID) == scope.account, !Task.isCancelled,
              scope == localWarningScope else { return false }
        return true
    }

    @MainActor private func saveLocalWarning(_ entry: ProfileLocalDU61Store.Entry, scope: ProfileLocalDU61Store.Scope,
                                             editing: Bool) async -> Bool {
        guard await isCurrentWarningAccount(scope), let owner = warningOwner, entry.isCurrent(for: owner) else { return false }
        do {
            localWarningEntries = try editing ? localWarningStore.replace(entry, in: scope)
                : localWarningStore.add(entry, to: scope)
            localWarningReadScope = scope
            localWarningError = false
            if profile.isCompositePreview { await reloadCompositeLocalWarnings(warningContext) }
            return true
        } catch { return false }
    }

    @MainActor private func removeLocalWarning(_ id: UUID, scope: ProfileLocalDU61Store.Scope) async {
        guard await isCurrentWarningAccount(scope) else { return }
        do {
            localWarningEntries = try localWarningStore.remove(id, from: scope)
            localWarningReadScope = scope
            localWarningError = false
            if profile.isCompositePreview { await reloadCompositeLocalWarnings(warningContext) }
        } catch { localWarningError = true }
    }

    @MainActor private func refreshWarnings(_ context: WarningContext?) async {
        warningSnapshot = nil
        guard #available(iOS 17.0, *), let context else { return }
        while !Task.isCancelled {
            do {
                let found = try await ProfileDU61Journal.shared.load(routeID: context.routeID, trainID: context.trainID,
                                                                    profile: profile) {
                    guard let token = try await IosViewModelHelper.shared.getAuthSessionHolder().currentToken(),
                          let identity = IOSProtectedProfileClient.Identity(accessToken: token),
                          context.account.map({ UUID(uuidString: identity.userID) == $0 }) ?? true else { return nil }
                    return token
                }
                guard !Task.isCancelled, warningContext == context else { return }
                warningSnapshot = .init(context: context, limits: found)
            } catch {
                guard !Task.isCancelled, warningContext == context else { return }
                warningSnapshot = nil
            }
            try? await Task.sleep(nanoseconds: 60_000_000_000)
        }
    }

    private var availableSpeedTracks: [String] {
        if profile.isCompositePreview, let segment = compositeSegment(at: speedReferenceKm) {
            return segment.owner.manualSpeedTracks(at: compositeTrackPoint(segment, speedReferenceKm))
                .sorted { $0.localizedStandardCompare($1) == .orderedAscending }
        }
        let labels = profile.server?.permanentSpeedTrackRanges.flatMap(\.labels) ?? []
        return Set(labels).sorted { $0.localizedStandardCompare($1) == .orderedAscending }
    }

    private var activeSpeedCategory: TrainTrackProfile.PermanentSpeedCategory {
        speedCategory ?? initialSpeedCategory
    }

    private var chosenSpeedTrack: String? {
        if profile.isCompositePreview {
            return compositeSegment(at: speedReferenceKm).flatMap {
                compositeTrack($0, atOwnerKm: compositeTrackPoint($0, speedReferenceKm))
            }
        }
        return speedTrack(at: speedReferenceKm, allowBaseFallback: true)
    }

    private var manualTrackSelection: String? {
        guard profile.isCompositePreview else { return speedTrack }
        return compositeSegment(at: speedReferenceKm).flatMap { compositeTrackOverrides[$0.owner.id] }
    }

    private func selectTrack(_ label: String?) {
        if profile.isCompositePreview {
            if let segment = compositeSegment(at: speedReferenceKm) {
                compositeTrackOverrides[segment.owner.id] = label
            }
        } else {
            speedTrack = label
            if let label, let number = Int(label), number > 0 { pathNumber = number }
        }
    }

    private func compositeSegment(at km: Double) -> TrainTrackProfile.CompositeSegment? {
        let segments = profile.compositeSegments
        let point = viewport.reversed && km > 0 ? km.nextDown : km
        return segments.first { $0.startKm <= point && point < $0.endKm }
            ?? (point == segments.last?.endKm ? segments.last : nil)
    }

    private func compositeTrackPoint(_ segment: TrainTrackProfile.CompositeSegment, _ km: Double) -> Double {
        // Use the range entered in travel direction at an exact boundary.
        let point = segment.ownerKm(at: km)
        let reversed = viewport.reversed != segment.ownerReversed
        return max(0, min(segment.owner.lengthKm.nextDown, reversed ? point.nextDown : point))
    }

    private func compositeTrack(_ segment: TrainTrackProfile.CompositeSegment, atOwnerKm point: Double,
                                useManualSelection: Bool = true) -> String? {
        let owner = segment.owner
        let labels = owner.manualSpeedTracks(at: point)
        guard !labels.isEmpty, let server = owner.server,
              let range = server.permanentSpeedTrackRanges.first(where: { $0.fromKm <= point && point < $0.toKm })
        else { return nil }
        if useManualSelection, let manual = compositeTrackOverrides[owner.id], labels.contains(manual) { return manual }
        let rules = server.trackSelectionRanges.first {
            $0.fromKm <= point && point < $0.toKm && Set($0.labels) == Set(labels)
        }
        guard let routing = compositeRouting[owner.id] else { return nil }
        return IosProfileTrackResolver.shared.select(
            axisKm: point, fromKm: range.fromKm, toKm: range.toKm, labels: labels,
            baseTrack: nil, forwardDefaults: rules?.forwardDefaults ?? [:], reverseDefaults: rules?.reverseDefaults ?? [:],
            signals: routing.signals, directions: routing.directions, trainNumber: trainNumber,
            reversed: viewport.reversed != segment.ownerReversed, manual: nil
        )
    }

    private var compositeApplicableWarnings: [TrainTrackProfile.TemporarySpeedLimit] {
        let limits = (confirmedWarnings ?? []) + compositeLocalLimits
        let now = Date()
        return limits.filter { compositeWarningApplies($0, at: now) }
    }

    private func compositeWarningApplies(_ limit: TrainTrackProfile.TemporarySpeedLimit, at now: Date) -> Bool {
        guard limit.direction.applies(reversed: viewport.reversed),
              limit.activeFrom.map({ $0 <= now }) ?? true, limit.activeUntil.map({ now < $0 }) ?? true,
              !profile.gaps.contains(where: { $0.lowerBound < limit.toKm && limit.fromKm < $0.upperBound })
        else { return false }
        let overlapping = profile.compositeSegments.filter {
            $0.startKm + 0.000001 < limit.toKm && limit.fromKm + 0.000001 < $0.endKm
        }
        return !overlapping.isEmpty && overlapping.allSatisfy { compositeWarning(limit, matchesTrackOn: $0) }
    }

    private func compositeWarning(_ limit: TrainTrackProfile.TemporarySpeedLimit,
                                  matchesTrackOn segment: TrainTrackProfile.CompositeSegment) -> Bool {
        let a = segment.ownerKm(at: max(segment.startKm, limit.fromKm))
        let b = segment.ownerKm(at: min(segment.endKm, limit.toKm))
        let low = min(a, b), high = max(a, b)
        guard let metadata = segment.owner.server, low < high else { return false }
        if limit.track.isEmpty {
            return ProfileCompositeWarningProjection.hasConfirmedTrack("", from: low, to: high,
                profile: segment.owner, allowUnnumberedLocal: true)
        }
        var cuts: Set<Double> = [low, high]
        func add(_ a: Double, _ b: Double) {
            if low < a && a < high { cuts.insert(a) }
            if low < b && b < high { cuts.insert(b) }
        }
        for item in metadata.trackSelectionRanges { add(item.fromKm, item.toKm) }
        for item in metadata.permanentSpeedTrackRanges { add(item.fromKm, item.toKm) }
        for item in metadata.trackDirectionRules { add(item.fromKm, item.toKm) }
        let boundaries = cuts.sorted()
        return zip(boundaries, boundaries.dropFirst()).allSatisfy {
            compositeTrack(segment, atOwnerKm: ($0.0 + $0.1) / 2) == limit.track
        }
    }

    private var compositeWarningSummary: some View {
        let position = cursorKm ?? gps.state.position
        let direction = viewport.reversed ? -1.0 : 1.0
        let zones = position == nil ? [] : compositeApplicableWarnings
        let occupied = position.flatMap { km in
            zones.filter {
                viewport.reversed ? $0.fromKm < km && km <= $0.toKm : $0.fromKm <= km && km < $0.toKm
            }.map(\.speedKmh).min()
        }
        let upcoming = position.flatMap { km in
            zones.compactMap { limit -> TrainTrackProfile.UpcomingSpeed? in
                guard viewport.reversed ? limit.hasUpperEntry : limit.hasLowerEntry else { return nil }
                let entry = viewport.reversed ? limit.toKm : limit.fromKm
                let distance = direction * (entry - km)
                guard distance > 0.000001 else { return nil }
                return .init(axisKm: entry, distanceKm: distance, speedKmh: limit.speedKmh, isTemporary: true)
            }.min { ($0.distanceKm, $0.speedKmh ?? Int.max) < ($1.distanceKm, $1.speedKmh ?? Int.max) }
        }
        return VStack(spacing: 4) {
            Text("ДУ‑61 · справочно").font(.caption.weight(.semibold))
            if occupied != nil || upcoming != nil {
                HStack(spacing: 5) {
                    if let occupied { speedSign(occupied, size: 39, isTemporary: true) }
                    if let upcoming {
                        if occupied != nil {
                            Image(systemName: "arrow.right").font(.caption2).accessibilityHidden(true)
                        }
                        speedSign(upcoming.speedKmh, size: 39, isTemporary: true)
                            .accessibilityIdentifier("profile.speed.upcoming")
                    }
                }
            }
            if let upcoming {
                Text("Через " + upcoming.remainingDistanceLabel)
                    .font(.caption2.weight(.semibold)).accessibilityIdentifier("profile.speed.distance")
            } else if occupied == nil {
                Text(position == nil ? "Нет позиции" : confirmedWarnings == nil ? "Журнал недоступен" : "Нет подтверждённых зон")
                    .font(.caption2).foregroundStyle(.secondary)
            }
        }
        .multilineTextAlignment(.center)
        .frame(maxWidth: .infinity)
    }

    private func speedTrack(at axisKm: Double, allowBaseFallback: Bool) -> String? {
        // At a boundary, use the span entered in the selected direction.
        let reference = viewport.reversed && axisKm > 0 ? axisKm.nextDown : axisKm
        let availableHere = profile.manualSpeedTracks(at: reference)
        guard !availableHere.isEmpty,
              let server = profile.server,
              let range = server.permanentSpeedTrackRanges.first(where: { $0.fromKm <= reference && reference < $0.toKm })
        else { return nil }
        if let speedTrack, availableHere.contains(speedTrack) { return speedTrack }
        let rules = server.trackSelectionRanges.first {
            $0.fromKm <= reference && reference < $0.toKm && Set($0.labels) == Set(availableHere)
        }
        return IosProfileTrackResolver.shared.select(
            axisKm: reference, fromKm: range.fromKm, toKm: range.toKm, labels: availableHere,
            baseTrack: allowBaseFallback ? rules?.baseTrack : nil, forwardDefaults: rules?.forwardDefaults ?? [:],
            reverseDefaults: rules?.reverseDefaults ?? [:], signals: routingSignals,
            directions: routingDirections, trainNumber: trainNumber, reversed: viewport.reversed, manual: nil
        )
    }

    private var visiblePhysicalRange: ClosedRange<Double> {
        let a = viewport.km(at: viewport.axisRange.lowerBound)
        let b = viewport.km(at: viewport.axisRange.upperBound)
        return min(a, b)...max(a, b)
    }

    private var speedReferenceKm: Double {
        cursorKm ?? gps.state.position ?? viewport.km(at: (viewport.axisRange.lowerBound + viewport.axisRange.upperBound) / 2)
    }

    private func speedPreview(category: TrainTrackProfile.PermanentSpeedCategory) -> TrainTrackProfile.SpeedPreview? {
        guard let chosenSpeedTrack else { return nil }
        return profile.manualSpeedPreview(at: speedReferenceKm, track: chosenSpeedTrack, category: category,
                                          reversed: viewport.reversed, visibleAxisRange: visiblePhysicalRange,
                                          temporaryLimits: referenceLimits, trainLengthMeters: knownLength)
    }

    private var profileSpeedSigns: some View {
        let preview = speedPreview(category: activeSpeedCategory)
        let upcoming = preview?.upcoming
        let ringSize: CGFloat = upcoming == nil ? 46 : 36
        return VStack(spacing: 4) {
            HStack(spacing: 5) {
                Menu {
                    ForEach(TrainTrackProfile.PermanentSpeedCategory.allCases) { category in
                        let speed = speedPreview(category: category)?.currentKmh
                        let title = category.title + (speed.map { " · \($0) км/ч" } ?? "")
                        Button { speedCategory = category } label: {
                            if activeSpeedCategory == category { Label(title, systemImage: "checkmark") }
                            else { Text(title) }
                        }
                    }
                } label: {
                    speedSign(preview?.currentKmh, size: ringSize, isTemporary: false)
                        .frame(minWidth: 44, minHeight: 44)
                        .contentShape(Rectangle())
                }
                .buttonStyle(.plain)
                .accessibilityLabel("Справочная скорость. Выбрать тип поезда")
                .accessibilityValue(activeSpeedCategory.title + (preview?.currentKmh.map { ", \($0) км/ч" } ?? ", нет данных"))
                .accessibilityIdentifier("profile.speed.category")

                if let upcoming {
                    Image(systemName: "arrow.right")
                        .font(.caption2.weight(.semibold))
                        .foregroundStyle(.secondary)
                        .accessibilityHidden(true)
                    speedSign(upcoming.speedKmh, size: 44, isTemporary: upcoming.isTemporary)
                        .accessibilityIdentifier("profile.speed.upcoming")
                }
            }
            .animation(.easeInOut(duration: 0.18), value: upcoming != nil)
            Text(activeSpeedCategory.title)
                .font(.caption2)
                .foregroundStyle(.secondary)
                .multilineTextAlignment(.center)
                .fixedSize(horizontal: false, vertical: true)
            if (cursorKm != nil || gps.state.position != nil), let next = preview?.nearestChange {
                Text((next.isTemporary ? "ДУ‑61 через " : "Ещё ") + next.remainingDistanceLabel)
                    .font(.caption.weight(.semibold)).monospacedDigit()
                    .multilineTextAlignment(.center)
                    .accessibilityLabel((next.isTemporary ? "До временного ограничения ДУ‑61: "
                                         : "Постоянная скорость действует ещё ") + next.remainingDistanceLabel)
                    .accessibilityIdentifier(next.isTemporary ? "profile.speed.distance" : "profile.speed.remaining")
            }
            if preview?.currentKmh == nil {
                Text(chosenSpeedTrack == nil && !availableSpeedTracks.isEmpty ? "Выберите путь сверху" : "Нет данных")
                    .font(.caption2).foregroundStyle(.secondary)
                    .multilineTextAlignment(.center)
                    .fixedSize(horizontal: false, vertical: true)
            }
        }
        .frame(maxWidth: .infinity)
    }

    private func speedSign(_ kmh: Int?, size: CGFloat, isTemporary: Bool) -> some View {
        let signRed = Color(red: 0.84, green: 0.16, blue: 0.16)
        let signYellow = Color(red: 1, green: 0.82, blue: 0.34)
        return Text(kmh.map { String($0) } ?? "—")
            .font(.system(size: size * 0.36, weight: .bold, design: .monospaced))
            .foregroundStyle(kmh == nil ? Color.gray : .black)
            .frame(width: size, height: size)
            .background(isTemporary ? signYellow : .white, in: Circle())
            .overlay(Circle().strokeBorder(kmh == nil ? Color.gray.opacity(0.7) : signRed, lineWidth: 2.5))
            .accessibilityLabel((isTemporary ? "ДУ‑61, " : "") + (kmh.map { "\($0) км/ч" } ?? "Нет данных"))
    }

    private func speedField(_ title: String) -> some View {
        VStack(spacing: 6) {
            Text(title).font(.subheadline.weight(.semibold))
            if let speed = gps.state.speedKmh {
                HStack(alignment: .firstTextBaseline, spacing: 3) {
                    Text(speed.formatted()).font(.title2.monospacedDigit().weight(.bold))
                    Text("км/ч").font(.caption2.weight(.semibold))
                }
                .accessibilityLabel("Фактическая скорость по GPS: \(speed) километров в час")
                .accessibilityIdentifier("profile.speed.actual")
            } else {
                Text("Нет данных").font(.caption).foregroundStyle(.secondary)
                    .accessibilityIdentifier("profile.speed.actual")
            }
        }
        .frame(maxWidth: .infinity)
    }

    private var chartCard: some View {
        VStack(alignment: .leading, spacing: verticalSize == .compact ? 5 : 10) {
            chart
            if viewport.maxFrom > viewport.minFrom {
                Slider(value: Binding(get: { viewport.from }, set: {
                    guard abs(viewport.from - $0) > 0.000001 else { return }
                    stopFollowingTrain()
                    viewport.pan(to: $0)
                }),
                       in: viewport.minFrom...viewport.maxFrom) { Text("Положение окна профиля") }
                    .tint(DSColor.accent)
                    .accessibilityIdentifier("profile.pan")
            }
        }
        .padding(verticalSize == .compact ? 6 : 8)
        .background(DSColor.surface, in: RoundedRectangle(cornerRadius: 16))
        .overlay {
            if showDistance || showClock {
                ProfileInstrumentOverlay(instruments: instruments, trainLength: knownLength,
                                         showDistance: showDistance, showClock: showClock)
                    .transition(.opacity)
            }
        }
        .overlay(alignment: .topTrailing) {
            VStack(alignment: .trailing, spacing: 4) {
                if !followsTrain, !profile.isPreview {
                    Button(action: resumeFollowingTrain) {
                        Label("К поезду", systemImage: "location.fill")
                            .font(.subheadline.weight(.semibold))
                            .padding(.horizontal, 12).frame(minHeight: 44)
                            .foregroundStyle(DSColor.accent)
                            .background(DSColor.surface, in: Capsule())
                            .overlay(Capsule().strokeBorder(DSColor.accent.opacity(0.22)))
                    }
                    .buttonStyle(.plain)
                    .disabled(gps.state.position == nil)
                    .opacity(gps.state.position == nil ? 0.55 : 1)
                    .accessibilityIdentifier("profile.follow")
                }
                if let warning = gps.state.status.warning {
                Label(warning, systemImage: gps.state.status == .weak ? "antenna.radiowaves.left.and.right"
                                                                      : "location.slash")
                    .font(.caption2.weight(.semibold))
                    .foregroundStyle(DSColor.text)
                    .padding(.horizontal, 8).padding(.vertical, 5)
                    .background(DSColor.warning.opacity(0.22), in: Capsule())
                    .background(DSColor.surface, in: Capsule())
                    .allowsHitTesting(false)
                    .accessibilityIdentifier("profile.gps.status")
                }
            }
            .padding(8)
        }
    }

    private func profilePlotInteraction(frame: CGRect) -> some View {
        ProfilePlotTouchView(
            tap: { fraction in
                select(viewport.km(at: viewport.from + min(1, max(0, fraction)) * viewport.span))
            },
            hold: { fraction in
                openNote(at: viewport.km(at: viewport.from + min(1, max(0, fraction)) * viewport.span))
            },
            pan: { fraction in
                guard viewport.maxFrom > viewport.minFrom, pinchBase == nil else { return }
                if panBase == nil {
                    stopFollowingTrain()
                    panBase = viewport
                }
                if let panBase { viewport = panBase.dragged(by: fraction, plotWidth: 1) }
            },
            endPan: { panBase = nil },
            pinch: { factor, anchor in
                stopFollowingTrain()
                let base = pinchBase ?? viewport
                pinchBase = base
                viewport = base.zoomed(by: factor, anchor: anchor)
            },
            endPinch: { pinchBase = nil }
        )
        .frame(width: frame.width, height: frame.height + 12)
        .position(x: frame.midX, y: frame.midY)
    }

    private let gradeStripHeight: CGFloat = 38
    private let stationBandHeight: CGFloat = 18

    private var chart: some View {
        let range = viewport.axisRange
        let visibleRuns = profile.runs.map { (id: $0.id, points: viewport.visibleRun($0)) }
        let heights = visibleRuns.flatMap(\.points).map(\.relativeHeightM)
        let floor = min(0, heights.min() ?? 0)
        let peak = max(floor, heights.max() ?? 0)
        let verticalDomain = ProfileKilometerGrid.slopeDomain(floor: floor, peak: peak)
        let ticks = ProfileKilometerGrid.ticks(profile: profile, viewport: viewport, usesRailMileage: usesRailMileage)
        let rulerHeight = ProfileMileageRuler.height
        let lowerBandsHeight = gradeStripHeight + rulerHeight
        let zones = plottedSpeedWarnings.filter { $0.visibleSpan(in: viewport) != nil }
        let stationInset = profile.stations.isEmpty ? 0 : stationBandHeight
        let warningInset = zones.isEmpty ? 0 : ProfileWarningZonesLayer.labelBandHeight
        return Chart {
            ForEach(profile.gaps, id: \.lowerBound) { gap in
                let screen = viewport.axis(for: gap)
                let lo = max(range.lowerBound, screen.lowerBound)
                let hi = min(range.upperBound, screen.upperBound)
                if lo < hi {
                    RectangleMark(xStart: .value("Начало", lo), xEnd: .value("Конец", hi))
                        .foregroundStyle(.gray.opacity(0.16)).accessibilityHidden(true)
                }
            }
            ForEach(visibleRuns, id: \.id) { run in
                ForEach(run.points) { point in
                    AreaMark(x: .value("Расстояние", point.km),
                             yStart: .value("Основание", floor),
                             yEnd: .value("Высота", point.relativeHeightM),
                             series: .value("Непрерывный участок", run.id))
                        .foregroundStyle(DSColor.accent.opacity(0.17))
                        .accessibilityHidden(true)
                    LineMark(x: .value("Расстояние", point.km), y: .value("Высота", point.relativeHeightM),
                             series: .value("Непрерывный участок", run.id))
                        .foregroundStyle(DSColor.text)
                        .lineStyle(StrokeStyle(lineWidth: 2.5, lineCap: .round, lineJoin: .round))
                }
            }
            ForEach(markedAxes, id: \.self) { x in
                if range.contains(x) {
                    RuleMark(x: .value("Метка", x))
                        .foregroundStyle(measuring ? DSColor.warning : DSColor.accent)
                        .lineStyle(StrokeStyle(lineWidth: 1.5))
                }
            }
        }
        .chartXScale(domain: range, range: .plotDimension(startPadding: 0, endPadding: 0))
        .chartYScale(domain: verticalDomain, range: .plotDimension(startPadding: lowerBandsHeight,
                          endPadding: stationInset + warningInset
                              + (profile.objects.isEmpty && sectionNotes.isEmpty ? 0 : 42)))
        .chartXAxis {
            AxisMarks(values: ticks.map(\.axis)) { _ in
                AxisGridLine()
            }
        }
        .chartYAxis {
            AxisMarks(values: .automatic(desiredCount: 4)) { _ in
                AxisGridLine()
            }
        }
        .chartOverlay { proxy in
            GeometryReader { geo in
                let frame = plotFrame(proxy, in: geo)
                ZStack(alignment: .topLeading) {
                    if !zones.isEmpty {
                        ProfileWarningZonesLayer(zones: zones, viewport: viewport, plot: frame,
                                                 labelTop: stationInset, lowerInset: lowerBandsHeight)
                    }
                    if frame.width > 0, frame.height >= lowerBandsHeight {
                        gradeStrip(proxy: proxy, plot: frame)
                            .position(x: frame.midX, y: frame.maxY - rulerHeight - gradeStripHeight / 2)
                        ProfileMileageRuler(profile: profile, viewport: viewport, usesRailMileage: usesRailMileage)
                            .frame(width: frame.width)
                            .position(x: frame.midX, y: frame.maxY - rulerHeight / 2)
                    }
                    stationLayer(proxy: proxy, plot: frame, range: range, lowerInset: lowerBandsHeight)
                    if let origin = instruments.distanceStartKm,
                       range.contains(viewport.axis(at: origin)),
                       let x = proxy.position(forX: viewport.axis(at: origin)) {
                        Path { path in
                            path.move(to: CGPoint(x: frame.minX + x, y: frame.minY + stationBandHeight))
                            path.addLine(to: CGPoint(x: frame.minX + x, y: frame.maxY))
                        }
                        .stroke(DSColor.text, style: StrokeStyle(lineWidth: 1.5, dash: [4, 3]))
                        .allowsHitTesting(false).accessibilityHidden(true)
                    }
                    railwayObjectLayer(proxy: proxy, plot: frame, range: range)
                    noteMarkerLayer(proxy: proxy, plot: frame, range: range)
                    if let km = livePlotPosition ?? gps.state.lastKnownPosition, range.contains(viewport.axis(at: km)),
                       let reading = profile.reading(at: km, reversed: viewport.reversed),
                       let x = proxy.position(forX: viewport.axis(at: km)),
                       let y = proxy.position(forY: reading.heightM) {
                        let head = CGPoint(x: frame.minX + x, y: frame.minY + y)
                        let isOld = gps.state.position == nil
                        let markerColor: Color = isOld ? .secondary : DSColor.accent
                        Path { path in
                            path.move(to: head)
                            path.addLine(to: CGPoint(x: head.x, y: frame.maxY - lowerBandsHeight))
                        }.stroke(markerColor, style: StrokeStyle(lineWidth: 1.5, dash: [4, 3]))
                            .allowsHitTesting(false).accessibilityHidden(true)
                        if displayedTrain == nil || isOld {
                            Circle().fill(isOld ? DSColor.surface : markerColor)
                                .overlay(Circle().strokeBorder(isOld ? markerColor : DSColor.surface, lineWidth: 2))
                                .frame(width: 14, height: 14).position(head)
                                .allowsHitTesting(false)
                                .accessibilityLabel(isOld ? "Последняя позиция по GPS" : "Позиция по GPS")
                                .accessibilityIdentifier("profile.gps.marker")
                        }
                    }
                    if let displayedTrain {
                        trainFootprintLayer(displayedTrain, proxy: proxy, plot: frame, range: range)
                    }
                    if frame.width > 0, frame.height > 0 {
                        profilePlotInteraction(frame: frame)
                    }
                }
            }
        }
        .frame(minHeight: 50, maxHeight: .infinity)
        .layoutPriority(-1)
        .accessibilityLabel("График профиля, расстояние в километрах, относительная высота в метрах")
        .accessibilityHint(profile.gaps.contains { viewport.axis(for: $0).overlaps(range) }
                           ? "Серые зоны обозначают отсутствие замеров." : "")
        .accessibilityIdentifier("profile.chart")
        .accessibilityAction(named: Text("Новая заметка")) {
            openNote(at: cursorKm ?? viewport.km(at: viewport.from + viewport.span / 2))
        }
        .accessibilityAdjustableAction { direction in
            let current = cursorKm.map { viewport.axis(at: $0) } ?? viewport.from
            let step = max(0.1, viewport.span / 10)
            switch direction {
            case .increment: select(viewport.km(at: min(range.upperBound, current + step)))
            case .decrement: select(viewport.km(at: max(range.lowerBound, current - step)))
            @unknown default: break
            }
        }
    }

    private func stationLayer(proxy: ChartProxy, plot: CGRect, range: ClosedRange<Double>, lowerInset: CGFloat) -> some View {
        let stations = profile.stations.compactMap { station -> (x: CGFloat, name: String)? in
            let axis = viewport.axis(at: station.km)
            guard range.contains(axis), let x = proxy.position(forX: axis) else { return nil }
            return (plot.minX + x, station.name)
        }.sorted { $0.x < $1.x }
        return ProfileStationLayer(stations: stations, plot: plot, bandHeight: stationBandHeight, lowerInset: lowerInset)
    }

    private func trainFootprintLayer(_ train: ProfileTrainFootprint, proxy: ChartProxy,
                                     plot: CGRect, range: ClosedRange<Double>) -> some View {
        let span = train.displayRange(in: viewport)
        let runs = train.visibleRuns(profile: profile, viewport: viewport)
        return Canvas { context, _ in
            var body = Path()
            func point(_ axis: Double, _ height: Double) -> CGPoint? {
                guard let x = proxy.position(forX: axis), let y = proxy.position(forY: height) else { return nil }
                return CGPoint(x: plot.minX + x, y: plot.minY + y)
            }
            for run in runs {
                let points = run.compactMap { point($0.km, $0.relativeHeightM) }
                guard let first = points.first, points.count > 1 else { continue }
                body.move(to: first)
                for next in points.dropFirst() { body.addLine(to: next) }
            }
            context.clip(to: Path(plot))
            context.stroke(body, with: .color(DSColor.accent),
                           style: .init(lineWidth: 6, lineCap: .round, lineJoin: .round))
            for axis in [span.lowerBound, span.upperBound] where range.contains(axis) {
                guard let reading = profile.reading(at: viewport.km(at: axis), reversed: viewport.reversed),
                      let position = point(axis, reading.heightM) else { continue }
                var tick = Path()
                tick.move(to: position)
                tick.addLine(to: CGPoint(x: position.x, y: plot.maxY))
                context.stroke(tick, with: .color(DSColor.accent), lineWidth: 1.5)
            }
            let head = span.upperBound
            if range.contains(head), let reading = profile.reading(at: train.headKm, reversed: viewport.reversed),
               let p = point(head, reading.heightM) {
                context.fill(Path(ellipseIn: CGRect(x: p.x - 6, y: p.y - 6, width: 12, height: 12)),
                             with: .color(DSColor.accent))
                if gps.state.position == nil {
                    var arrow = Path()
                    arrow.move(to: CGPoint(x: p.x + 8, y: p.y - 4.5))
                    arrow.addLine(to: CGPoint(x: p.x + 15, y: p.y))
                    arrow.addLine(to: CGPoint(x: p.x + 8, y: p.y + 4.5))
                    arrow.closeSubpath()
                    context.fill(arrow, with: .color(DSColor.accent))
                }
            }
        }
        .allowsHitTesting(false)
        .accessibilityHidden(true)
    }

    private func gradeStrip(proxy: ChartProxy, plot: CGRect) -> some View {
        let cells = ProfileGradeCell.visibleCells(profile: profile, viewport: viewport)
        let gaps = profile.gaps.map { viewport.axis(for: $0) }
        let range = viewport.axisRange
        let cursor = cursorKm.map { viewport.axis(at: $0) }
        return Canvas { context, size in
            let ink = DSColor.text.opacity(0.56)
            let divider = DSColor.text.opacity(0.13)
            var separators = Path()
            var slopes = Path()
            let top: CGFloat = 14
            let bottom = size.height - 14
            func x(_ axis: Double) -> CGFloat {
                proxy.position(forX: axis) ?? CGFloat((axis - range.lowerBound) / viewport.span) * size.width
            }
            func label(_ value: String, x: CGFloat, y: CGFloat, width: CGFloat, color: Color) {
                guard width >= 16 else { return }
                let text = context.resolve(Text(value)
                    .font(.system(size: 10, weight: .medium, design: .monospaced))
                    .foregroundColor(color))
                if text.measure(in: size).width + 4 <= width {
                    context.draw(text, at: CGPoint(x: x, y: y))
                }
            }
            for gap in gaps where gap.overlaps(range) {
                let left = x(max(gap.lowerBound, range.lowerBound))
                let right = x(min(gap.upperBound, range.upperBound))
                context.fill(Path(CGRect(x: left, y: 0, width: max(0, right - left), height: size.height)),
                             with: .color(.gray.opacity(0.16)))
            }
            var previous: ProfileGradeCell?
            for cell in cells {
                let left = x(cell.visible.lowerBound), right = x(cell.visible.upperBound)
                let width = right - left
                guard width >= 1 else { continue }
                if let cursor, cell.full.lowerBound <= cursor, cursor < cell.full.upperBound {
                    context.fill(Path(CGRect(x: left, y: 0, width: width, height: size.height)),
                                 with: .color(DSColor.accent.opacity(0.12)))
                }
                let startY = top + CGFloat(cell.level(at: cell.visible.lowerBound)) * (bottom - top)
                let endY = top + CGFloat(cell.level(at: cell.visible.upperBound)) * (bottom - top)
                if let previous, abs(previous.full.upperBound - cell.full.lowerBound) < 1e-8 {
                    let previousY = top + CGFloat(previous.level(at: previous.full.upperBound)) * (bottom - top)
                    slopes.move(to: CGPoint(x: left, y: previousY))
                    slopes.addLine(to: CGPoint(x: left, y: startY))
                }
                slopes.move(to: CGPoint(x: left, y: startY))
                slopes.addLine(to: CGPoint(x: right, y: endY))
                separators.move(to: CGPoint(x: left, y: 0))
                separators.addLine(to: CGPoint(x: left, y: size.height))
                label(cell.gradeLabel, x: (left + right) / 2, y: 7, width: width, color: DSColor.text)
                label(String(cell.lengthM), x: (left + right) / 2,
                      y: size.height - 7, width: width, color: DSColor.text.opacity(0.64))
                previous = cell
            }
            for y in [CGFloat(0.5), size.height - 0.5] {
                separators.move(to: CGPoint(x: 0, y: y))
                separators.addLine(to: CGPoint(x: size.width, y: y))
            }
            context.stroke(separators, with: .color(divider), lineWidth: 1)
            context.stroke(slopes, with: .color(ink), lineWidth: 1)
        }
        .frame(width: plot.width, height: gradeStripHeight)
        .background(DSColor.surface)
        .clipped()
        .allowsHitTesting(false)
        .accessibilityLabel("Уклоны в промилле, длины отрезков в метрах")
        .accessibilityIdentifier("profile.grades")
    }

    private let markerStemLength: CGFloat = 6

    private struct ObjectPlacement: Identifiable {
        let object: TrainTrackProfile.TrackObject
        let box: CGRect
        let lineY: CGFloat?
        var id: Int { object.id }
    }

    private var visibleRailwayObjects: [TrainTrackProfile.TrackObject] {
        guard profile.isCompositePreview else {
            return profile.objects.filter { !$0.isReference || profile.showsReference($0, reversed: viewport.reversed, manualTrack: speedTrack) }
        }
        var displayed = profile.objects.filter { !$0.isReference }
        var nextID = (displayed.map(\.id).max() ?? -1) + 1
        let last = profile.compositeSegments.count - 1
        for (index, segment) in profile.compositeSegments.enumerated() {
            let reversed = viewport.reversed != segment.ownerReversed
            let manual = compositeTrackOverrides[segment.owner.id]
            for object in segment.owner.objects where object.isReference && segment.ownerRange.contains(object.km) {
                let km = segment.shoulderKm(at: object.km)
                guard (index == last || km < segment.endKm),
                      segment.owner.showsReference(object, reversed: reversed, manualTrack: manual) else { continue }
                let direction = object.direction.map { segment.ownerReversed ? -$0 : $0 }
                displayed.append(.init(id: nextID, kind: object.kind, km: km, name: object.name, track: nil,
                                       direction: direction, trackLabel: object.trackLabel))
                nextID += 1
            }
        }
        return displayed
    }

    private func placeRailwayObjects(proxy: ChartProxy, plot: CGRect,
                                     range: ClosedRange<Double>) -> [ObjectPlacement] {
        let visible = visibleRailwayObjects.compactMap { object -> ObjectPlacement? in
            let axis = viewport.axis(at: object.km)
            guard object.isVisible(reversed: viewport.reversed), range.contains(axis),
                  let x = proxy.position(forX: axis) else { return nil }
            let reading = profile.reading(at: object.km, reversed: viewport.reversed)
            let lineY = reading.flatMap { proxy.position(forY: $0.heightM) }.map { plot.minY + $0 }
            let size = ProfileObjectSymbol(object: object, reversed: viewport.reversed).markerSize
            guard let box = ProfileReferenceMarkerGeometry.box(
                centerX: plot.minX + x, lineY: lineY, size: size, plot: plot,
                stem: markerStemLength, referenceBandInset: gradeStripHeight + ProfileMileageRuler.height,
                allowsReferenceBand: object.isReference && reading == nil
            ) else { return nil }
            return ObjectPlacement(object: object, box: box, lineY: lineY)
        }.sorted { a, b in
            if a.object.isReference != b.object.isReference { return !a.object.isReference }
            let aIsSignal = a.object.kind == .signal
            let bIsSignal = b.object.kind == .signal
            if aIsSignal != bIsSignal { return !aIsSignal }
            if a.box.midX != b.box.midX { return a.box.midX < b.box.midX }
            return a.object.id < b.object.id
        }

        // At wide zoom, keep important signs readable without lengthening stems or stacking rows.
        var placements: [ObjectPlacement] = []
        for mark in visible where !placements.contains(where: {
            $0.box.insetBy(dx: -2, dy: -2).intersects(mark.box)
        }) {
            placements.append(mark)
        }
        return placements
    }

    private func railwayObjectLayer(proxy: ChartProxy, plot: CGRect,
                                     range: ClosedRange<Double>) -> some View {
        ZStack(alignment: .topLeading) {
            ForEach(placeRailwayObjects(proxy: proxy, plot: plot, range: range)) { placement in
                let symbol = ProfileObjectSymbol(object: placement.object, reversed: viewport.reversed)
                if let lineY = placement.lineY {
                    Path { path in
                        path.move(to: CGPoint(x: placement.box.midX, y: placement.box.maxY))
                        path.addLine(to: CGPoint(x: placement.box.midX, y: lineY))
                    }
                    .stroke(symbol.stemInk, lineWidth: 0.8)
                    .accessibilityHidden(true)
                }
                symbol
                    .position(x: placement.box.midX, y: placement.box.midY)
                    .accessibilityElement(children: .ignore)
                    .accessibilityLabel(placement.object.name.isEmpty || placement.object.name == placement.object.kind.title
                                        ? placement.object.kind.title : "\(placement.object.kind.title), \(placement.object.name)")
                    .accessibilityValue(mileageDescription(at: placement.object.km))
                    .accessibilityIdentifier("profile.marker.\(placement.object.kind.rawValue).\(placement.object.id)")
            }
        }
        .allowsHitTesting(false)
    }

    private func noteMarkerLayer(proxy: ChartProxy, plot: CGRect, range: ClosedRange<Double>) -> some View {
        let side = ProfileObjectSymbol.labeledSignalHeight
        return ZStack(alignment: .topLeading) {
            ForEach(sectionNotes) { note in
                let axis = viewport.axis(at: note.km)
                if range.contains(axis), let x = proxy.position(forX: axis),
                   let reading = profile.reading(at: note.km, reversed: viewport.reversed),
                   let y = proxy.position(forY: reading.heightM) {
                    let head = CGPoint(x: plot.minX + x, y: plot.minY + y)
                    let badge = CGRect(x: head.x - side / 2, y: head.y - markerStemLength - side,
                                       width: side, height: side)
                    if plot.insetBy(dx: 1, dy: 1).contains(badge) {
                        Path { path in
                            path.move(to: CGPoint(x: head.x, y: badge.maxY))
                            path.addLine(to: head)
                        }
                        .stroke(DSColor.accent, lineWidth: 0.8)
                        .accessibilityHidden(true)
                        Text("i")
                            .font(.system(size: 17, weight: .semibold))
                            .foregroundStyle(DSColor.accent)
                            .frame(width: side, height: side)
                            .background(DSColor.surface, in: RoundedRectangle(cornerRadius: 4))
                            .overlay(RoundedRectangle(cornerRadius: 4).strokeBorder(DSColor.accent))
                            .position(x: badge.midX, y: badge.midY)
                            .accessibilityLabel("Заметка")
                            .accessibilityValue(mileageDescription(at: note.km))
                            .accessibilityIdentifier("profile.marker.note.\(note.id)")
                            .accessibilityAddTraits(.isButton)
                            .accessibilityAction { openSavedNote(note) }
                    }
                }
            }
        }
        .allowsHitTesting(false)
    }

    private var markedAxes: [Double] {
        if measuring { return Array(Set([measurement.start, measurement.end].compactMap { $0 })).map { viewport.axis(at: $0) } }
        return cursorKm.map { [viewport.axis(at: $0)] } ?? []
    }

    private func plotFrame(_ proxy: ChartProxy, in geometry: GeometryProxy) -> CGRect {
        if #available(iOS 17.0, *), let anchor = proxy.plotFrame { return geometry[anchor] }
        return geometry[proxy.plotAreaFrame]
    }

    private var distanceToggle: some View {
        toolButton("Расстояние", icon: "ruler", id: "profile.distance.toggle", active: showDistance,
                   running: instruments.distancePhase == .running) {
            withAnimation(.easeInOut(duration: 0.16)) { showDistance.toggle() }
        }
    }

    private var clockToggle: some View {
        toolButton("Секундомер", icon: "clock", id: "profile.clock.toggle", active: showClock,
                   running: instruments.stopwatch == .running) {
            withAnimation(.easeInOut(duration: 0.16)) { showClock.toggle() }
        }
    }

    @ViewBuilder private var upperTools: some View {
        HStack(spacing: ProfileChrome.spacing) {
                if !availableSpeedTracks.isEmpty {
                    Menu {
                        if manualTrackSelection != nil {
                            Button { selectTrack(nil) } label: { Label("Автоматически", systemImage: "arrow.trianglehead.clockwise") }
                        }
                        ForEach(availableSpeedTracks, id: \.self) { track in
                            Button {
                                selectTrack(track)
                            } label: {
                                if chosenSpeedTrack == track { Label("Путь \(track)", systemImage: "checkmark") }
                                else { Text("Путь \(track)") }
                            }
                        }
                    } label: {
                        HStack(spacing: 4) {
                            Text(chosenSpeedTrack.map { "\($0) путь" } ?? "Путь").lineLimit(1)
                            Image(systemName: "chevron.down").font(.caption2.weight(.semibold))
                        }
                        .font(.subheadline.weight(.semibold))
                        .foregroundStyle(DSColor.accent)
                        .padding(.horizontal, 8)
                        .profileTile()
                    }
                    .buttonStyle(.plain)
                    .accessibilityLabel(chosenSpeedTrack.map { "Путь \($0)" } ?? "Выбрать путь")
                    .accessibilityIdentifier("profile.path")
                } else if profile.isPreview {
                    Menu {
                        Picker("Путь", selection: $pathNumber) {
                            Text("1 путь").tag(1)
                            Text("2 путь").tag(2)
                        }
                    } label: {
                        HStack(spacing: 4) {
                            Text("\(pathNumber)")
                            Image(systemName: "chevron.down").font(.caption2.weight(.semibold))
                        }
                        .font(.subheadline.weight(.semibold))
                        .foregroundStyle(DSColor.accent)
                        .profileTile(width: ProfileChrome.height)
                    }
                    .buttonStyle(.plain)
                    .accessibilityLabel("\(pathNumber) путь")
                    .accessibilityIdentifier("profile.path")
                }
                Button {
                    warningPath.removeAll()
                    warningOwnerID = compositeSegment(at: speedReferenceKm)?.owner.id ?? compositeWarningOwners.first?.id
                    toolSheet = .warnings
                    if sourceProfile.isCompositePreview { liveVoice.loseFix() }
                } label: {
                    Text("ДУ‑61")
                        .font(.subheadline.weight(.semibold))
                        .foregroundStyle(DSColor.accent)
                        .lineLimit(1).fixedSize(horizontal: true, vertical: false)
                        .padding(.horizontal, 8)
                        .profileTile()
                }
                .buttonStyle(.plain)
                .accessibilityIdentifier("profile.warnings")
                toolButton("Настройка голоса",
                           icon: ProfileVoicePreferences.decode(voicePreferences).enabled ? "speaker.wave.2" : "speaker.slash",
                           id: "profile.voice") { showVoiceSettings = true }
        }
    }

    private var trainTools: some View {
        HStack(spacing: ProfileChrome.spacing) {
            if verticalSize != .compact {
                VStack(alignment: .leading, spacing: 2) {
                    Text(trainName ?? "Поезд").font(.caption.weight(.semibold)).lineLimit(1)
                    Text(knownLength.map { "\($0) м" } ?? "Без длины")
                        .font(.caption2).foregroundStyle(.secondary).lineLimit(1)
                        .accessibilityIdentifier("profile.trainLength")
                }
                .foregroundStyle(DSColor.text)
                .padding(.horizontal, 6)
                .frame(maxWidth: .infinity, alignment: .leading)
                .profileTile()
            } else if let knownLength {
                Text("\(knownLength) м").font(.caption.weight(.semibold)).foregroundStyle(.secondary)
                    .padding(.horizontal, 8)
                    .profileTile()
                    .accessibilityIdentifier("profile.trainLength")
            }
            toolButton("Длина поезда", icon: "tram", id: "profile.length") { toolSheet = .length }
            toolButton("Уточнить километр", icon: "location", id: "profile.position") {
                pointEditorStartKm = pointEditorReferenceKm
                toolSheet = .position
            }
            toolButton("Новая заметка", icon: "note.text", id: "profile.note") {
                openNote(at: pointEditorReferenceKm)
            }
            .disabled(!canUseNotes)
            measureButton
        }
    }

    private func toolButton(_ title: String, icon: String, id: String, active: Bool = false,
                            running: Bool = false, action: @escaping () -> Void) -> some View {
        ProfileIconButton(title: title, icon: icon, id: id, active: active, running: running, action: action)
    }

    private func openSavedNote(_ note: ProfileInstruments.Note) {
        guard canUseNotes else { return }
        noteDeleteError = false
        focusedNote = note
        toolSheet = .savedNote
    }

    private func openNote(at axisKm: Double?) {
        guard toolSheet == nil, canUseNotes else { return }
        pointEditorStartKm = axisKm
        toolSheet = .note
    }

    @ViewBuilder private func toolContent(_ item: ProfileToolSheet) -> some View {
        switch item {
        case .length:
            ProfileLengthEditor(length: knownLength, forOpenSectionOnly: trainID == nil) { value in
                if let trainID { instruments.lengthOverrides[trainID] = value }
                else { manualLengthWithoutTrain = value }
            }
        case .position, .note:
            if item == .position || canUseNotes {
                ProfilePointEditor(profile: profile, isNote: item == .note, initialKm: pointEditorStartKm,
                                   noteReadError: noteReadError) { axis, text, segment in
                    if item == .note, !saveNote(km: axis, text: text, segment: segment) { return false }
                    cursorKm = axis
                    stopFollowingTrain()
                    viewport.center(on: viewport.axis(at: axis))
                    return true
                }
                .presentationDetents(item == .note ? [.medium, .large] : [.height(340), .large])
            }
        case .warnings:
            warningsSheet
        case .savedNote:
            if canUseNotes, let note = focusedNote {
                NavigationStack {
                    Form {
                        Text(note.text)
                        if let segment = note.segment { Text(segment).foregroundStyle(.secondary) }
                        Button("Удалить", role: .destructive) { confirmRemoveNote = true }
                        if noteDeleteError {
                            Text("Не удалось удалить заметку. Попробуйте ещё раз.").foregroundStyle(DSColor.warning)
                        }
                    }
                    .navigationTitle("Заметка")
                    .navigationBarTitleDisplayMode(.inline)
                    .toolbar { ToolbarItem(placement: .confirmationAction) { Button("Закрыть") { toolSheet = nil } } }
                    .confirmationDialog("Удалить заметку?", isPresented: $confirmRemoveNote, titleVisibility: .visible) {
                        Button("Удалить", role: .destructive) {
                            removeNote(note)
                        }
                        Button("Отмена", role: .cancel) {}
                    }
                }
            }
        }
    }

    private var directionButton: some View {
        toolButton("Сменить направление", icon: "arrow.left.arrow.right", id: "profile.direction",
                   active: viewport.reversed) {
            speedTrack = nil
            compositeTrackOverrides.removeAll()
            viewport.reverse()
            if followsTrain, let position = gps.state.position { moveToGPS(position) }
        }
            .accessibilityValue(viewport.reversed ? "Обратное" : "Прямое")
    }

    private var measureButton: some View {
        toolButton("Замер на графике", icon: "point.topleft.down.to.point.bottomright.curvepath",
                   id: "profile.measure", active: measuring) {
            measuring.toggle()
            measurement = ProfileMeasurement()
        }
    }

    private var warningsSheet: some View {
        let owner = warningOwner
        let options = owner.map { ProfileDU61Draft.Place.options(profile: $0, reversed: warningOwnerReversed) } ?? []
        let hasMileage = owner.map { ProfileMileageInput(profile: $0).usesRailwayMileage } ?? false
        return NavigationStack(path: $warningPath) {
            List {
                if profile.isCompositePreview {
                    Picker("Участок для добавления и правки", selection: $warningOwnerID) {
                        ForEach(compositeWarningOwners) { item in
                            Text(item.section).tag(Optional(item.id))
                        }
                    }
                    .accessibilityIdentifier("profile.du61.owner")
                }
                if localWarningScope != nil, hasMileage, !options.isEmpty {
                    NavigationLink(value: WarningDestination.choosePlace(editing: nil)) {
                        Label("Добавить предупреждение", systemImage: "plus.circle.fill")
                    }
                    .accessibilityIdentifier("profile.du61.add")
                } else {
                    Text(!hasMileage ? "На участке нет километровой привязки." :
                         options.isEmpty ? "На участке нет размеченных станций и перегонов." :
                         "Для добавления нужен вход в аккаунт и открытый профиль.")
                        .font(.footnote).foregroundStyle(.secondary)
                }
                #if DEBUG
                if let log = ProfileVoiceDiagnostics.output, FileManager.default.fileExists(atPath: log.path) {
                    Section {
                        ShareLink(item: log) { Label("Поделиться журналом озвучки", systemImage: "square.and.arrow.up") }
                    } footer: {
                        Text("Диагностика хранится на этом устройстве. В журнале нет координат, имён и текста предупреждений.")
                    }
                }
                #endif
                Section("На этом устройстве") {
                    if localWarningError {
                        Text("Не удалось открыть или изменить локальные предупреждения.").foregroundStyle(DSColor.warning)
                    }
                    if visibleLocalWarnings.isEmpty {
                        Text("Нет добавленных предупреждений").foregroundStyle(.secondary)
                    }
                    ForEach(visibleLocalWarnings) { warning in
                        NavigationLink(value: warningDestination(for: warning)) {
                            VStack(alignment: .leading, spacing: 4) {
                                Label(warning.title, systemImage: "exclamationmark.triangle")
                                    .foregroundStyle(DSColor.warning)
                                Text(warning.place + (warning.track.map { " · Путь \($0)" } ?? ""))
                                    .font(.subheadline)
                                Text("\(du61Picket(warning.begin)) — \(du61Picket(warning.end))")
                                    .font(.caption).foregroundStyle(.secondary)
                                if !warning.note.isEmpty { Text(warning.note).font(.footnote) }
                                if owner.map({ warning.isCurrent(for: $0) }) != true {
                                    Text("Профиль обновился. Уточните место предупреждения.")
                                        .font(.footnote).foregroundStyle(DSColor.warning)
                                }
                            }
                        }
                        .accessibilityIdentifier("profile.du61.entry.\(warning.id.uuidString)")
                        .swipeActions(allowsFullSwipe: false) {
                            if let scope = localWarningScope {
                                Button("Удалить", role: .destructive) {
                                    Task { await removeLocalWarning(warning.id, scope: scope) }
                                }
                            }
                        }
                    }
                }
                if trainID != nil {
                    Section {
                        if let confirmedWarnings, !confirmedWarnings.isEmpty {
                            ForEach(Array(confirmedWarnings.enumerated()), id: \.offset) { _, warning in
                                VStack(alignment: .leading, spacing: 4) {
                                    Label("\(warning.speedKmh) км/ч", systemImage: "exclamationmark.triangle")
                                        .foregroundStyle(DSColor.warning)
                                    Text("Путь \(warning.track) · \(mileageDescription(at: warning.fromKm)) – \(mileageDescription(at: warning.toKm))")
                                        .font(.subheadline).foregroundStyle(.secondary)
                                }
                            }
                        } else {
                            Text(confirmedWarnings == nil ? "Журнал недоступен" : "Нет подтверждённых записей для участка")
                                .foregroundStyle(.secondary)
                        }
                    } header: {
                        Text("Журнал выбранного поезда")
                    } footer: {
                        Text("Локальные записи не меняют журнал и не заменяют официальные предупреждения.")
                    }
                }
            }
            .navigationTitle("Предупреждения ДУ‑61")
            .navigationBarTitleDisplayMode(.inline)
            .navigationDestination(for: WarningDestination.self) { destination in
                switch destination {
                case let .choosePlace(editing):
                    List(options) { place in
                        NavigationLink(value: WarningDestination.editor(place, editing: editing)) {
                            Label(place.name, systemImage: place.stationAxis == nil
                                  ? "point.topleft.down.to.point.bottomright.curvepath" : "train.side.front.car")
                        }
                    }
                    .navigationTitle("Где действует")
                    .navigationBarTitleDisplayMode(.inline)
                case let .editor(place, editing):
                    let existing = editing.flatMap { id in visibleLocalWarnings.first { $0.id == id } }
                    if let scope = localWarningScope, let owner, editing == nil || existing != nil {
                        let suggestedTrack = !profile.isCompositePreview ? chosenSpeedTrack
                            : compositeSegment(at: speedReferenceKm)?.owner.id == owner.id ? chosenSpeedTrack : nil
                        ProfileDU61Editor(profile: owner, place: place, defaultTrack: suggestedTrack,
                                          existing: existing, onSaved: { warningPath.removeAll() }) {
                            await saveLocalWarning($0, scope: scope, editing: editing != nil)
                        }
                    } else {
                        Text("Предупреждение недоступно.").foregroundStyle(.secondary)
                    }
                }
            }
            .toolbar { ToolbarItem(placement: .cancellationAction) { Button("Закрыть") { toolSheet = nil } } }
        }
    }

    private func warningDestination(for warning: ProfileLocalDU61Store.Entry) -> WarningDestination {
        guard let owner = warningOwner else { return .choosePlace(editing: warning.id) }
        let forward = ProfileDU61Draft.Place.options(profile: owner, reversed: false)
        let reverse = ProfileDU61Draft.Place.options(profile: owner, reversed: true)
        let matches = (forward + reverse).filter { $0.name == warning.place }
        let narrowed = matches.filter { $0.span.contains(warning.fromAxis) && $0.span.contains(warning.toAxis) }
        let unique = Set(narrowed.map(\.span)).count == 1 ? narrowed.first : nil
        if let place = unique ?? (matches.count == 1 ? matches.first : nil) {
            return .editor(place, editing: warning.id)
        }
        return .choosePlace(editing: warning.id)
    }

    private func du61Picket(_ mileage: Double) -> String {
        let index = Int((mileage * 10).rounded())
        return "\(index / 10) км \(index % 10 + 1) пк"
    }

    private var readingCard: some View {
        let km = cursorKm ?? gps.state.position ?? previewTrain?.headKm
        let reversed = viewport.reversed
        let station = km.flatMap { profile.nextStation(from: $0, reversed: reversed) }
        let object = showNextObject ? km.flatMap {
            profile.nextObject(from: $0, reversed: reversed, track: chosenSpeedTrack,
                               manualTrack: speedTrack != nil && chosenSpeedTrack == speedTrack)
        } : nil
        let title: String = {
            if showNextObject {
                guard let object else { return "Нет данных о светофорах и переездах впереди" }
                return object.object.nextObjectTitle(reversed: reversed)
            }
            return station.map { "До ст. \($0.station.name)" } ?? "Нет данных о станции впереди"
        }()
        let distanceKm = showNextObject ? object?.distanceKm : station?.distanceKm

        return Button {
            showNextObject.toggle()
        } label: {
            HStack(spacing: 6) {
                Text(title).font(.subheadline.weight(.semibold)).lineLimit(1)
                    .frame(maxWidth: .infinity, alignment: .leading)
                if let distanceKm {
                    Text(distanceKm < 1 ? "\(Int((distanceKm * 1000).rounded())) м" : "\(distance(distanceKm)) км")
                        .font(.caption.monospacedDigit()).foregroundStyle(.secondary)
                        .lineLimit(1).fixedSize()
                }
            }
            .foregroundStyle(DSColor.text)
            .padding(.horizontal, 8)
            .profileTile()
        }
        .buttonStyle(.plain)
        .accessibilityHint(showNextObject ? "Показать следующую станцию" : "Показать ближайший объект впереди")
        .accessibilityIdentifier("profile.reading")
    }

    private var measurementCard: some View {
        VStack(alignment: .leading, spacing: 2) {
            Text("Расстояние по оси участка").font(.caption.weight(.semibold)).lineLimit(1)
            if let length = measurement.length {
                Text(length < 1 ? "\(Int((length * 1000).rounded())) м" : "\(distance(length)) км")
                    .font(.subheadline.monospacedDigit().weight(.semibold)).lineLimit(1)
                    .accessibilityIdentifier("profile.measuredDistance")
            } else {
                Text(measurement.start == nil ? "Укажите первую точку на графике." : "Теперь укажите вторую точку.")
                    .font(.caption).lineLimit(1)
            }
        }
        .padding(.horizontal, 8)
        .frame(maxWidth: .infinity, alignment: .leading)
        .profileTile()
    }

    private func select(_ km: Double) {
        let value = min(max(km, 0), profile.lengthKm)
        if measuring {
            measurement.add(value)
        } else {
            if sourceProfile.isCompositePreview { stopFollowingTrain() }
            cursorKm = value
            if let note = sectionNotes.min(by: { abs($0.km - value) < abs($1.km - value) }),
               abs(note.km - value) < max(0.04, viewport.span * 0.013) {
                openSavedNote(note)
            }
        }
    }


}

private func distance(_ value: Double) -> String {
    value.formatted(.number.precision(.fractionLength(0...2)).locale(Locale(identifier: "ru_RU")))
}
