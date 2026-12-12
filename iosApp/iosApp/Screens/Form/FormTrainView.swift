import SwiftUI
import ComposeApp

// Экран «Поезд» — SCREEN_SPECS §6. Данные и расчёты остаются в Kotlin.

/// Поле с локальным текстом: внешнее значение подхватывается, только пока поле не в фокусе
/// (иначе устаревший снимок состояния затирал бы быстрый ввод).
private struct TrainInputField: View {
    let value: String
    let placeholder: String
    var keyboard: UIKeyboardType = .default
    var prefix: String? = nil
    var suffix: String? = nil
    let onSet: (String) -> Void

    @State private var local = ""
    @FocusState private var focused: Bool

    var body: some View {
        HStack(spacing: 4) {
            if let prefix = prefix, !local.isEmpty { Text(prefix).font(DSFont.mono(20, .semibold)).foregroundColor(DSColor.text) }
            TextField(placeholder, text: $local)
                .focused($focused)
                .keyboardType(keyboard)
                .font(DSFont.mono(20, .semibold))
                .foregroundColor(DSColor.text)
                .autocorrectionDisabled()
            if let suffix = suffix, !local.isEmpty { Text(suffix).font(DSFont.sans(13)).foregroundColor(DSColor.textMuted) }
        }
        .onAppear { local = value }
        .onChange(of: value) { v in if !focused && v != local { local = v } }
        .onChange(of: local) { v in if v != value { onSet(v) } }
        .onChange(of: focused) { f in if !f { local = value } }
    }
}

private enum TrainSheet: Identifiable {
    case station(index: Int, newId: String?)
    case segment(after: Int)
    case phases, assists, inspector, history, details, warnings

    var id: String {
        switch self {
        case let .station(index, newId): return "station-\(index)-\(newId ?? "")"
        case let .segment(after): return "segment-\(after)"
        case .phases: return "phases"
        case .assists: return "assists"
        case .inspector: return "inspector"
        case .history: return "history"
        case .details: return "details"
        case .warnings: return "warnings"
        }
    }
}

struct FormTrainView: View {
    let routeId: String
    let trainId: String?

    @StateObject private var vm = TrainScreenViewModelWrapper()
    @State private var started = false
    @State private var sheet: TrainSheet?
    @State private var deleteRequest: DSDeleteRequest?
    @State private var snackbars: [DSSnackbarItem] = []
    @State private var editingOrder = false
    @State private var openingLinkedScreen = false
    @State private var visible = false
    @State private var showsInlineTitle = false
    @Environment(\.dynamicTypeSize) private var typeSize
    @Environment(\.scenePhase) private var scenePhase

    var body: some View {
        VStack(spacing: 0) {
            navBar
            if let state = vm.state, !state.isLoading {
                content(state)
            } else {
                ProgressView().frame(maxWidth: .infinity, maxHeight: .infinity)
            }
        }
        .background(DSColor.bg.ignoresSafeArea())
        .dsHideSystemNavBar()
        .navigationBarBackButtonHidden(true)
        .onAppear {
            visible = true
            if !started {
                started = true
                vm.start(basicId: routeId, trainId: trainId)
            }
        }
        .onDisappear { visible = false }
        .onChange(of: scenePhase) { phase in if phase != .active { vm.flush() } }
        .dsDeleteAlert($deleteRequest)
        .dsSnackbarQueue(snackbars, bottomPadding: 128) { if !snackbars.isEmpty { snackbars.removeFirst() } }
        .alert("Не удалось сохранить", isPresented: Binding(get: { vm.state?.saveError != nil }, set: { if !$0 { vm.clearSaveError() } })) {
            Button("OK", role: .cancel) { vm.clearSaveError() }
        } message: {
            Text(vm.state?.saveError ?? "")
        }
        .sheet(item: $sheet) { item in sheetContent(item) }
    }

    // MARK: Навбар

