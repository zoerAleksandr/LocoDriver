import AVFoundation
import ComposeApp
import SwiftUI

enum ProfileToolSheet: String, Identifiable {
    case length, position, note, savedNote, warnings
    var id: String { rawValue }
}

struct ProfileLengthEditor: View {
    let save: (Int?) -> Void
    let forOpenSectionOnly: Bool
    @Environment(\.dismiss) private var dismiss
    @State private var value: String

    init(length: Int?, forOpenSectionOnly: Bool = false, save: @escaping (Int?) -> Void) {
        self.save = save
        self.forOpenSectionOnly = forOpenSectionOnly
        _value = State(initialValue: length.map(String.init) ?? "")
    }

    private var meters: Int? { Int(value.trimmingCharacters(in: .whitespacesAndNewlines)) }

    var body: some View {
        NavigationStack {
            Form {
                Section {
                    TextField("Длина, м", text: $value).keyboardType(.numberPad)
                        .accessibilityIdentifier("profile.length.input")
                } footer: {
                    Text(forOpenSectionOnly
                         ? "Длина используется в шкале замера, пока открыт этот участок. Поезд не создаётся, данные поездок не изменяются."
                         : "Длина используется в шкале замера для выбранного поезда. Маршрут и справка ВУ-45 не изменяются.")
                }
                if !value.isEmpty {
                    Button("Убрать ручную длину", role: .destructive) { save(nil); dismiss() }
                }
            }
            .navigationTitle("Длина поезда")
            .navigationBarTitleDisplayMode(.inline)
            .toolbar {
                ToolbarItem(placement: .cancellationAction) { Button("Отмена") { dismiss() } }
                ToolbarItem(placement: .confirmationAction) {
                    Button("Сохранить") {
                        if let meters { save(meters); dismiss() }
                    }
                    .disabled(meters.map { !(1...100_000).contains($0) } ?? true)
                }
            }
        }
    }
}

/// Translates the entered kilometer into a point on the published profile, never a GPS fix.
struct ProfileMileageInput {
    let profile: TrainTrackProfile

    struct Segment: Identifiable {
        let id: Int
        let name: String
        let from: Double
        let to: Double
        let includesEnd: Bool

        func contains(_ axis: Double) -> Bool {
            let epsilon = 1e-7
            return axis >= from - epsilon && (includesEnd ? axis <= to + epsilon : axis < to - epsilon)
        }
    }

    var segments: [Segment] {
        let stations = profile.stations.sorted { $0.km < $1.km }
        return zip(stations, stations.dropFirst()).enumerated().compactMap { index, pair in
            let (start, end) = pair
            guard start.km < end.km else { return nil }
            return Segment(id: index, name: start.name + " — " + end.name,
                           from: start.km, to: end.km, includesEnd: index == stations.count - 2)
        }
    }

    func picketIndex(at axis: Double?) -> Int? {
        if let axis, usesRailwayMileage, profile.absoluteMileage(at: axis) == nil { return nil }
        let km = displayKm(at: axis)
        return Int((min(1_000_000, max(0, km)) * 10 + 1e-7).rounded(.down))
    }

    var usesRailwayMileage: Bool { !(profile.server?.mileage.isEmpty ?? true) }

    func displayKm(at axis: Double?) -> Double {
        if usesRailwayMileage {
            if let axis, let mileage = profile.absoluteMileage(at: axis) { return mileage }
            return profile.server?.mileage.first?.absoluteKm ?? 0
        }
        return axis ?? 0
    }

    func axisCandidates(for mileage: Double) -> [Double] {
        let tolerance = 0.0000001
        guard mileage.isFinite, mileage >= 0 else { return [] }
        guard let marks = profile.server?.mileage, !marks.isEmpty else {
            return mileage <= profile.lengthKm ? [mileage] : []
        }
        return marks.enumerated().compactMap { index, mark in
            guard mark.direction == -1 || mark.direction == 1 else { return nil }
            let candidate = mark.axisKm + (mileage - mark.absoluteKm) / Double(mark.direction)
            guard candidate.isFinite, candidate >= mark.axisKm - tolerance, candidate <= profile.lengthKm + tolerance else {
                return nil
            }
            // The next mark owns the boundary, even if the kilometrage jumps there.
            if index + 1 < marks.count, candidate >= marks[index + 1].axisKm - tolerance { return nil }
            return min(profile.lengthKm, max(mark.axisKm, candidate))
        }
    }

