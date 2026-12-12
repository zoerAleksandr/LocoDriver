import ComposeApp
import SwiftUI

struct BrakeCertificateIosView: View {
    var routeID: String? = nil
    var trainID: String? = nil
    private enum Tab: String, CaseIterable {
        case blank = "Бланк", calculation = "Расчёт", measures = "Замеры", reference = "Справочник"
    }

    @State private var tab: Tab = .blank
    @State private var reverse = false
    @State private var draft: [String: Any] = [:]
    @State private var linkedRoute: String?
    @State private var linkedTrain: String?
    @State private var dirty = false
    @State private var saving: Task<Bool, Never>?
    @State private var busy = false
    @State private var message: String?
    @State private var choices: [IosBrakeCertificateTrain] = []
    @State private var choose = false
    @State private var kind = "II"
    @State private var started: Date?
    @State private var measured: Double?
    @State private var showChange = false
    @State private var cutout = false
    private struct ChangeRow: Identifiable {
        let id = UUID()
        var attached = false
        var pressure = ""
        var axles = ""
    }
    @State private var changeRows = [ChangeRow()]
    @State private var densityTarget = ""
    @State private var densityReplacement: String?
    @State private var changeStation = ""
    @State private var changeWeight = ""
    @State private var changeIssue: String?
    private var source: IosBrakeCertificateSource { IosViewModelHelper.shared.getBrakeCertificateSource() }
    private var payload: String {
        guard let data = try? JSONSerialization.data(withJSONObject: draft, options: [.sortedKeys]) else { return "{}" }
        return String(decoding: data, as: UTF8.self)
    }

    var body: some View {
        VStack(spacing: 0) {
            Picker("Раздел", selection: $tab) {
                ForEach(Tab.allCases, id: \.self) { Text($0.rawValue).tag($0) }
            }
            .pickerStyle(.segmented).padding()
            if tab == .blank || tab == .calculation { status }
            Form {
                switch tab {
                case .blank: blank
                case .calculation: calculation
                case .measures: measures
                case .reference: reference
                }
            }
            .disabled(busy)
        }
        .navigationTitle("Справка ВУ-45")
        .navigationBarTitleDisplayMode(.inline)
        .toolbar {
            if linkedTrain != nil {
                ToolbarItem(placement: .primaryAction) {
                    Button("Сохранить") { Task { await save() } }.disabled(!dirty || busy)
                }
            }
        }
        .task {
            if let routeID, let trainID { await load(routeID, trainID) }
        }
        .task(id: payload) {
            guard dirty, let linkedRoute, let linkedTrain, let data = try? JSONSerialization.data(withJSONObject: draft) else { return }
            try? await Task.sleep(nanoseconds: 1_000_000_000)
            guard !Task.isCancelled else { return }
            let snapshot = String(decoding: data, as: UTF8.self)
            await saveSnapshot(snapshot, route: linkedRoute, train: linkedTrain)
        }
        .onDisappear {
            if dirty, let linkedRoute, let linkedTrain {
                let snapshot = payload
                Task { await saveSnapshot(snapshot, route: linkedRoute, train: linkedTrain) }
            }
        }
        .sheet(isPresented: $choose) {
            NavigationStack {
                List(choices, id: \.trainId) { option in
                    Button(option.title) { choose = false; Task { await load(option.routeId, option.trainId) } }
                }
                .navigationTitle("Выберите поезд")
            }
        }
        .sheet(isPresented: $showChange) { changeEditor }
        .confirmationDialog(densityReplacement ?? "Заменить замер?", isPresented: Binding(
            get: { densityReplacement != nil }, set: { if !$0 { densityReplacement = nil } }
        ), titleVisibility: .visible) {
            Button("Заменить", role: .destructive) { transferDensity(confirmed: true) }
            Button("Отмена", role: .cancel) {}
        }
        .alert("Справка ВУ-45", isPresented: Binding(get: { message != nil }, set: { if !$0 { message = nil } })) {
            Button("Закрыть", role: .cancel) { message = nil }
        } message: { Text(message ?? "") }
    }