    private var navBar: some View {
        HStack {
            Button {
                vm.flush()
                AppRouter.shared.back()
            } label: {
                Label("Маршрут", systemImage: "chevron.left").font(.body.weight(.medium))
                    .frame(minHeight: 44)
            }
            .accessibilityLabel("Назад, к маршруту")
            Spacer(minLength: 3)
            if showsInlineTitle, let s = vm.state {
                Text(title(s)).font(.headline).lineLimit(1)
                    .accessibilityAddTraits(.isHeader)
                Spacer(minLength: 3)
            }
            Menu {
                Button { AppRouter.shared.showSettingsSection(.train) } label: {
                    Label("Настройки поезда", systemImage: "gearshape")
                }
                Button { sheet = .history } label: { Label("История данных", systemImage: "clock.arrow.circlepath") }
                    .disabled(vm.state?.versionsText == nil)
            } label: {
                Image(systemName: "ellipsis.circle")
                    .font(.title3)
                    .frame(minWidth: 44, minHeight: 44)
            }
            .accessibilityLabel("Действия поезда")
        }
        .tint(DSColor.accent)
        .padding(.horizontal, DSMetrics.screenPadX)
        .background(DSColor.bg)
    }

    // MARK: Шторки

    @ViewBuilder
    private func sheetContent(_ item: TrainSheet) -> some View {
        if let s = vm.state {
            sheetBody(item, s)
        }
    }

    @ViewBuilder
    private func sheetBody(_ item: TrainSheet, _ s: TrainScreenState) -> some View {
        switch item {
        case let .station(index, newId):
            TrainStationSheet(vm: vm, state0: s, index: index, newStationId: newId)
                .presentationDetents([.large])
        case let .segment(after):
            TrainSegmentSheet(vm: vm, state0: s, afterIndex: after)
                .presentationDetents([.large])
        case .phases:
            TrainPhasesSheet(vm: vm, state0: s)
                .presentationDetents([.large])
        case .assists:
            TrainAssistsSheet(vm: vm, state0: s)
                .presentationDetents([.large])
        case .inspector:
            TrainInspectorSheet(vm: vm, state0: s)
                .presentationDetents([.medium, .large])
        case .history:
            TrainHistorySheet(vm: vm, state0: s)
                .presentationDetents([.large])
        case .details:
            NavigationStack {
                ScrollView {
                    VStack(alignment: .leading, spacing: 16) {
                        additionalNumbers(s)
                        numberCard(s)
                        characteristicsCard(s)
                    }
                    .padding(DSMetrics.screenPadX)
                }
                .background(DSColor.bg)
                .trainScrollDismissesKeyboard()
                .navigationTitle("Данные поезда")
                .navigationBarTitleDisplayMode(.inline)
                .toolbar {
                    ToolbarItem(placement: .confirmationAction) {
                        Button("Готово") { vm.flush(); sheet = nil }
                    }
                }
            }
            .presentationDetents([.large])
        case .warnings:
            if let id = s.persistedTrainId {
                TrainJournalReader(routeID: routeId, trainID: id)
            }
        }
    }

    private func content(_ s: TrainScreenState) -> some View {
        ScrollView {
            VStack(alignment: .leading, spacing: 14) {
                if let error = s.errorMessage {
                    Label(error, systemImage: "exclamationmark.triangle")
                        .font(.subheadline)
                        .foregroundStyle(DSColor.danger)
                        .frame(maxWidth: .infinity, alignment: .leading)
                        .padding(12)
                        .background(DSColor.danger.opacity(0.10), in: RoundedRectangle(cornerRadius: 12))
                }
                heading(s)
                    .background {
                        GeometryReader { proxy in
                            Color.clear.preference(key: TrainHeaderScrolled.self,
                                value: proxy.frame(in: .named("trainScroll")).maxY < 2)
                        }
                    }
                passport(s)
                phaseCard(s)
                shortcuts(s)
                stationSection(s)
                TrainSummaryPills(state: s)
                toolsSection(s)
            }
            .padding(.horizontal, DSMetrics.screenPadX)
            .padding(.top, 6)
            .padding(.bottom, 16)
        }
        .coordinateSpace(name: "trainScroll")
        .onPreferenceChange(TrainHeaderScrolled.self) { showsInlineTitle = $0 }
        .safeAreaInset(edge: .bottom, spacing: 0) { workBar(s) }
    }

    private func title(_ s: TrainScreenState) -> String {
        if !s.number.isEmpty { return "Поезд № \(s.number)" }
        return s.persistedTrainId == nil ? "Новый поезд" : "Поезд"
    }