    func noteSegments(atPicket index: Int, exactInitial: Double?) -> [Segment] {
        var candidates = axisCandidates(for: Double(index) / 10)
        if let exactInitial, picketIndex(at: exactInitial) == index { candidates.append(exactInitial) }
        return segments.filter { segment in candidates.contains(where: segment.contains) }
    }

    func axis(for mileage: Double, near initial: Double?, in segment: Segment? = nil,
              keepInitialPicket: Bool = false) -> Double? {
        if keepInitialPicket, let initial, picketIndex(at: initial) == Int((mileage * 10).rounded()),
           segment?.contains(initial) ?? true {
            return initial
        }
        let matches = axisCandidates(for: mileage).filter { segment?.contains($0) ?? true }
        if matches.count == 1 { return matches.first }
        guard let initial else { return nil }
        return matches.min { abs($0 - initial) < abs($1 - initial) }
    }
}

struct ProfilePointEditor: View {
    let profile: TrainTrackProfile
    let isNote: Bool
    let initialAxisKm: Double?
    let save: (Double, String, String?) -> Bool
    let noteReadError: Bool
    @Environment(\.dismiss) private var dismiss
    @State private var kilometer: String
    @State private var picket: String
    @State private var text = ""
    @State private var segmentID: Int?
    @State private var saveFailed = false

    init(profile: TrainTrackProfile, isNote: Bool, initialKm: Double?, noteReadError: Bool = false,
         save: @escaping (Double, String, String?) -> Bool) {
        self.profile = profile
        self.isNote = isNote
        self.initialAxisKm = initialKm
        self.noteReadError = noteReadError
        self.save = save
        let mileage = ProfileMileageInput(profile: profile)
        let picketIndex = initialKm.flatMap { mileage.picketIndex(at: $0) }
        _kilometer = State(initialValue: picketIndex.map { String($0 / 10) } ?? "")
        _picket = State(initialValue: picketIndex.map { String($0 % 10 + 1) } ?? "")
        _segmentID = State(initialValue: isNote ? initialKm.flatMap { axis in
            mileage.segments.first(where: { $0.contains(axis) })?.id
        } : nil)
    }

    private var mileage: ProfileMileageInput { .init(profile: profile) }
    private var index: Int? {
        guard let km = Int(kilometer.trimmingCharacters(in: .whitespacesAndNewlines)),
              (0...1_000_000).contains(km),
              let pk = Int(picket.trimmingCharacters(in: .whitespacesAndNewlines)),
              (1...10).contains(pk) else { return nil }
        return km * 10 + pk - 1
    }
    private var axis: Double? {
        guard let index else { return nil }
        let wanted = Double(index) / 10
        if !isNote { return mileage.axis(for: wanted, near: initialAxisKm) }
        if let initialAxisKm, mileage.picketIndex(at: initialAxisKm) == index,
           segment?.contains(initialAxisKm) ?? (matchingSegments.count <= 1) {
            return initialAxisKm
        }
        let matches = mileage.axisCandidates(for: wanted).filter { segment?.contains($0) ?? true }
        return matches.count == 1 ? matches.first : nil
    }
    private var coordinatesHint: String {
        if profile.isPreview { return "Тестовая ось участка. Это не поправка к реальному положению поезда." }
        let coordinate = mileage.usesRailwayMileage ? "Железнодорожный километраж участка." : "Километр от начала участка."
        return coordinate + (isNote ? " Заметка сохраняется офлайн и синхронизируется в вашем аккаунте при подключении." : " Точка меняется только на профиле, не в GPS.")
    }
    private var validationHint: String? {
        guard let index else { return nil }
        guard axis == nil else { return nil }
        let matches = mileage.axisCandidates(for: Double(index) / 10)
        if let segment {
            if !matches.contains(where: { segment.contains($0) }) {
                return "Такого километра и пикета нет на выбранном перегоне."
            }
            return "На этом перегоне есть несколько таких точек. Удержите нужную точку на профиле."
        }
        if matches.count > 1 {
            return isNote && matchingSegments.count > 1
                ? "Км встречается в нескольких местах. Выберите перегон."
                : "Км встречается в нескольких местах. Сначала укажите точку на профиле."
        }
        return "Такого километра и пикета нет на этом участке."
    }
    private var matchingSegments: [ProfileMileageInput.Segment] {
        guard isNote, let index else { return [] }
        return mileage.noteSegments(atPicket: index, exactInitial: initialAxisKm)
    }

