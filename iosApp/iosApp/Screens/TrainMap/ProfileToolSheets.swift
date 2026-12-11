import AVFoundation
import SwiftUI

enum ProfileToolSheet: String, Identifiable {
    case length, position, note, savedNote, warnings, voice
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
        return mileage.axis(for: Double(index) / 10, near: initialAxisKm, in: segment,
                            keepInitialPicket: isNote)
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
            return isNote && !mileage.segments.isEmpty
                ? "Км встречается в нескольких местах. Выберите перегон."
                : "Км встречается в нескольких местах. Сначала укажите точку на профиле."
        }
        return "Такого километра и пикета нет на этом участке."
    }
    private var segment: ProfileMileageInput.Segment? {
        mileage.segments.first { $0.id == segmentID }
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
                    if isNote {
                        Picker("Перегон", selection: $segmentID) {
                            Text("Не указан").tag(Int?.none)
                            ForEach(mileage.segments) { Text($0.name).tag(Int?.some($0.id)) }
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

struct ProfileVoicePanel: View {
    @Environment(\.dismiss) private var dismiss
    @AppStorage("profileVoicePreviewRate") private var rate = Double(AVSpeechUtteranceDefaultSpeechRate)
    @State private var speech = AVSpeechSynthesizer()

    var body: some View {
        NavigationStack {
            Form {
                Section {
                    Slider(value: $rate, in: 0.35...0.60) { Text("Скорость речи") }
                    Button("Проверить голос") {
                        speech.stopSpeaking(at: .immediate)
                        let sample = AVSpeechUtterance(string: "Проверка голоса. Оповещения профиля не подключены.")
                        sample.voice = AVSpeechSynthesisVoice(language: "ru-RU")
                        sample.rate = Float(rate)
                        speech.speak(sample)
                    }
                } footer: {
                    Text("Это проверка озвучки. Голосовые предупреждения по маршруту ещё не подключены.")
                }
            }
            .navigationTitle("Голос ДУ-61")
            .navigationBarTitleDisplayMode(.inline)
            .toolbar { ToolbarItem(placement: .confirmationAction) { Button("Готово") { dismiss() } } }
        }
        .onDisappear { speech.stopSpeaking(at: .immediate) }
    }
}