    private func heading(_ s: TrainScreenState) -> some View {
        VStack(alignment: .leading, spacing: 3) {
            Button { sheet = .details } label: {
                HStack(spacing: 8) {
                    Text(title(s))
                        .font(.largeTitle.bold())
                        .foregroundStyle(DSColor.text)
                    Image(systemName: "pencil").font(.subheadline).foregroundStyle(DSColor.accent)
                }
                .frame(minHeight: 44)
            }
            .buttonStyle(.plain)
            .accessibilityHint("Редактировать номер и данные состава")
            .accessibilityIdentifier("train.details")
            if let category = s.categoryText, !category.isEmpty {
                Text(category).font(.subheadline).foregroundStyle(.secondary)
            }
        }
        .frame(maxWidth: .infinity, alignment: .leading)
    }

    private func passport(_ s: TrainScreenState) -> some View {
        DSCard {
            VStack(alignment: .leading, spacing: 8) {
                HStack {
                    Text("Состав").font(.headline)
                    Spacer()
                    Button("Править") { sheet = .details }
                        .font(.subheadline.weight(.semibold))
                        .frame(minHeight: 44)
                }
                .tint(DSColor.accent)
                let columns = Array(repeating: GridItem(.flexible(), alignment: .leading), count: typeSize.isAccessibilitySize ? 1 : 3)
                LazyVGrid(columns: columns, alignment: .leading, spacing: 10) {
                    metric("Масса", s.weight.isEmpty ? "—" : "\(s.weight) т")
                    metric("Оси", s.axle.isEmpty ? "—" : s.axle)
                    metric("Длина", s.lengthMetersText.map { $0.replacingOccurrences(of: "· ", with: "") } ?? "—")
                }
                Divider().accessibilityHidden(true)
                Button { sheet = .details } label: {
                    HStack {
                        Text("Пробег").foregroundStyle(.secondary)
                        Spacer()
                        Text(s.distance.isEmpty || s.distance == "0" ? "Указать" : "\(s.distance) км")
                        Image(systemName: "chevron.right").font(.caption.weight(.semibold)).foregroundStyle(.secondary)
                    }
                    .font(.subheadline)
                    .frame(minHeight: 44)
                    .contentShape(Rectangle())
                }
                .tint(DSColor.accent)
                if let versions = s.versionsText {
                    Button(versions) { sheet = .history }
                        .font(.subheadline)
                        .tint(DSColor.accent)
                        .frame(minHeight: 44)
                }
            }.padding(.horizontal, 14).padding(.bottom, 4)
        }
    }

    private func metric(_ caption: String, _ value: String) -> some View {
        VStack(alignment: .leading, spacing: 4) {
            Text(value).font(.headline.monospacedDigit()).foregroundStyle(DSColor.text)
            Text(caption).font(.caption).foregroundStyle(.secondary)
        }.accessibilityElement(children: .combine)
    }

    private func shortcuts(_ s: TrainScreenState) -> some View {
        let columns = Array(repeating: GridItem(.flexible(), spacing: 8), count: typeSize.isAccessibilitySize ? 1 : 3)
        return LazyVGrid(columns: columns, spacing: 8) {
            shortcut("Карта", icon: "map", id: "train.map") {
                openLinked { AppRouter.shared.showTrainMap(trainId: $0) }
            }
            shortcut("Профиль", icon: "chart.xyaxis.line", id: "train.profile") {
                openLinked { AppRouter.shared.show(.trainTrackProfile(trainID: $0)) }
            }
            shortcut("ДУ-61", icon: "doc.text", id: "train.warnings") { sheet = .warnings }
        }
        .disabled(s.persistedTrainId == nil || openingLinkedScreen)
    }

    private func openLinked(_ action: @escaping (String) -> Void) {
        guard !openingLinkedScreen else { return }
        openingLinkedScreen = true
        vm.prepareLinkedScreen { id in
            openingLinkedScreen = false
            guard visible, let id else { return }
            action(id)
        }
    }

    private func shortcut(_ label: String, icon: String, id: String, action: @escaping () -> Void) -> some View {
        Button(action: action) {
            VStack(spacing: 5) {
                Image(systemName: icon).font(.body.weight(.medium)).accessibilityHidden(true)
                Text(label).font(.caption.weight(.semibold))
            }
            .frame(maxWidth: .infinity, minHeight: 58)
            .padding(.horizontal, 6)
            .background(DSColor.surface, in: RoundedRectangle(cornerRadius: 14))
            .contentShape(Rectangle())
        }
        .tint(DSColor.accent)
        .accessibilityIdentifier(id)
    }