    private var segment: ProfileMileageInput.Segment? {
        if let selected = matchingSegments.first(where: { $0.id == segmentID }) { return selected }
        return matchingSegments.count == 1 ? matchingSegments.first : nil
    }

    private var segmentSelection: Binding<Int?> {
        Binding(get: { segment?.id }, set: { segmentID = $0 })
    }

    var body: some View {
        NavigationStack {
            Form {
                Section {
                    HStack {
                        VStack(alignment: .leading, spacing: 3) {
                            Text("Километр").font(.caption).foregroundStyle(.secondary)
                            TextField("Км", text: $kilometer).keyboardType(.numberPad)
                                .accessibilityLabel("Километр").accessibilityIdentifier("profile.position.km")
                        }
                        Spacer()
                        HStack(spacing: 4) {
                            stepButton(-10, label: "Предыдущий километр")
                            stepButton(10, label: "Следующий километр")
                        }
                    }
                    HStack {
                        VStack(alignment: .leading, spacing: 3) {
                            Text("Пикет").font(.caption).foregroundStyle(.secondary)
                            TextField("Пикет", text: $picket).keyboardType(.numberPad)
                                .accessibilityLabel("Пикет").accessibilityIdentifier("profile.position.picket")
                        }
                        Spacer()
                        HStack(spacing: 4) {
                            stepButton(-1, label: "Предыдущий пикет")
                            stepButton(1, label: "Следующий пикет")
                        }
                    }
                    if isNote, !matchingSegments.isEmpty {
                        Picker("Перегон", selection: segmentSelection) {
                            if matchingSegments.count > 1 {
                                Text("Выберите перегон").tag(Int?.none)
                            }
                            ForEach(matchingSegments) { Text($0.name).tag(Int?.some($0.id)) }
                        }
                        .accessibilityIdentifier("profile.note.segment")
                    }
                } footer: {
                    VStack(alignment: .leading, spacing: 4) {
                        Text(coordinatesHint)
                        if let validationHint { Text(validationHint).foregroundStyle(DSColor.warning) }
                    }
                }
                if isNote {
                    Section("Текст заметки") {
                        if noteReadError && !saveFailed {
                            Text("Не удалось прочитать сохранённые заметки.").foregroundStyle(DSColor.warning)
                        }
                        if text.unicodeScalars.count > 4000 {
                            Text("Заметка может содержать до 4 000 символов.").foregroundStyle(DSColor.warning)
                        }
                        if saveFailed {
                            Text("Не удалось сохранить заметку. Текст остался в форме, попробуйте ещё раз.")
                                .foregroundStyle(DSColor.warning)
                        }
                        TextField("Введите заметку", text: $text, axis: .vertical)
                            .lineLimit(3...6)
                            .accessibilityIdentifier("profile.note.input")
                    }
                }
            }
            .onChange(of: index) { _ in
                if !matchingSegments.contains(where: { $0.id == segmentID }) { segmentID = nil }
            }
            .navigationTitle(isNote ? "Новая заметка" : (profile.isPreview ? "Км и пикет" : "Уточнить километр"))
            .navigationBarTitleDisplayMode(.inline)
            .toolbar {
                ToolbarItem(placement: .cancellationAction) { Button("Отмена") { dismiss() } }
                ToolbarItem(placement: .confirmationAction) {
                    Button(isNote ? "Сохранить" : (profile.isPreview ? "Привязать" : "Показать")) {
                        guard let axis else { return }
                        if save(axis, text, segment?.name) { dismiss() }
                        else { saveFailed = true }
                    }
                        .disabled(axis == nil || (isNote && (text.trimmingCharacters(in: .whitespacesAndNewlines).isEmpty
                                                      || text.unicodeScalars.count > 4000)))
                }
            }
        }
    }

