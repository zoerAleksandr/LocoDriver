import ComposeApp
import SwiftUI

struct TrainMapShoulderEditor: View {
    private enum Endpoint: String, Identifiable {
        case from, to, via
        var id: String { rawValue }
        var title: String {
            switch self {
            case .from: return "Станция отправления"
            case .to: return "Станция прибытия"
            case .via: return "Промежуточная станция"
            }
        }
    }

    @Environment(\.dismiss) private var dismiss
    let phase: ServicePhase?
    let onSaved: (ServicePhase) -> Void
    @State private var from: IosMapStationChoice?
    @State private var to: IosMapStationChoice?
    @State private var via: [IosMapStationChoice]
    @State private var distance: String
    @State private var endpoint: Endpoint?
    @State private var busy = false
    @State private var error: String?

    init(phase: ServicePhase?, onSaved: @escaping (ServicePhase) -> Void) {
        self.phase = phase
        self.onSaved = onSaved
        _from = State(initialValue: phase.flatMap { value in value.departurePoint.map { .init(name: value.departureStation, detail: "", point: $0) } })
        _to = State(initialValue: phase.flatMap { value in value.arrivalPoint.map { .init(name: value.arrivalStation, detail: "", point: $0) } })
        _via = State(initialValue: (phase?.intermediateStations ?? []).compactMap { station in
            guard let lat = station.latitude?.doubleValue, let lon = station.longitude?.doubleValue else { return nil }
            return .init(name: station.name, detail: "", point: .init(latitude: lat, longitude: lon, osmId: station.osmId, esr: station.esr))
        })
        _distance = State(initialValue: phase.map { String($0.distance) } ?? "")
    }

    var body: some View {
        NavigationStack {
            Form {
                Section("Крайние станции") {
                    Button { endpoint = .from } label: {
                        LabeledContent("Отправление", value: from?.name ?? phase?.departureStation ?? "Выбрать")
                    }
                    Button { endpoint = .to } label: {
                        LabeledContent("Прибытие", value: to?.name ?? phase?.arrivalStation ?? "Выбрать")
                    }
                }
                Section("Через станции по порядку") {
                    ForEach(Array(via.enumerated()), id: \.offset) { _, stop in Text(stop.name) }
                        .onDelete { via.remove(atOffsets: $0) }
                        .onMove { via.move(fromOffsets: $0, toOffset: $1) }
                    Button { endpoint = .via } label: { Label("Добавить станцию", systemImage: "plus") }
                }
                Section("Расстояние для маршрута") {
                    TextField("Километры", text: $distance).keyboardType(.numberPad)
                    Text("После сохранения карта проложит путь по рельсам. Выбранный вариант не перезаписывает расстояние для расчёта оплаты.")
                        .font(.caption).foregroundStyle(.secondary)
                }
                if let error { Text(error).foregroundStyle(.red) }
            }
            .navigationTitle(phase == nil ? "Новое плечо" : "Редактировать плечо")
            .navigationBarTitleDisplayMode(.inline)
            .toolbar {
                ToolbarItem(placement: .cancellationAction) { Button("Отмена") { dismiss() } }
                ToolbarItemGroup(placement: .confirmationAction) {
                    if !via.isEmpty { EditButton() }
                    Button("Сохранить") { save() }.disabled(from == nil || to == nil || busy || Int(distance.isEmpty ? "0" : distance) == nil)
                }
            }
            .sheet(item: $endpoint) { side in
                TrainMapStationLookup(title: side.title,
                                      startingQuery: side == .from ? (from?.name ?? phase?.departureStation ?? "") :
                                                     side == .to ? (to?.name ?? phase?.arrivalStation ?? "") : "") { choice in
                    switch side {
                    case .from: from = choice
                    case .to: to = choice
                    case .via: if via.count < 20 { via.append(choice) }
                    }
                }
            }
        }
    }

    private func save() {
        guard let from, let to, let km = Int32(distance.isEmpty ? "0" : distance) else { return }
        busy = true
        error = nil
        Task {
            defer { busy = false }
            guard let phase = try? await IosViewModelHelper.shared.getTrainMapSource().saveMapShoulder(
                phaseId: phase?.id, from: from, to: to, via: via, distanceKm: km
            ) else {
                error = "Не удалось сохранить плечо. Проверьте станции и расстояние."
                return
            }
            onSaved(phase)
            dismiss()
        }
    }
}

private struct TrainMapStationLookup: View {
    @Environment(\.dismiss) private var dismiss
    let title: String
    let select: (IosMapStationChoice) -> Void
    @State private var query: String
    @State private var run = 0
    @State private var choices: [IosMapStationChoice] = []
    @State private var busy = false
    @State private var error: String?

    init(title: String, startingQuery: String, select: @escaping (IosMapStationChoice) -> Void) {
        self.title = title
        self.select = select
        _query = State(initialValue: startingQuery)
    }

    var body: some View {
        NavigationStack {
            Form {
                Section {
                    TextField("Название или код ЕСР", text: $query).submitLabel(.search).onSubmit { search() }
                    Button("Найти") { search() }.disabled(query.trimmingCharacters(in: .whitespacesAndNewlines).count < 2)
                }
                if busy { ProgressView() }
                if let error { Text(error).foregroundStyle(.secondary) }
                ForEach(Array(choices.enumerated()), id: \.offset) { _, item in
                    Button { select(item); dismiss() } label: {
                        VStack(alignment: .leading) {
                            Text(item.name)
                            if !item.detail.isEmpty { Text(item.detail).font(.caption).foregroundStyle(.secondary) }
                        }
                    }
                }
            }
            .navigationTitle(title).navigationBarTitleDisplayMode(.inline)
            .toolbar { ToolbarItem(placement: .cancellationAction) { Button("Закрыть") { dismiss() } } }
            .task(id: run) {
                guard run > 0 else { return }
                busy = true
                defer { if !Task.isCancelled { busy = false } }
                let source = IosMapPlanningSource(authSession: IosViewModelHelper.shared.getAuthSessionHolder())
                do {
                    let result = try await source.lookupStation(name: query)
                    guard !Task.isCancelled else { return }
                    choices = result
                    error = result.isEmpty ? "Станции не найдены." : nil
                } catch {
                    if !Task.isCancelled { self.error = "Не удалось найти станции. Проверьте сеть." }
                }
            }
        }
    }

    private func search() {
        guard query.trimmingCharacters(in: .whitespacesAndNewlines).count >= 2 else { return }
        choices = []
        error = nil
        run += 1
    }
}