    private func stationSection(_ s: TrainScreenState) -> some View {
        VStack(alignment: .leading, spacing: 6) {
            HStack {
                Text("Станции").font(.title2.bold()).accessibilityAddTraits(.isHeader)
                Spacer()
                Menu {
                    Button { editingOrder.toggle() } label: {
                        Label(editingOrder ? "Завершить перестановку" : "Изменить порядок", systemImage: "arrow.up.arrow.down")
                    }
                    Button { vm.toggleSortOrder() } label: {
                        Label(s.isReversed ? "Обычный порядок показа" : "Обратный порядок показа", systemImage: "arrow.up.arrow.down.circle")
                    }
                    Button { _ = vm.toggleSegmentsVisibility() } label: {
                        Label(s.showSegments ? "Скрыть перегоны" : "Показать перегоны", systemImage: "rectangle.split.1x2")
                    }
                } label: {
                    Text(editingOrder ? "Порядок" : "Править").font(.subheadline.weight(.semibold)).frame(minHeight: 44)
                }.tint(DSColor.accent)
            }
            if s.stations.isEmpty {
                DSCard {
                    Text("Станций пока нет. Добавьте первую или запишите отправление.")
                        .font(.subheadline).foregroundStyle(.secondary)
                        .frame(maxWidth: .infinity, alignment: .leading)
                        .padding(14)
                }
            } else {
                TrainStationListView(state: s, editingOrder: editingOrder,
                    onStation: { sheet = .station(index: $0, newId: nil) },
                    onSegment: { sheet = .segment(after: $0) },
                    onMove: { vm.moveStation(from: $0, to: $1) },
                    onDelete: { index in
                        let stations = (s.stations as? [TrainStationUi]) ?? []
                        guard stations.indices.contains(index) else { return }
                        let id = stations[index].id
                        let name = stations[index].name
                        deleteRequest = DSDeleteRequest(title: name.isEmpty ? "Удалить станцию?" : "Удалить станцию \(name)?") {
                            guard let live = vm.state?.stations as? [TrainStationUi],
                                  let current = live.firstIndex(where: { $0.id == id }) else { return }
                            vm.deleteStation(current)
                        }
                    })
            }
        }
    }

    private func toolsSection(_ s: TrainScreenState) -> some View {
        VStack(alignment: .leading, spacing: 8) {
            Text("Инструменты").font(.title2.bold()).accessibilityAddTraits(.isHeader)
            DSCard {
                VStack(spacing: 0) {
                    tool("ВУ-45", subtitle: "Справка о тормозах", icon: "doc.text") {
                        openLinked { AppRouter.shared.show(.brakeCertificate(routeID: routeId, trainID: $0)) }
                    }.disabled(s.persistedTrainId == nil || openingLinkedScreen)
                    Divider().padding(.leading, 54)
                    tool("Закрепление", subtitle: "Башмаки и ручные тормоза", icon: "wrench.and.screwdriver") {
                        openLinked { AppRouter.shared.show(.brakeHolding(routeID: routeId, trainID: $0)) }
                    }.disabled(s.persistedTrainId == nil || openingLinkedScreen)
                    Divider().padding(.leading, 54)
                    tool("Тяга и состав",
                         subtitle: (s.assistSummary as? [TrainSummaryRowUi])?.map(\.title).joined(separator: " · ").trainNonEmpty
                            ?? "Толкач, двойная тяга и сдвоенный поезд",
                         icon: "train.side.front.car") { sheet = .assists }
                    Divider().padding(.leading, 54)
                    tool("Вагонник", subtitle: s.carInspectorSummary?.details.trainNonEmpty ?? "Данные вагонного осмотра",
                         icon: "person.text.rectangle") {
                        vm.addCarInspector()
                        sheet = .inspector
                    }
                }
            }
        }
    }