    private func stepButton(_ step: Int, label: String) -> some View {
        Button { changePoint(step) } label: {
            Image(systemName: step < 0 ? "minus.circle" : "plus.circle")
                .font(.system(size: 26, weight: .medium))
                .foregroundStyle(DSColor.accent)
                .frame(width: 48, height: 48)
                .contentShape(Rectangle())
        }
        .buttonStyle(.borderless)
        .accessibilityLabel(label)
    }

    private func changePoint(_ step: Int) {
        guard let index else { return }
        let next = index + step
        guard (0...10_000_009).contains(next),
              mileage.usesRailwayMileage || Double(next) / 10 <= profile.lengthKm else { return }
        kilometer = String(next / 10)
        picket = String(next % 10 + 1)
    }
}

/// Same distances, defaults, and mutually exclusive repeat modes as Android VoiceAlertsScreen.
struct ProfileVoicePreferences: Codable, Equatable {
    static let storageKey = "profileVoicePreferences.v1"
    static let leadOptions = IosProfileVoiceRules.shared.leadOptions().map { $0.intValue }
    static let timeOptions = [30, 60]

    enum Category: String, CaseIterable, Identifiable, Codable {
        case du61, crossings, brakeTests, permanentSpeed
        var id: String { rawValue }
        var title: String {
            switch self {
            case .du61: return "Предупреждения ДУ‑61"
            case .crossings: return "Переезды"
            case .brakeTests: return "Места опробования тормозов"
            case .permanentSpeed: return "Постоянные скорости"
            }
        }
    }

    enum Repetition: Codable, Equatable {
        case once
        case time(Int)
        case distance([Int])
    }

    struct Settings: Codable, Equatable {
        var enabled = true
        var leadMeters = 2000
        var repetition = Repetition.distance([500])

        var withRepeats: Bool { repetition != .once }
        var distanceSteps: [Int] {
            if case let .distance(steps) = repetition { return steps }
            return []
        }
    }

    var enabled = true
    private var categories: [Category: Settings] = [:]

    subscript(category: Category) -> Settings {
        get { categories[category] ?? Settings() }
        set { categories[category] = newValue }
    }

    mutating func setMaster(_ enabled: Bool) {
        self.enabled = enabled
        for category in Category.allCases { self[category].enabled = enabled }
    }

    mutating func setLead(_ meters: Int, for category: Category) {
        guard let first = Self.repeatOptions(meters).first else { return }
        self[category].leadMeters = meters
        self[category].repetition = .distance([first])
    }

    mutating func setRepeats(_ enabled: Bool, for category: Category) {
        let first = Self.repeatOptions(self[category].leadMeters).first
        self[category].repetition = enabled ? first.map { .distance([$0]) } ?? .once : .once
    }

    mutating func setTime(_ seconds: Int, for category: Category) {
        guard self[category].withRepeats, Self.timeOptions.contains(seconds) else { return }
        self[category].repetition = .time(seconds)
    }

    mutating func toggleStep(_ meters: Int, for category: Category) {
        let settings = self[category]
        guard settings.withRepeats, Self.repeatOptions(settings.leadMeters).contains(meters) else { return }
        var steps = Set(settings.distanceSteps)
        if !steps.insert(meters).inserted { steps.remove(meters) }
        self[category].repetition = steps.isEmpty ? .once : .distance(steps.sorted(by: >))
    }

    static func repeatOptions(_ lead: Int) -> [Int] {
        IosProfileVoiceRules.shared.repeatOptions(leadMeters: Int32(clamping: lead)).map { $0.intValue }
    }

