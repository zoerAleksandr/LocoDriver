import ComposeApp
import SwiftUI
import UIKit

struct TrainMapAutoRecordControl: View {
    let trainID: String?
    var showsDetails = true
    @ObservedObject private var recorder = TrainMapAutoRecorder.shared
    @State private var confirmSwitch = false
    @State private var missingConsent = false

    private var canStop: Bool { recorder.starting || (recorder.running && !recorder.conflicts(with: trainID)) }

    var body: some View {
        Group {
            if showsDetails {
                VStack(alignment: .leading, spacing: 5) {
                    HStack { recordingButton; Spacer(minLength: 0) }
                    TrainMapAutoRecordStatus()
                }
            } else {
                recordingButton
            }
        }
        .alert("Сохранение треков выключено", isPresented: $missingConsent) {
            Button("Настроить автозапись") { openSetup(settingsOnly: false) }
            Button("Отмена", role: .cancel) {}
        } message: {
            Text("Ваши настройки предусматривают запись трека. Перед запуском разрешите его сохранение или выберите только прибытия и отправления.")
        }
        .confirmationDialog("Переключить запись на другой поезд?", isPresented: $confirmSwitch, titleVisibility: .visible) {
            Button("Переключить и начать запись") {
                if let options = recorder.savedOptions { recorder.start(trainID: trainID, options: options, replacing: true) }
            }
            Button("Отмена", role: .cancel) {}
        } message: {
            Text("Данные прежнего поезда сохранятся.")
        }
    }

    private var recordingButton: some View {
        Button(action: activate) {
            HStack(spacing: 6) {
                if recorder.running || recorder.starting {
                    TrainAutoRecordIndicator(pulsing: recorder.running)
                } else {
                    Image(systemName: "record.circle").font(.system(size: 13, weight: .semibold))
                }
                Text("Автозапись")
                    .font(.subheadline.weight(.semibold))
                    .fixedSize(horizontal: true, vertical: false)
            }
            .padding(.horizontal, 11)
            .padding(.vertical, 7)
            .foregroundStyle(recorder.running ? .white : DSColor.accent)
            .background(recorder.running ? DSColor.recordingFill : DSColor.accentSoft, in: Capsule())
            .frame(minHeight: 44)
            .contentShape(Rectangle())
        }
        .buttonStyle(.plain)
        .accessibilityIdentifier("trainMap.autoRecord")
        .accessibilityLabel(canStop ? "Остановить автозапись" : "Автозапись")
        .accessibilityValue(recorder.running ? "Запись включена" : (recorder.starting ? "Запускается" : "Выключена"))
        .contextMenu {
            Button { openSetup(settingsOnly: true) } label: {
                Label("Настроить автозапись", systemImage: "slider.horizontal.3")
            }
        }
    }

    private func openSetup(settingsOnly: Bool) {
        AppRouter.shared.show(.trainAutoRecord(trainID: trainID, settingsOnly: settingsOnly))
    }

    private func activate() {
        switch recorder.quickAction(trainID: trainID) {
        case .setup: openSetup(settingsOnly: false)
        case .stop: recorder.stop()
        case .needsTrackConsent: missingConsent = true
        case .switchTrain: confirmSwitch = true
        case .start:
            if let options = recorder.savedOptions { recorder.start(trainID: trainID, options: options) }
        }
    }
}

private struct TrainAutoRecordIndicator: View {
    let pulsing: Bool
    @Environment(\.accessibilityReduceMotion) private var reduceMotion
    @Environment(\.scenePhase) private var scenePhase

    var body: some View {
        Group {
            if pulsing && !reduceMotion && scenePhase == .active {
                TimelineView(.animation(minimumInterval: 1.0 / 12.0)) { context in
                    let phase = context.date.timeIntervalSinceReferenceDate * 2 * .pi / 1.8
                    Circle().opacity(0.65 + 0.35 * cos(phase))
                }
            } else {
                Circle()
            }
        }
        .frame(width: 8, height: 8)
        .accessibilityHidden(true)
    }
}