    private var status: some View {
        let result = source.calculate(payload: payload)
        let resolver = BrakeStatusResolver.shared
        let verdict = resolver.resolve(result: result, hasData: resolver.isCalculated(result: result))
        let speed = source.speed(payload: payload)
        let tint: Color = verdict.level == .danger ? .red
            : verdict.level == .warning ? .orange : verdict.level == .ok ? .green : .secondary
        return HStack(spacing: 10) {
            if let speed { Text("\(speed.intValue) км/ч").font(.headline.monospacedDigit()) }
            Text(verdict.headline)
                .font(.subheadline)
                .foregroundStyle(tint)
                .frame(maxWidth: .infinity, alignment: .leading)
        }
        .padding(.horizontal).padding(.bottom, 8)
        .accessibilityIdentifier("vu45.status")
    }

    @ViewBuilder private var calculation: some View {
        Section {
            Button("Заполнить из маршрута") {
                Task {
                    choices = (try? await source.availableTrains(currentOnly: true)) ?? []
                    if choices.count == 1, let first = choices.first { await load(first.routeId, first.trainId) }
                    else if choices.isEmpty { message = "В текущем маршруте нет поезда." }
                    else { choose = true }
                }
            }
        }
        Section("Поезд") {
            Picker("Категория", selection: string("categoryId", "FREIGHT_LOADED")) {
                ForEach(source.categories(), id: \.id) { Text("\($0.title) · \($0.norm)").tag($0.id) }
            }
            Picker("Уклон", selection: Binding(get: { draft["slope"] as? String ?? "S006" }, set: { key in
                put("slope", key)
                if let slope = source.slopes().first(where: { $0.name == key }) { put("grade", slope.grade.name) }
            })) {
                ForEach(source.slopes(), id: \.name) { Text($0.slopeText).tag($0.name) }
            }
            Toggle("Трёхзначная автоблокировка", isOn: flag("autoblock3"))
            field("Вес состава, тс", "weight", number: true)
            field("Всего осей", "totalAxles", number: true)
        }
        Section("Нажатие") {
            Toggle("Указать группы осей", isOn: flag("rowsMode"))
            if draft["rowsMode"] as? Bool == true {
                ForEach(Array(rows("rows").indices), id: \.self) { i in
                    HStack { rowField("Нажатие", array: "rows", i, key: "pressure", number: true)
                        rowField("Оси", array: "rows", i, key: "axles", number: true)
                        Button(role: .destructive) { remove("rows", at: i) } label: { Image(systemName: "minus.circle") }.buttonStyle(.borderless)
                    }
                }
                Button("Другое нажатие") { put("rows", rows("rows") + [["pressure": "", "axles": ""]]) }
            } else { field("Среднее нажатие на ось, тс", "avgPressure", number: true) }
        }
        Section("Локомотив") {
            Toggle("Учитывать локомотив", isOn: flag("locoEnabled"))
            if draft["locoEnabled"] as? Bool == true {
                field("Вес локомотива, тс", "locoWeight", number: true)
                field("Оси локомотива", "locoAxles", number: true)
                field("Нажатие на ось, тс", "locoPressure", number: true)
            }
            field("Объём главных резервуаров, л", "customVolume", number: true)
            field("Количество локомотивов", "locoCount", number: true, fallback: "1")
            if !source.isPassenger(payload: payload) { field("Зарядное давление", "chargePressure", number: true) }
        }
        if let result = source.calculate(payload: payload) {
            Section("Результат") {
                value("Потребное нажатие, тс", result.requiredPressure)
                value("Фактическое нажатие, тс", result.actualPressure)
                value("Нажатие на 100 тс веса", result.actualPer100)
                if let axles = result.requiredManualAxles { LabeledContent("Потребные ручные оси", value: String(axles.intValue)) }
                ForEach(result.warnings, id: \.self) { Text($0).foregroundStyle(.secondary) }
            }
        }
    }