    static func distanceLabel(_ meters: Int) -> String {
        if meters < 1000 { return "\(meters) м" }
        return (Double(meters) / 1000).formatted(.number.precision(.fractionLength(0...1))
            .locale(Locale(identifier: "ru_RU"))) + " км"
    }

    static func decode(_ data: Data) -> Self {
        guard var result = try? JSONDecoder().decode(Self.self, from: data) else { return Self() }
        for category in Category.allCases {
            var setting = result[category]
            if !leadOptions.contains(setting.leadMeters) { setting.leadMeters = 2000 }
            switch setting.repetition {
            case .once: break
            case let .time(seconds):
                if !timeOptions.contains(seconds) { setting.repetition = .once }
            case let .distance(steps):
                let valid = repeatOptions(setting.leadMeters).filter { steps.contains($0) }
                setting.repetition = valid.isEmpty ? .once : .distance(valid)
            }
            result[category] = setting
        }
        return result
    }
}

struct ProfileVoicePanel: View {
    var du61Only = false
    @Environment(\.dismiss) private var dismiss
    @Environment(\.scenePhase) private var scenePhase
    @AppStorage(ProfileVoicePreferences.storageKey) private var storedSettings = Data()
    @State private var preview: AVAudioPlayer?
    @State private var previewUnavailable = false

    private typealias Preferences = ProfileVoicePreferences
    private var settings: Preferences { Preferences.decode(storedSettings) }

    private var preferences: Binding<Preferences> {
        Binding(get: { settings }, set: {
            if let data = try? JSONEncoder().encode($0) { storedSettings = data }
        })
    }

    var body: some View {
        NavigationStack {
            Form {
                Section {
                    Toggle("Озвучка", isOn: Binding(get: { settings.enabled }, set: { enabled in
                        var next = settings
                        next.setMaster(enabled)
                        preferences.wrappedValue = next
                        if !enabled { preview?.stop() }
                    }))
                    .accessibilityIdentifier("profile.voice.master")
                }

                Section("Категории") {
                    ForEach(du61Only ? [.du61] : Preferences.Category.allCases) { category in
                        NavigationLink {
                            ProfileVoiceCategoryView(category: category, preferences: preferences)
                        } label: {
                            HStack(spacing: 8) {
                                categoryLabel(category)
                                    .fixedSize(horizontal: false, vertical: true)
                                    .layoutPriority(1)
                                Spacer(minLength: 4)
                                Text(status(category)).foregroundStyle(.secondary).fixedSize()
                            }
                            .accessibilityElement(children: .combine)
                        }
                        .accessibilityIdentifier("profile.voice.category.\(category.rawValue)")
                    }
                }

                Section {
                    Button(action: playPreview) { Label("Проверить голос", systemImage: "play.circle") }
                        .disabled(!settings.enabled)
                        .accessibilityIdentifier("profile.voice.preview")
                    if previewUnavailable {
                        Text("Не удалось воспроизвести пример.")
                            .font(.footnote).foregroundStyle(.secondary)
                    }
                } footer: {
                    Text(du61Only
                         ? "На составном плече Вера озвучивает ДУ‑61 только при подтверждённом движении по однозначно определённому пути. Оповещения справочные."
                         : "В поездке Вера озвучивает включённые категории, пока открыт профиль и GPS подтверждает движение по участку. Оповещения справочные.")
                }
            }
            .navigationTitle("Настройка голоса")
            .navigationBarTitleDisplayMode(.large)
            .toolbar { ToolbarItem(placement: .confirmationAction) {
                Button("Готово") { dismiss() }
                    .accessibilityIdentifier("profile.voice.done")
            } }
        }
        .onDisappear { preview?.stop() }
        .onChange(of: scenePhase) { if $0 != .active { preview?.stop() } }
    }