struct TrainMapAutoRecordStatus: View {
    @ObservedObject private var recorder = TrainMapAutoRecorder.shared

    var body: some View {
        if let message = recorder.message {
            Text(message).font(.caption).foregroundStyle(.secondary)
        } else if recorder.running, recorder.signalWeak {
            Label("Слабый GPS", systemImage: "location.slash").font(.caption).foregroundStyle(.orange)
        } else if recorder.interrupted {
            Text("Можно возобновить").font(.caption).foregroundStyle(.secondary)
        }
    }
}

struct TrainAutoRecordScreen: View {
    let trainID: String?
    let settingsOnly: Bool
    @ObservedObject private var recorder = TrainMapAutoRecorder.shared
    @State private var choices: TrainAutoRecordOptions
    @State private var canRecordStations: Bool?
    @State private var hasTrackConsent: Bool
    @State private var confirmConsent = false
    @State private var confirmSwitch = false
    @Environment(\.openURL) private var openURL
    @Environment(\.dismiss) private var dismiss

    init(trainID: String?, settingsOnly: Bool = false) {
        self.trainID = trainID
        self.settingsOnly = settingsOnly
        let recorder = TrainMapAutoRecorder.shared
        _choices = State(initialValue: recorder.savedOptions ?? recorder.initialOptions(trainID: trainID))
        _hasTrackConsent = State(initialValue: recorder.hasTrackConsent)
    }

    private var switching: Bool { recorder.conflicts(with: trainID) }
    private var showsActiveSession: Bool { !settingsOnly && recorder.running && !switching }
    private var resuming: Bool { recorder.canResume(trainID: trainID) }
    private var selectableStations: Bool { settingsOnly || canRecordStations == true }
    private var missingConsent: Bool { choices.track && !hasTrackConsent }
    private var selection: TrainAutoRecordOptions { .init(track: choices.track, stations: selectableStations && choices.stations) }

    var body: some View {
        Form {
            if showsActiveSession {
                activeSession
            } else {
                options
            }
            if !settingsOnly, let message = recorder.message {
                Section {
                    Text(message).foregroundStyle(.secondary)
                    if message.contains("геопозици") {
                        Button("Открыть настройки iPhone") {
                            if let url = URL(string: UIApplication.openSettingsURLString) { openURL(url) }
                        }
                    }
                }
            }
        }
        .navigationTitle(settingsOnly ? "Настройки автозаписи" : "Автозапись")
        .navigationBarTitleDisplayMode(.inline)
        .toolbar(.visible, for: .navigationBar)
        .accessibilityIdentifier("trainAutoRecord.screen")
        .task(id: resuming) { await resolveDestination() }
        .onAppear { hasTrackConsent = recorder.hasTrackConsent }
        .alert("Разрешить сохранение треков?", isPresented: $confirmConsent) {
            Button(settingsOnly ? "Разрешить и сохранить" : "Разрешить и начать") {
                // Defaults and pressing Start alone never grant consent. Only this confirmation does.
                recorder.grantTrackConsentAfterConfirmation()
                hasTrackConsent = recorder.hasTrackConsent
                finishSetup(with: selection)
            }
            if selection.stations {
                Button(settingsOnly ? "Сохранить без трека" : "Начать без трека") {
                    choices.track = false
                    finishSetup(with: .init(track: false, stations: true))
                }
            }
            Button("Отмена", role: .cancel) {}
        } message: {
            Text("При сохранении трека записываются точки пути, время и скорость. Треки хранятся до 180 дней, кроме избранных. Для аккаунта с синхронизацией они могут храниться на сервере в зашифрованном виде. Разрешение можно отозвать в «Данных и конфиденциальности».")
        }
        .confirmationDialog("Переключить запись на другой поезд?", isPresented: $confirmSwitch, titleVisibility: .visible) {
            Button("Переключить и начать запись") { saveAndStart(replacing: true) }
            Button("Отмена", role: .cancel) {}
        } message: {
            Text("Данные прежнего поезда сохранятся. Новые данные будут записываться для выбранного поезда.")
        }
    }