    private func tool(_ label: String, subtitle: String, icon: String, action: @escaping () -> Void) -> some View {
        Button(action: action) {
            HStack(spacing: 10) {
                Image(systemName: icon)
                    .foregroundStyle(DSColor.accent)
                    .frame(width: 34, height: 34)
                    .background(DSColor.accentSoft, in: RoundedRectangle(cornerRadius: 9))
                    .accessibilityHidden(true)
                VStack(alignment: .leading, spacing: 2) {
                    Text(label).font(.subheadline.weight(.semibold)).foregroundStyle(DSColor.text)
                    Text(subtitle).font(.caption).foregroundStyle(.secondary)
                }
                Spacer(minLength: 4)
                Image(systemName: "chevron.right").font(.caption.weight(.semibold)).foregroundStyle(.secondary)
            }
            .frame(minHeight: 48)
            .padding(.horizontal, 12).padding(.vertical, 4)
            .contentShape(Rectangle())
        }.buttonStyle(DSRowPressStyle())
    }

    // MARK: Номера

    @ViewBuilder
    private func additionalNumbers(_ s: TrainScreenState) -> some View {
        let numbers = (s.additionalNumbers as? [String]) ?? []
        if !numbers.isEmpty {
            LazyVGrid(columns: [GridItem(.adaptive(minimum: 96), spacing: 8, alignment: .trailing)], alignment: .trailing, spacing: 8) {
                ForEach(Array(numbers.enumerated()), id: \.offset) { index, number in
                    HStack(spacing: 6) {
                        Text("№ \(number)").font(DSFont.mono(14, .semibold)).foregroundColor(DSColor.accent)
                        Button { vm.removeAdditionalNumber(index) } label: {
                            DSIcon.close.image.font(.system(size: 10, weight: .bold)).foregroundColor(DSColor.accent)
                        }
                        .buttonStyle(.plain)
                        .accessibilityLabel(Text("Удалить номер \(number)"))
                    }
                    .padding(.horizontal, 12).padding(.vertical, 6)
                    .background(DSColor.accentSoft)
                    .clipShape(Capsule())
                }
            }
            .frame(maxWidth: .infinity, alignment: .trailing)
            .padding(.bottom, 8)
        }
    }

    /// «Расстояние | Номер (i) | +» (§6.2 п.2).
    private func numberCard(_ s: TrainScreenState) -> some View {
        let canAdd = !s.number.trimmingCharacters(in: .whitespaces).isEmpty
        return HStack(spacing: 10) {
            DSCard {
                HStack(spacing: 0) {
                    cell(title: "Расстояние") {
                        TrainInputField(value: s.distance == "0" ? "" : s.distance, placeholder: "0", keyboard: .decimalPad, suffix: "км") { vm.setDistance($0) }
                    }
                    Rectangle().fill(DSColor.border).frame(width: 1)
                    cell(title: "Номер") {
                        HStack {
                            TrainInputField(value: s.number, placeholder: "№", keyboard: .decimalPad, prefix: "№ ") { vm.setNumber($0) }
                        }
                    }
                }
            }
            Button { vm.addCurrentNumberToAdditional() } label: {
                DSIcon.plus.image.font(.system(size: 20, weight: .semibold))
                    .foregroundColor(canAdd ? DSColor.accentInk : DSColor.textFaint)
                    .frame(width: 60, height: 60)
                    .background(canAdd ? DSColor.accent : DSColor.bgSubtle)
                    .clipShape(RoundedRectangle(cornerRadius: DSRadius.card, style: .continuous))
            }
            .buttonStyle(DSPressableStyle())
            .disabled(!canAdd)
            .accessibilityLabel(Text("Добавить дополнительный номер"))
        }
    }

    private func cell<Content: View>(title: String, @ViewBuilder content: () -> Content) -> some View {
        VStack(alignment: .leading, spacing: 4) {
            content()
            Text(title).dsTextStyle(.captionMuted)
        }
        .padding(.horizontal, 14).padding(.vertical, 10)
        .frame(maxWidth: .infinity, minHeight: 60, alignment: .leading)
    }