    private func categoryLabel(_ category: Preferences.Category) -> some View {
        HStack(spacing: 10) {
            Group {
                switch category {
                case .du61: Image(systemName: "exclamationmark.triangle")
                case .crossings: ProfileObjectSymbol.crossingGlyph.frame(width: 24, height: 21)
                case .brakeTests: ProfileObjectSymbol.brakeTestGlyph
                case .permanentSpeed: Image(systemName: "speedometer")
                }
            }
            .frame(width: 24)
            .accessibilityHidden(true)
            Text(category.title)
        }
        .foregroundStyle(.primary)
    }

    private func status(_ category: Preferences.Category) -> String {
        let choice = settings[category]
        return settings.enabled && choice.enabled ? Preferences.distanceLabel(choice.leadMeters) : "Выкл."
    }

    private func playPreview() {
        guard settings.enabled else { return }
        preview?.stop()
        do {
            guard let url = Bundle.main.url(forResource: "ProfileVoiceVeraPreview", withExtension: "wav") else {
                previewUnavailable = true
                return
            }
            let player = try AVAudioPlayer(contentsOf: url)
            preview = player
            previewUnavailable = !player.play()
        } catch {
            previewUnavailable = true
        }
    }
}

/// Native details page. Preferences and repeat transitions are the same as on the previous screen.
struct ProfileVoiceCategoryView: View {
    let category: ProfileVoicePreferences.Category
    @Binding var preferences: ProfileVoicePreferences

    private typealias Preferences = ProfileVoicePreferences
    private enum RepeatMode: String, CaseIterable {
        case time, distance

        var title: String {
            switch self {
            case .time: return "По времени"
            case .distance: return "По расстоянию"
            }
        }
    }

    private var choice: Preferences.Settings { preferences[category] }
    private var mode: RepeatMode {
        if case .time = choice.repetition { return .time }
        return .distance
    }

    var body: some View {
        Form {
            Section {
                Toggle("Озвучивать", isOn: Binding(get: { choice.enabled },
                    set: { preferences[category].enabled = $0 }))
                    .accessibilityIdentifier("profile.voice.enabled.\(category.rawValue)")
            }

            if choice.enabled {
                Section {
                    Picker("За сколько предупреждать", selection: Binding(get: { choice.leadMeters },
                           set: { preferences.setLead($0, for: category) })) {
                        ForEach(Preferences.leadOptions, id: \.self) { meters in
                            Text(Preferences.distanceLabel(meters)).tag(meters)
                        }
                    }
                    .pickerStyle(.menu)
                    .accessibilityIdentifier("profile.voice.lead.\(category.rawValue)")
                } footer: {
                    if category == .brakeTests {
                        Text("Дистанция и повторы относятся к приближению к месту пробы.")
                    }
                }

                Section("Повторы") {
                    Toggle("Повторять", isOn: Binding(get: { choice.withRepeats },
                           set: { preferences.setRepeats($0, for: category) }))
                        .accessibilityIdentifier("profile.voice.repeats.\(category.rawValue)")
                    if choice.withRepeats {
                        Picker("Режим", selection: Binding(get: { mode }, set: selectMode)) {
                            ForEach(RepeatMode.allCases, id: \.self) { mode in
                                Text(mode.title).tag(mode)
                            }
                        }
                        .pickerStyle(.menu)
                        .accessibilityIdentifier("profile.voice.mode.\(category.rawValue)")
                        if case let .time(seconds) = choice.repetition {
                            Picker("Интервал", selection: Binding(get: { seconds },
                                   set: { preferences.setTime($0, for: category) })) {
                                ForEach(Preferences.timeOptions, id: \.self) { seconds in
                                    Text("\(seconds) с").tag(seconds)
                                }
                            }
                            .pickerStyle(.menu)
                            .accessibilityIdentifier("profile.voice.time.\(category.rawValue)")
                        }
                    }
                }

                if choice.withRepeats && mode == .distance {
                    Section {
                        ForEach(Preferences.repeatOptions(choice.leadMeters), id: \.self) { meters in
                            let selected = choice.distanceSteps.contains(meters)
                            Button {
                                preferences.toggleStep(meters, for: category)
                            } label: {
                                HStack {
                                    Text(Preferences.distanceLabel(meters)).foregroundStyle(.primary)
                                    Spacer()
                                    if selected {
                                        Image(systemName: "checkmark").foregroundStyle(Color.accentColor)
                                            .accessibilityHidden(true)
                                    }
                                }
                                .contentShape(Rectangle())
                            }
                            .accessibilityAddTraits(selected ? .isSelected : [])
                            .accessibilityIdentifier("profile.voice.distance.\(category.rawValue).\(meters)")
                        }
                    } header: {
                        Text("Расстояния повтора")
                    } footer: {
                        Text("Можно выбрать несколько расстояний.")
                    }
                }
            }
        }
        .navigationTitle(category.title)
        .navigationBarTitleDisplayMode(.inline)
    }