    private var options: some View {
        Group {
            Section {
                Toggle(isOn: $choices.track) {
                    Label("Сохранять трек", systemImage: "point.topleft.down.to.point.bottomright.curvepath")
                }
                .accessibilityIdentifier("trainAutoRecord.track")
                Toggle(isOn: Binding(get: { selection.stations }, set: { choices.stations = $0 })) {
                    Label("Прибытия и отправления", systemImage: "clock")
                }
                .disabled(!selectableStations)
                .accessibilityIdentifier("trainAutoRecord.stations")
            } header: {
                Text("Что записывать")
            } footer: {
                VStack(alignment: .leading, spacing: 6) {
                    if canRecordStations == false && !settingsOnly {
                        Text("Без текущего маршрута или поезда доступен только трек.")
                    } else {
                        Text("Можно включить оба пункта. Трек появится в «Моих треках», а станции и время запишутся в поезд.")
                    }
                }
            }
            Section {
                if recorder.starting && !settingsOnly {
                    ProgressView("Запускаю автозапись…")
                    Button("Отменить запуск", role: .cancel) { recorder.stop() }
                } else {
                    Button(actionTitle) {
                        if missingConsent { confirmConsent = true }
                        else { finishSetup(with: selection) }
                    }
                    .fontWeight(.semibold)
                    .disabled((!settingsOnly && canRecordStations == nil) || !selection.canStart)
                    .accessibilityIdentifier("trainAutoRecord.start")
                }
            } footer: {
                if settingsOnly {
                    Text("Новый выбор будет действовать со следующего запуска записи.")
                } else {
                    Text("Выбор сохранится. В следующий раз запись запустится сразу. Изменить выбор можно долгим нажатием на «Автозапись».")
                }
            }
        }
    }

    private var actionTitle: String {
        if settingsOnly { return "Сохранить настройки" }
        if switching { return "Переключить поезд" }
        return resuming ? "Возобновить автозапись" : "Начать автозапись"
    }

    private var activeSession: some View {
        Group {
            Section("Сейчас записывается") {
                if recorder.savesTrack { Label("Трек поездки", systemImage: "point.topleft.down.to.point.bottomright.curvepath") }
                if recorder.recordsStations { Label("Прибытия и отправления", systemImage: "clock") }
                if recorder.signalWeak {
                    Label("Слабый GPS", systemImage: "location.slash").foregroundStyle(.orange)
                } else if let speed = recorder.speedKmh {
                    LabeledContent("Скорость", value: "\(speed.formatted(.number.precision(.fractionLength(0)))) км/ч")
                }
            }
            Section {
                Button("Остановить автозапись", role: .destructive) { recorder.stop() }
                    .accessibilityIdentifier("trainAutoRecord.stop")
            } footer: {
                Text("Можно вернуться назад: запись продолжится.")
            }
        }
    }

    private func finishSetup(with options: TrainAutoRecordOptions) {
        guard options.canStart, !options.track || recorder.hasTrackConsent else { return }
        if settingsOnly {
            recorder.saveOptions(options)
            dismiss()
        } else if switching {
            confirmSwitch = true
        } else {
            saveAndStart(options: options)
        }
    }

    private func saveAndStart(options: TrainAutoRecordOptions? = nil, replacing: Bool = false) {
        let options = options ?? selection
        guard options.canStart, !options.track || recorder.hasTrackConsent else { return }
        recorder.saveOptions(options)
        recorder.start(trainID: trainID, options: options, replacing: replacing)
    }

    @MainActor private func resolveDestination() async {
        if settingsOnly {
            canRecordStations = true
        } else if resuming {
            canRecordStations = recorder.recordingTrainID != nil
        } else if trainID != nil {
            canRecordStations = true
        } else {
            let context = try? await IosViewModelHelper.shared.getTrainMapSource().homeSelection(recordingTrainId: nil)
            guard !Task.isCancelled else { return }
            canRecordStations = context?.routeId != nil
        }
    }
}