    @ViewBuilder private var blank: some View {
        if !source.isPassenger(payload: payload) {
            Picker("Сторона", selection: $reverse) {
                Text("Лицевая").tag(false); Text("Оборот").tag(true)
            }.pickerStyle(.segmented)
        }
        if reverse && !source.isPassenger(payload: payload) {
            Section("Опробования в пути") {
                ForEach(Array(rows("turnaround").indices), id: \.self) { i in
                    DisclosureGroup(rows("turnaround")[i]["stationName"] as? String ?? "Без станции") {
                        rowField("Станция", array: "turnaround", i, key: "stationName")
                        rowField("Вид опробования", array: "turnaround", i, key: "testKind")
                        rowField("Время опробования", array: "turnaround", i, key: "readinessTime")
                        rowField("Табельный номер", array: "turnaround", i, key: "inspectorTab")
                        if let density = rows("turnaround")[i]["densitySec"] as? Double {
                            value("Плотность, с", density)
                        }

                        rowField("Новый вес", array: "turnaround", i, key: "newWeight", number: true)
                        rowField("Новые оси", array: "turnaround", i, key: "newAxles", number: true)
                        rowField("Потребное нажатие", array: "turnaround", i, key: "newRequired", number: true)
                        rowField("Фактическое нажатие", array: "turnaround", i, key: "newActual", number: true)
                        Button("Удалить запись", role: .destructive) { remove("turnaround", at: i) }
                    }
                }
                Button("Отцепка / прицепка") { beginChange(cutout: false) }
                Button("Отключить тормоза") { beginChange(cutout: true) }
                Button("Добавить опробование") {
                    put("turnaround", rows("turnaround") + [["id": "m-" + UUID().uuidString, "stationName": "Новая запись"]])
                }
            }
        } else {
            Section("Шапка справки") {
                field("Штемпель станции", "station")
                field("Дата", "date")
                field("Время выдачи", "issueTime")
                field("Серия локомотива", "locoSeries")
                field("Номер локомотива", "locoNumber")
                field("Номер поезда", "trainNumber")
                field("Вес поезда, тс", "weight", number: true)
                field("Всего осей", "totalAxles", number: true)
            }
            Section("Тормозные данные") {
                field("Ручных осей", "manualHave", number: true)
                field("Плотность питания", "feedDensity", number: true)
                field("ТЦПВ", "tcpv", number: true)
                field("ДПВ", "dpv", number: true)
                field("Напряжение в хвосте", "tailVoltage", number: true)
                field("Номер хвостового вагона", "tailCar")
                field("Подпись осмотрщика", "inspectorName")
            }
        }
    }

    @ViewBuilder private var measures: some View {
        Section {
            Picker("Замер", selection: $kind) {
                Text("II").tag("II")
                if !source.isPassenger(payload: payload) { Text("IV").tag("IV") }
                Text("В пути").tag("ROUTE")
            }
            .pickerStyle(.segmented).disabled(started != nil)
            .onChange(of: kind) { _ in measured = nil; densityTarget = "" }
            TimelineView(.periodic(from: .now, by: 0.1)) { context in
                let seconds = started.map { max(0, context.date.timeIntervalSince($0)) }
                    ?? measured ?? storedMeasure["seconds"] as? Double ?? 0
                Text(seconds.formatted(.number.precision(.fractionLength(1))) + " с")
                    .font(.largeTitle.monospacedDigit())
            }
            Button(started == nil ? "Старт" : "Стоп") {
                if let started {
                    measured = Date().timeIntervalSince(started)
                    self.started = nil
                } else { started = Date() }
            }
            if let measured, started == nil {
                Button("Записать замер") {
                    updateMeasure("seconds", measured)
                    updateMeasure("manual", false)
                    self.measured = nil
                }
            }
            TextField("Время вручную, с", text: measureText("seconds", numeric: true)).keyboardType(.decimalPad)
            TextField("Давление в начале", text: measureText("grStart")).keyboardType(.decimalPad)
            TextField("Давление в конце", text: measureText("grEnd")).keyboardType(.decimalPad)
            TextField("Падение давления", text: measureText("drop")).keyboardType(.decimalPad)
            if let assessment = source.densityAssessment(payload: payload, kind: kind) {
                Label(assessment.text, systemImage: assessment.verdict.name == "FAIL" ? "exclamationmark.triangle" : "info.circle")
                    .foregroundStyle(assessment.verdict.name == "FAIL" ? Color.orange : Color.secondary)
            }
        }
        if kind == "ROUTE" && !source.isPassenger(payload: payload) && (storedMeasure["seconds"] as? Double ?? 0) > 0 {
            Section("Запись в оборот") {
                Picker("Стоянка", selection: $densityTarget) {
                    Text("Подобрать автоматически").tag("")
                    Text("Новая запись").tag("__new__")
                    ForEach(rows("turnaround").compactMap { row -> DensityTarget? in
                        guard let id = row["id"] as? String else { return nil }
                        let name = row["stationName"] as? String ?? ""
                        if (id.hasPrefix("composition-") || id.hasPrefix("cutout-")) && name.isEmpty &&
                            row["densitySec"] as? Double == nil && (row["testKind"] as? String ?? "").isEmpty &&
                            (row["readinessTime"] as? String ?? "").isEmpty && (row["inspectorTab"] as? String ?? "").isEmpty { return nil }
                        return DensityTarget(id: id, title: name.isEmpty ? "Без станции" : name)
                    }) { target in Text(target.title).tag(target.id) }
                }
                Button("Перенести замер в оборот") { transferDensity(confirmed: false) }
            }

        }
    }