    private func selectMode(_ mode: RepeatMode) {
        guard mode != self.mode else { return }
        switch mode {
        case .time:
            if let first = Preferences.timeOptions.first { preferences.setTime(first, for: category) }
        case .distance:
            preferences.setRepeats(true, for: category)
        }
    }
}

struct ProfileDU61Editor: View {
    let profile: TrainTrackProfile
    let place: ProfileDU61Draft.Place
    let defaultTrack: String?
    let save: (ProfileLocalDU61Store.Entry) async -> Bool
    let onSaved: () -> Void
    let existing: ProfileLocalDU61Store.Entry?
    @State private var kind = ProfileDU61Draft.Kind.speed
    @State private var kmStart: String
    @State private var pkStart: String
    @State private var kmEnd = ""
    @State private var pkEnd = ""
    @State private var speed = ""
    @State private var note = ""
    @State private var chosenTrack: String?
    @State private var saveFailed = false
    @State private var saving = false

    init(profile: TrainTrackProfile, place: ProfileDU61Draft.Place, defaultTrack: String?,
         existing: ProfileLocalDU61Store.Entry? = nil, onSaved: @escaping () -> Void = {},
         save: @escaping (ProfileLocalDU61Store.Entry) async -> Bool) {
        self.profile = profile
        self.place = place
        self.defaultTrack = defaultTrack
        self.save = save
        self.onSaved = onSaved
        self.existing = existing
        let index = existing.map { Int(($0.begin * 10).rounded()) }
            ?? place.stationAxis.flatMap { ProfileMileageInput(profile: profile).picketIndex(at: $0) }
        _kmStart = State(initialValue: index.map { String($0 / 10) } ?? "")
        _pkStart = State(initialValue: index.map { String($0 % 10 + 1) } ?? "")
        let endIndex = existing.map { Int(($0.end * 10).rounded()) }
        _kmEnd = State(initialValue: endIndex.map { String($0 / 10) } ?? "")
        _pkEnd = State(initialValue: endIndex.map { String($0 % 10 + 1) } ?? "")
        _kind = State(initialValue: existing?.kind ?? .speed)
        _speed = State(initialValue: existing?.speed.map(String.init) ?? "")
        _note = State(initialValue: existing?.note ?? "")
        _chosenTrack = State(initialValue: existing?.track)
    }