    /// «Вес | Оси | У.Д.» (§6.2 п.3).
    private func characteristicsCard(_ s: TrainScreenState) -> some View {
        DSCard {
            HStack(spacing: 0) {
                cell(title: "Вес, т") {
                    TrainInputField(value: s.weight, placeholder: "—", keyboard: .numberPad) { vm.setWeight($0) }
                }
                Rectangle().fill(DSColor.border).frame(width: 1)
                cell(title: "Оси") {
                    TrainInputField(value: s.axle, placeholder: "—", keyboard: .numberPad) { vm.setAxle($0) }
                }
                Rectangle().fill(DSColor.border).frame(width: 1)
                cell(title: s.lengthMetersText.map { "У.Д. \($0)" } ?? "У.Д.") {
                    TrainInputField(value: s.conditionalLength, placeholder: "—", keyboard: .decimalPad) { vm.setLength($0) }
                }
            }
        }
        .padding(.top, 10)
    }

    // MARK: Плечо

    private func phaseCard(_ s: TrainScreenState) -> some View {
        DSCard {
            Button { sheet = .phases } label: {
                HStack(spacing: 12) {
                    if s.hasPhase {
                        VStack(alignment: .leading, spacing: 3) {
                            Text("Плечо").font(.caption).foregroundStyle(.secondary)
                            Text(s.phaseTitle).font(.headline).foregroundStyle(DSColor.text)
                            if !s.phaseDistanceText.isEmpty {
                                Text(s.phaseDistanceText).font(.caption.monospacedDigit()).foregroundStyle(.secondary)
                            }
                        }
                    } else {
                        Text("Выбрать плечо").font(.body).foregroundStyle(DSColor.text)
                    }
                    Spacer(minLength: 4)
                    Image(systemName: "chevron.right").font(.caption.weight(.semibold))
                        .foregroundStyle(.secondary)
                        .accessibilityHidden(true)
                }
                .padding(.horizontal, 14).padding(.vertical, 9)
                .frame(minHeight: 54)
                .contentShape(Rectangle())
            }
            .buttonStyle(DSRowPressStyle())
            .accessibilityIdentifier("train.shoulder")
        }
    }

    private func workBar(_ s: TrainScreenState) -> some View {
        VStack(spacing: 5) {
            ViewThatFits(in: .horizontal) {
                HStack(spacing: 8) {
                    recordingControl(s)
                    Spacer(minLength: 0)
                    TrainStopwatchChip(vm: vm)
                    Spacer(minLength: 0)
                    addStation
                }
                VStack(spacing: 0) {
                    HStack { recordingControl(s); Spacer(minLength: 4); addStation }
                    TrainStopwatchChip(vm: vm)
                }
            }
            Button { vm.go(departure: s.goIsDeparture, stationID: s.timeActionStationId) } label: {
                VStack(spacing: 2) {
                    Text(s.goIsDeparture ? "Записать отправление" : "Записать прибытие")
                        .font(.headline)
                    if let target = s.timeActionStationName {
                        Text(target).font(.caption).opacity(0.82)
                    }
                }
                .multilineTextAlignment(.center)
                .frame(maxWidth: .infinity, minHeight: 48)
                .padding(.vertical, 3)
                .foregroundStyle(DSColor.ctaInk)
                .background(DSColor.cta, in: RoundedRectangle(cornerRadius: 14))
            }
            .buttonStyle(DSPressableStyle())
            .accessibilityIdentifier("train.recordTime")
        }
        .padding(.horizontal, DSMetrics.screenPadX)
        .padding(.top, 4)
        .padding(.bottom, 6)
        .background(.regularMaterial)
        .overlay(alignment: .top) { Divider() }
    }

    @ViewBuilder private func recordingControl(_ s: TrainScreenState) -> some View {
        if let id = s.persistedTrainId {
            TrainMapAutoRecordControl(trainID: id, showsDetails: false)
        } else {
            Label("Автозапись", systemImage: "record.circle")
                .font(.subheadline).foregroundStyle(.secondary)
                .frame(minHeight: 44)
                .accessibilityHint("Сначала заполните данные поезда")
        }
    }

    private var addStation: some View {
        Button { sheet = .station(index: -1, newId: vm.makeStationId()) } label: {
            Label("Станция", systemImage: "plus")
                .font(.subheadline.weight(.semibold))
                .frame(minHeight: 44)
        }
        .tint(DSColor.accent)
        .accessibilityLabel("Добавить станцию")
        .accessibilityIdentifier("train.addStation")
    }
}

private struct TrainHeaderScrolled: PreferenceKey {
    static let defaultValue = false
    static func reduce(value: inout Bool, nextValue: () -> Bool) { value = value || nextValue() }
}