    private func beginChange(cutout: Bool) {
        self.cutout = cutout; changeRows = [ChangeRow()]
        changeStation = ""; changeWeight = ""; changeIssue = nil
        showChange = true
    }

    private var changeEditor: some View {
        NavigationStack {
            Form {
                TextField("Станция", text: $changeStation)
                if !cutout {
                    TextField("Новый вес, тс", text: $changeWeight).keyboardType(.decimalPad)
                }
                ForEach($changeRows) { $row in
                    Section {
                        if !cutout {
                            Picker("Изменение", selection: $row.attached) {
                                Text("Отцепка").tag(false); Text("Прицепка").tag(true)
                            }
                        }
                        TextField("Число осей", text: $row.axles).keyboardType(.numberPad)
                        TextField("Нажатие на ось, тс", text: $row.pressure).keyboardType(.decimalPad)
                        if changeRows.count > 1 {
                            Button("Удалить группу", role: .destructive) {
                                changeRows.removeAll { $0.id == row.id }
                            }
                        }
                    }
                }
                Button("Добавить группу осей") { changeRows.append(ChangeRow()) }.disabled(changeRows.count >= 50)
                if let changeIssue { Text(changeIssue).foregroundStyle(.red) }
            }
            .navigationTitle(cutout ? "Отключение тормозов" : "Изменение состава")
            .toolbar {
                ToolbarItem(placement: .cancellationAction) { Button("Отмена") { showChange = false } }
                ToolbarItem(placement: .confirmationAction) {
                    Button("Добавить") {
                        let result = source.recordChange(payload: payload, id: UUID().uuidString,
                            station: changeStation, weight: changeWeight, changes: changeRows.map {
                                WagonChange(id: $0.id.uuidString, attached: $0.attached, pressureText: $0.pressure, axlesText: $0.axles)
                            }, cutout: cutout)
                        if let raw = result.payload, let bytes = raw.data(using: .utf8),
                           let fields = (try? JSONSerialization.jsonObject(with: bytes)) as? [String: Any] {
                            draft = fields; dirty = true; showChange = false
                        } else { changeIssue = result.issue ?? "Недостаточно данных." }
                    }
                }
            }
        }
    }

    private struct DensityTarget: Identifiable { let id: String; let title: String }

    private func transferDensity(confirmed: Bool) {
        let now = Date()
        let formatter = DateFormatter()
        formatter.locale = Locale(identifier: "en_US_POSIX")
        formatter.dateFormat = "HH:mm"
        let result = source.transferDensity(payload: payload, targetId: densityTarget.isEmpty ? nil : densityTarget,
            id: UUID().uuidString, nowMs: Int64(now.timeIntervalSince1970 * 1000),
            hhmm: formatter.string(from: now), confirmed: confirmed)
        if let raw = result.payload, let bytes = raw.data(using: .utf8),
           let fields = (try? JSONSerialization.jsonObject(with: bytes)) as? [String: Any] {
            draft = fields; dirty = true; densityTarget = ""; densityReplacement = nil
            reverse = true; tab = .blank
        } else if result.confirmationRequired { densityReplacement = result.issue }
        else { message = result.issue ?? "Не удалось перенести замер." }
    }

    private var reference: some View {
        Section("Нормы и скорости") {
            ForEach(source.categories(), id: \.id) { category in
                DisclosureGroup(category.title) {
                    LabeledContent("Норма, тс на 100 тс", value: String(category.norm))
                    LabeledContent("Скорость до уклона 0,006, км/ч", value: String(category.vFlat))
                }
            }
        }
    }