    private var start: Double? { ProfileDU61Draft.mileage(km: kmStart, picket: pkStart) }
    private var end: Double? { ProfileDU61Draft.mileage(km: kmEnd, picket: pkEnd) }
    private var omittedEnd: Bool {
        kmEnd.trimmingCharacters(in: .whitespacesAndNewlines).isEmpty &&
            pkEnd.trimmingCharacters(in: .whitespacesAndNewlines).isEmpty
    }
    private var placement: ProfileDU61Draft.Placement? {
        guard let start, omittedEnd || end != nil else { return nil }
        return ProfileDU61Draft.place(profile: profile, at: place, begin: start, end: end)
    }
    private var path: String? {
        guard let paths = placement?.paths else { return nil }
        if let chosenTrack, paths.contains(chosenTrack) { return chosenTrack }
        if paths.count == 1 { return paths.first }
        return defaultTrack.flatMap { paths.contains($0) ? $0 : nil }
    }
    private var trackSelection: Binding<String?> {
        Binding(get: { path }, set: { chosenTrack = $0 })
    }
    private var entry: ProfileLocalDU61Store.Entry? {
        guard let start, let placement, let metadata = profile.server,
              placement.paths.isEmpty || path != nil else { return nil }
        let limit = kind == .speed ? Int(speed.trimmingCharacters(in: .whitespacesAndNewlines)) : nil
        let body = note.trimmingCharacters(in: .whitespacesAndNewlines)
        guard kind != .speed || limit.map({ (1...200).contains($0) }) == true,
              kind != .other || !body.isEmpty, body.unicodeScalars.count <= 500 else { return nil }
        return .init(id: existing?.id ?? UUID(), kind: kind, place: place.name, note: body, speed: limit, track: path, begin: start,
                     end: end == start ? start + 0.1 : (end ?? start + 0.1),
                     fromAxis: placement.from, toAxis: placement.to, version: metadata.version, axisHash: metadata.axisHash)
    }

    var body: some View {
        Form {
            Section(place.name) {
                Picker("Вид", selection: $kind) {
                    ForEach(ProfileDU61Draft.Kind.allCases) { Text($0.title).tag($0) }
                }
                if kind == .speed {
                    TextField("Ограничение, км/ч", text: $speed).keyboardType(.numberPad)
                        .accessibilityIdentifier("profile.du61.speed")
                }
            }
            Section("Начало") { coordinateFields(km: $kmStart, pk: $pkStart, key: "start") }
            Section {
                coordinateFields(km: $kmEnd, pk: $pkEnd, key: "end")
                if start != nil, (omittedEnd || end != nil), placement == nil {
                    Text("Границы должны однозначно находиться на выбранной станции или перегоне, вне разрывов профиля.")
                        .font(.footnote).foregroundStyle(DSColor.warning)
                }
            } header: {
                Text("Конец")
            } footer: {
                if omittedEnd || (start != nil && start == end) {
                    Text("Если конец не указан или совпадает с началом, предупреждение займёт один пикет.")
                }
            }
            if let paths = placement?.paths, !paths.isEmpty {
                Picker("Путь", selection: trackSelection) {
                    if path == nil { Text("Выберите путь").tag(String?.none) }
                    ForEach(paths, id: \.self) { Text($0).tag(String?.some($0)) }
                }
                .accessibilityIdentifier("profile.du61.track")
            }
            Section {
                TextField(kind == .other ? "Примечание (обязательно)" : "Примечание", text: $note, axis: .vertical)
                    .lineLimit(2...5)
                if note.unicodeScalars.count > 500 {
                    Text("Не более 500 символов.").foregroundStyle(DSColor.warning)
                }
                if saveFailed {
                    Text("Не удалось сохранить. Проверьте, что открыт тот же профиль и аккаунт.")
                        .foregroundStyle(DSColor.warning)
                }
            }
        }
        .navigationTitle(existing == nil ? "Новое предупреждение" : "Редактировать предупреждение")
        .navigationBarTitleDisplayMode(.inline)
        .toolbar {
            ToolbarItem(placement: .confirmationAction) {
                Button("Сохранить") {
                    guard let entry, !saving else { return }
                    saving = true
                    Task { @MainActor in
                        let ok = await save(entry)
                        saving = false
                        if ok { onSaved() } else { saveFailed = true }
                    }
                }
                .disabled(entry == nil || saving)
                .accessibilityIdentifier("profile.du61.save")
            }
        }
        .interactiveDismissDisabled(saving)
    }

    private func coordinateFields(km: Binding<String>, pk: Binding<String>, key: String) -> some View {
        HStack(spacing: 12) {
            TextField("Километр", text: km).keyboardType(.numberPad)
                .accessibilityLabel("Километр").accessibilityIdentifier("profile.du61.\(key).km")
            Divider()
            TextField("Пикет", text: pk).keyboardType(.numberPad)
                .accessibilityLabel("Пикет").accessibilityIdentifier("profile.du61.\(key).pk")
        }
    }
}