private extension String {
    var trainNonEmpty: String? { isEmpty ? nil : self }
}


/// Read-only access to the existing journal. No writes or profile speed calculations.
private struct TrainJournalReader: View {
    let routeID: String
    let trainID: String
    @Environment(\.dismiss) private var dismiss

    var body: some View {
        NavigationStack {
            Group {
                if #available(iOS 17.0, *) {
                    Content(routeID: routeID, trainID: trainID)
                } else {
                    Text("Для просмотра журнала нужна iOS 17 или новее.").padding()
                }
            }
            .navigationTitle("ДУ-61")
            .navigationBarTitleDisplayMode(.inline)
            .toolbar { ToolbarItem(placement: .cancellationAction) { Button("Закрыть") { dismiss() } } }
        }
        .presentationDetents([.large])
    }

    @available(iOS 17.0, *)
    private struct Content: View {
        let routeID: String
        let trainID: String
        @ObservedObject private var auth = AuthSession.shared
        @Environment(\.scenePhase) private var scenePhase
        @State private var rows: [ProfileDU61Journal.Wire] = []
        @State private var loading = true
        @State private var message: String?
        @State private var revision = 0

        private var sessionKey: String { String(auth.isAuthorized && scenePhase == .active) + "/" + String(revision) }

        var body: some View {
            List {
                if !auth.isAuthorized {
                    Text("Войдите в аккаунт, чтобы открыть журнал поезда.").foregroundStyle(.secondary)
                } else if scenePhase != .active || loading {
                    ProgressView("Загрузка журнала")
                } else if let message {
                    Text(message).foregroundStyle(.secondary)
                    Button("Повторить") { revision += 1 }
                } else if rows.isEmpty {
                    Text("В журнале этого поезда нет записей.").foregroundStyle(.secondary)
                } else {
                    if rows.contains(where: { $0.exitAt == nil }) {
                        entries("Не завершены", rows.filter { $0.exitAt == nil })
                    }
                    if rows.contains(where: { $0.exitAt != nil }) {
                        entries("История", rows.filter { $0.exitAt != nil })
                    }
                }
            }
            .task(id: sessionKey) { await reload() }
            .refreshable { revision += 1 }
        }

        private func entries(_ title: String, _ items: [ProfileDU61Journal.Wire]) -> some View {
            Section(title) {
                ForEach(Array(items.enumerated()), id: \.offset) { _, row in
                    VStack(alignment: .leading, spacing: 5) {
                        let kind = ProfileDU61Draft.Kind(rawValue: row.kind)?.title ?? "Предупреждение"
                        Text(kind).font(.headline)
                        if let speed = row.limitKmh, row.kind == "speed", (1...200).contains(speed) {
                            Text("\(speed) км/ч").font(.subheadline.monospacedDigit())
                        }
                        if let first = row.startAbsKm, let last = row.endAbsKm, first.isFinite, last.isFinite {
                            Text("\(kilometer(first)) — \(kilometer(last)) км").font(.subheadline)
                        }
                        if let track = row.trackLabel, !track.isEmpty {
                            Text("Путь: \(track)").font(.caption).foregroundStyle(.secondary)
                        }
                    }
                    .padding(.vertical, 3)
                }
            }
        }

        private func kilometer(_ km: Double) -> String {
            km.formatted(.number.locale(Locale(identifier: "ru_RU")).precision(.fractionLength(0...3)))
        }

        @MainActor private func reload() async {
            rows = []
            message = nil
            loading = true
            let key = sessionKey
            guard auth.isAuthorized && scenePhase == .active else { return }
            do {
                let found = try await ProfileDU61Journal.shared.trainRows(routeID: routeID, trainID: trainID) {
                    try await IosViewModelHelper.shared.getAuthSessionHolder().currentToken()
                }
                guard !Task.isCancelled, key == sessionKey else { return }
                rows = found.filter { !$0.isDeleted }
            } catch {
                guard !Task.isCancelled, key == sessionKey else { return }
                if (error as? ProfileDU61Journal.Failure) == .signIn {
                    message = "Войдите в аккаунт, чтобы открыть журнал поезда."
                } else {
                    message = "Не удалось открыть журнал поезда."
                }
            }
            loading = false
        }
    }
}