    private func field(_ title: String, _ key: String, number: Bool = false, fallback: String = "") -> some View {
        TextField(title, text: string(key, fallback)).keyboardType(number ? .decimalPad : .default)
    }

    private func rowField(_ title: String, array: String, _ i: Int, key: String, number: Bool = false) -> some View {
        TextField(title, text: Binding(get: {
            let list = rows(array); return list.indices.contains(i) ? list[i][key] as? String ?? "" : ""
        }, set: { text in
            var list = rows(array)
            if list.indices.contains(i) { list[i][key] = text; put(array, list) }
        })).keyboardType(number ? .decimalPad : .default)
    }

    private func value(_ title: String, _ value: Double) -> some View {
        LabeledContent(title, value: value.formatted(.number.precision(.fractionLength(0...2))))
    }

    private func put(_ key: String, _ value: Any) { draft[key] = value; dirty = true }
    private func string(_ key: String, _ fallback: String = "") -> Binding<String> {
        Binding(get: { draft[key] as? String ?? fallback }, set: { put(key, $0) })
    }
    private func flag(_ key: String) -> Binding<Bool> {
        Binding(get: { draft[key] as? Bool ?? false }, set: { put(key, $0) })
    }
    private func rows(_ key: String) -> [[String: Any]] { draft[key] as? [[String: Any]] ?? [] }
    private func remove(_ key: String, at index: Int) {
        var list = rows(key); if list.indices.contains(index) { list.remove(at: index); put(key, list) }
    }
    private var storedMeasure: [String: Any] { rows("measurements").first(where: { $0["kind"] as? String == kind }) ?? [:] }
    private func updateMeasure(_ key: String, _ value: Any?) {
        var list = rows("measurements")
        var entry = storedMeasure; entry["kind"] = kind; entry[key] = value
        list.removeAll(where: { $0["kind"] as? String == kind })
        list.append(entry); put("measurements", list)
    }
    private func measureText(_ key: String, numeric: Bool = false) -> Binding<String> {
        Binding(get: {
            if numeric, let value = storedMeasure[key] as? Double { return String(value) }
            return storedMeasure[key] as? String ?? ""
        }, set: { text in
            if numeric {
                if text.isEmpty { updateMeasure(key, nil) }
                else if let value = Double(text.replacingOccurrences(of: ",", with: ".")), value.isFinite && value >= 0 {
                    updateMeasure(key, value); updateMeasure("manual", true)
                }
            } else { updateMeasure(key, text) }
        })
    }

    private func load(_ route: String, _ train: String) async {
        busy = true; defer { busy = false }
        if dirty, linkedTrain != nil { await save() }
        guard !dirty || linkedTrain == nil else { return }
        guard let value = try? await source.load(routeId: route, trainId: train),
              let data = value.data(using: .utf8),
              let fields = (try? JSONSerialization.jsonObject(with: data)) as? [String: Any] else {
            message = "Не удалось открыть поезд в выбранном маршруте."
            return
        }
        linkedRoute = route; linkedTrain = train
        draft = fields; dirty = false; reverse = false; started = nil; measured = nil
    }
    private func save() async {
        guard let linkedRoute, let linkedTrain else { return }
        await saveSnapshot(payload, route: linkedRoute, train: linkedTrain)
    }
    @MainActor private func saveSnapshot(_ snapshot: String, route: String, train: String) async {
        // A debounce callback may wake after the user edits again or changes trains.
        // Serialize actual writes and let the newest queued snapshot finish last.
        guard dirty, snapshot == payload, linkedRoute == route, linkedTrain == train else { return }
        let prior = saving
        let source = source
        let pending = Task { @MainActor in
            if let prior { _ = await prior.value }
            return (try? await source.save(payload: snapshot, routeId: route, trainId: train,
                                           newId: UUID().uuidString)) == true
        }
        saving = pending
        let didSave = await pending.value
        guard snapshot == payload, linkedRoute == route, linkedTrain == train else { return }
        if didSave { dirty = false }
        else { message = "Справка не сохранена: поезд или справка изменились." }
    }
}
